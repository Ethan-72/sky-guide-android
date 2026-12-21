package com.ethan72.skyguide

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetDialog

/**
 * 一对一聊天页。
 *
 * 新消息走 Supabase Realtime：WebSocket 订阅 public.chat_messages 的 INSERT，
 * 收到即插入列表，取代原来的 3 秒轮询。
 *
 * 兜底策略：若 [FALLBACK_DELAY_MS] 内没能完成 channel join（弱网、项目未开启
 * realtime publication 等），自动开启 15 秒的慢轮询，保证消息不会彻底收不到；
 * join 成功后立即停止兜底，不重复请求。
 */
class ChatActivity : AppCompatActivity() {

    private var peerId: String = ""
    private var myId: String = ""

    private lateinit var adapter: ChatAdapter
    private lateinit var recyclerView: RecyclerView
    private lateinit var emptyView: TextView
    private lateinit var input: EditText
    private lateinit var quoteBar: LinearLayout
    private lateinit var tvQuotePreview: TextView

    // 自定义表情面板
    private lateinit var stickerPanel: LinearLayout
    private lateinit var rvStickers: RecyclerView
    private lateinit var tvStickerEmpty: TextView
    private lateinit var stickerAdapter: StickerAdapter

    /** 当前被引用回复的消息；null 表示普通发送。 */
    private var quoting: SocialMessage? = null

    /** 已不是好友：禁止发送文本与表情，历史消息仍可看。 */
    private var friendBlocked = false

    /** 表情列表是否已加载过（会话内只拉一次，添加/删除后手动刷新）。 */
    private var stickersLoaded = false

    // 选图：所有图片类型（含 GIF）；拿到 Uri 后上传
    private val pickSticker: ActivityResultLauncher<String> =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            if (uri != null) uploadSticker(uri)
        }

    // 相册权限：Android 13+ READ_MEDIA_IMAGES，低版本 READ_EXTERNAL_STORAGE
    private val requestMedia: ActivityResultLauncher<String> =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                pickSticker.launch("image/*")
            } else {
                Toast.makeText(this, R.string.chat_sticker_permission_denied, Toast.LENGTH_LONG).show()
            }
        }

    private val handler = Handler(Looper.getMainLooper())
    private var realtime: SupabaseRealtimeClient? = null

    /** 兜底轮询是否启用（仅在 Realtime 连不上时）。 */
    private var fallbackPolling = false
    private var realtimeConnected = false

    private val fallbackTask = object : Runnable {
        override fun run() {
            if (!fallbackPolling) return
            reload(false)
            handler.postDelayed(this, FALLBACK_INTERVAL_MS)
        }
    }

    private val enableFallbackTask = Runnable {
        if (!realtimeConnected) startFallbackPolling()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_chat)

        peerId = intent.getStringExtra(EXTRA_PEER_ID).orEmpty()
        val peerName = intent.getStringExtra(EXTRA_PEER_NAME).orEmpty()
        val peerSky = intent.getStringExtra(EXTRA_PEER_SKY).orEmpty()
        myId = SessionStore.userId(this).orEmpty()

        recyclerView = findViewById(R.id.rvMessages)
        emptyView = findViewById(R.id.tvEmptyChat)
        input = findViewById(R.id.etChatInput)
        quoteBar = findViewById(R.id.quoteBar)
        tvQuotePreview = findViewById(R.id.tvQuotePreview)
        stickerPanel = findViewById(R.id.stickerPanel)
        rvStickers = findViewById(R.id.rvStickers)
        tvStickerEmpty = findViewById(R.id.tvStickerEmpty)

        // 昵称/光遇 ID 为空或历史脏数据 "null" 时回退，绝不把 null 绑到标题上
        val safeName = peerName.takeUnless { it.isBlank() || it.equals("null", true) }.orEmpty()
        val safeSky = peerSky.takeUnless { it.isBlank() || it.equals("null", true) }.orEmpty()
        findViewById<TextView>(R.id.tvChatTitle).text =
            safeName.ifBlank { safeSky.ifBlank { peerId.take(8) } }
        findViewById<TextView>(R.id.tvChatSub).apply {
            text = safeSky
            visibility = if (safeSky.isBlank()) View.GONE else View.VISIBLE
        }
        findViewById<View>(R.id.tvBack).setOnClickListener { finish() }

        if (!SessionStore.isLoggedIn(this) || peerId.isBlank() || myId.isBlank()) {
            Toast.makeText(this, R.string.chat_login_required, Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        adapter = ChatAdapter(
            meId = myId,
            onLongPress = { msg -> showMessageActions(msg) },
            onQuoteClick = { msg -> jumpToQuoted(msg) }
        )
        recyclerView.layoutManager = LinearLayoutManager(this).apply { stackFromEnd = true }
        recyclerView.adapter = adapter

        // QQ 式滑动引用：对方消息向右滑、自己的消息向左滑；位移钳制在 48~64dp 内，
        // 达到阈值立刻震动 + 显示引用条，松手由 ItemTouchHelper 平滑回弹归位。
        val swipeThresholdPx = 56f * resources.displayMetrics.density
        val swipeMaxPx = 64f * resources.displayMetrics.density
        var quoteTriggered = false

        val swipeCallback = object : ItemTouchHelper.Callback() {
            override fun getMovementFlags(
                recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder
            ): Int {
                // 按消息归属决定方向：对方在左→向右滑；自己在右→向左滑
                val pos = viewHolder.bindingAdapterPosition
                val msg = if (pos != RecyclerView.NO_POSITION) adapter.messageAt(pos) else null
                val direction = if (msg?.senderId == myId) {
                    ItemTouchHelper.LEFT
                } else {
                    ItemTouchHelper.RIGHT
                }
                return makeMovementFlags(0, direction)
            }

            override fun onMove(
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder,
                target: RecyclerView.ViewHolder
            ): Boolean = false

            // 不使用 ItemTouchHelper 自带的“滑飞即删除”判定，改为自己按像素阈值触发
            override fun getSwipeThreshold(viewHolder: RecyclerView.ViewHolder): Float = 1f

            override fun getSwipeEscapeVelocity(defaultValue: Float): Float = Float.MAX_VALUE

            override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) = Unit

            override fun onChildDraw(
                c: Canvas,
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder,
                dX: Float,
                dY: Float,
                actionState: Int,
                isCurrentlyActive: Boolean
            ) {
                // 左右都限制在控件宽度 1/5 且不超过 64dp，避免整条气泡滑走
                val maxDx = minOf(swipeMaxPx, recyclerView.width * 0.2f).coerceAtLeast(1f)
                val clamped = dX.coerceIn(-maxDx, maxDx)
                ItemTouchHelper.Callback.getDefaultUIUtil().onDraw(
                    c, recyclerView, viewHolder.itemView, clamped, dY, actionState, isCurrentlyActive
                )

                if (!isCurrentlyActive || actionState != ItemTouchHelper.ACTION_STATE_SWIPE) return
                val triggerAt = minOf(swipeThresholdPx, maxDx * 0.8f)
                if (quoteTriggered || kotlin.math.abs(clamped) < triggerAt) return

                val pos = viewHolder.bindingAdapterPosition
                if (pos == RecyclerView.NO_POSITION) return
                val msg = adapter.messageAt(pos) ?: return
                quoteTriggered = true
                viewHolder.itemView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                beginQuote(msg)
            }

            override fun clearView(
                recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder
            ) {
                super.clearView(recyclerView, viewHolder)
                // 回弹归位：恢复 translationX = 0，绝不把气泡停在滑开状态
                ItemTouchHelper.Callback.getDefaultUIUtil().clearView(viewHolder.itemView)
                quoteTriggered = false
            }
        }
        ItemTouchHelper(swipeCallback).attachToRecyclerView(recyclerView)

        findViewById<View>(R.id.btnQuoteCancel).setOnClickListener { clearQuote() }
        findViewById<Button>(R.id.btnChatSend).setOnClickListener { send() }

        // 点输入框就把表情面板收起来，防止面板和键盘同时把输入区挤住
        input.setOnClickListener { collapseStickerPanel() }
        input.setOnFocusChangeListener { _, hasFocus -> if (hasFocus) collapseStickerPanel() }

        // 表情面板：横向列表 + 点击发送 + 长按删除
        stickerAdapter = StickerAdapter(
            onPick = { sticker -> sendSticker(sticker.url) },
            onDelete = { sticker -> deleteSticker(sticker) }
        )
        rvStickers.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        rvStickers.adapter = stickerAdapter
        findViewById<View>(R.id.btnStickerEntry).setOnClickListener { toggleStickerPanel() }
        findViewById<View>(R.id.btnStickerAdd).setOnClickListener { addStickerWithPermission() }

        // 首屏历史一次性拉取，之后完全交给 Realtime 推送
        reload(true)
        verifyFriendship()
    }

    override fun onResume() {
        super.onResume()
        if (peerId.isBlank() || myId.isBlank()) return
        // 进入会话即清零：不等轮询、不等消息返回，角标立刻消失
        UnreadBadgeCenter.clearFor(peerId)
        // 同时把「已读到这里」写进服务端 chat_reads，冷启动/换设备都不会把红点补回来
        SupabaseSocialApi.markChatRead(this, peerId)
        startRealtime()
    }

    override fun onPause() {
        super.onPause()
        stopRealtime()
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacksAndMessages(null)
        realtime?.disconnect()
        realtime = null
    }

    // ==================== Realtime ====================

    private fun startRealtime() {
        if (realtime != null) return
        realtimeConnected = false

        val client = SupabaseRealtimeClient(
            ctx = this,
            onInsert = { msg -> onRealtimeInsert(msg) },
            onStatus = { status, _ ->
                if (isFinishing || isDestroyed) return@SupabaseRealtimeClient
                when (status) {
                    SupabaseRealtimeClient.Status.CONNECTED -> {
                        realtimeConnected = true
                        stopFallbackPolling()
                    }
                    SupabaseRealtimeClient.Status.DISCONNECTED -> {
                        realtimeConnected = false
                    }
                    else -> Unit
                }
            }
        )
        realtime = client
        client.connect()

        // 给连接留出握手时间，超时仍未 join 才启用兜底
        handler.removeCallbacks(enableFallbackTask)
        handler.postDelayed(enableFallbackTask, FALLBACK_DELAY_MS)
    }

    private fun stopRealtime() {
        handler.removeCallbacks(enableFallbackTask)
        stopFallbackPolling()
        realtime?.disconnect()
        realtime = null
        realtimeConnected = false
    }

    private fun startFallbackPolling() {
        if (fallbackPolling) return
        fallbackPolling = true
        handler.removeCallbacks(fallbackTask)
        handler.postDelayed(fallbackTask, FALLBACK_INTERVAL_MS)
    }

    private fun stopFallbackPolling() {
        if (!fallbackPolling) return
        fallbackPolling = false
        handler.removeCallbacks(fallbackTask)
    }

    /** Realtime 推来的新消息：只处理当前这一对会话，其余丢弃。 */
    private fun onRealtimeInsert(msg: SocialMessage) {
        if (isFinishing || isDestroyed) return
        val mineToPeer = msg.senderId == myId && msg.receiverId == peerId
        val peerToMine = msg.senderId == peerId && msg.receiverId == myId
        if (!mineToPeer && !peerToMine) return

        val atBottom = isNearBottom()
        val inserted = adapter.append(msg)
        if (!inserted) return
        ReadMarks.mark(this, peerId, msg.createdAt)
        // 会话已打开，同步把这个会话从全局未读集合里摘掉，并推进服务端已读水位
        UnreadBadgeCenter.clearFor(peerId)
        SupabaseSocialApi.markChatRead(this, peerId)

        emptyView.visibility = View.GONE
        // 自己发的、或本来就在底部时，跟随滚动；翻历史时不打断
        if (mineToPeer || atBottom) {
            recyclerView.scrollToPosition(adapter.itemCount - 1)
        }
    }

    private fun isNearBottom(): Boolean {
        val lm = recyclerView.layoutManager as? LinearLayoutManager ?: return true
        val lastVisible = lm.findLastVisibleItemPosition()
        return lastVisible >= adapter.itemCount - 2
    }

    // ==================== 历史与发送 ====================

    /**
     * 校验与对端是否仍是好友：一方删除后双向关系即消失，此时禁止继续发送，
     * 但保留历史消息可读。查询失败时放行，避免网络抖动把正常聊天锁死。
     */
    private fun verifyFriendship() {
        SupabaseSocialApi.isAcceptedFriend(this, peerId) { result ->
            if (isFinishing || isDestroyed) return@isAcceptedFriend
            val ok = result.getOrNull() ?: return@isAcceptedFriend
            if (ok) return@isAcceptedFriend
            friendBlocked = true
            input.isEnabled = false
            input.hint = getString(R.string.chat_not_friend_hint)
            findViewById<Button>(R.id.btnChatSend).isEnabled = false
            Toast.makeText(this, R.string.chat_not_friend, Toast.LENGTH_LONG).show()
        }
    }

    private fun reload(scrollToBottom: Boolean) {
        SupabaseSocialApi.fetchMessages(this, peerId) { result ->
            if (isFinishing) return@fetchMessages
            val list = result.getOrNull()
            if (list == null) {
                Toast.makeText(this, R.string.load_failed_social, Toast.LENGTH_SHORT).show()
                return@fetchMessages
            }
            val changed = adapter.submit(list)
            ReadMarks.mark(this, peerId, list.lastOrNull()?.createdAt)
            SupabaseSocialApi.markChatRead(this, peerId)
            emptyView.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
            if (list.isNotEmpty() && (changed || scrollToBottom)) {
                recyclerView.scrollToPosition(list.size - 1)
            }
        }
    }

    /** 左滑触发：记录被引用消息并在输入区上方显示“被引用消息正文”预览。 */
    private fun beginQuote(msg: SocialMessage) {
        quoting = msg
        // 一对一聊天本来就在和对方说话，不显示“谁说的”，只显示原话
        val summary = if (msg.messageType == "sticker") {
            getString(R.string.chat_sticker_content)
        } else {
            ChatText.preview(msg.content) ?: getString(R.string.chat_quote_original)
        }
        tvQuotePreview.text = summary
        quoteBar.visibility = View.VISIBLE
    }

    private fun clearQuote() {
        quoting = null
        quoteBar.visibility = View.GONE
    }

    // ---------------- 长按操作菜单：复制 / 引用 / 撤回 / 删除 ----------------

    /**
     * 长按气泡弹出操作菜单。菜单项按消息状态动态裁剪：
     * 表情与已撤回消息没有可复制正文；已撤回消息不能再被引用；
     * 撤回只给自己发的、未撤回的、且仍在时间窗口内的消息。
     */
    private fun showMessageActions(msg: SocialMessage) {
        if (isFinishing || isDestroyed) return
        val sheet = BottomSheetDialog(this)
        val view = layoutInflater.inflate(R.layout.dialog_message_actions, null)
        sheet.setContentView(view)

        val copy = view.findViewById<TextView>(R.id.actionCopy)
        val quote = view.findViewById<TextView>(R.id.actionQuote)
        val recall = view.findViewById<TextView>(R.id.actionRecall)
        val delete = view.findViewById<TextView>(R.id.actionDelete)

        val mine = msg.senderId == myId
        val recalled = msg.isRecalled
        val copyable = !recalled && msg.messageType != "sticker" && msg.content.isNotEmpty()

        copy.visibility = if (copyable) View.VISIBLE else View.GONE
        copy.setOnClickListener {
            sheet.dismiss()
            copyMessage(msg)
        }

        // 已撤回的消息再引用没有意义，直接不显示引用项
        quote.visibility = if (recalled) View.GONE else View.VISIBLE
        quote.setOnClickListener {
            sheet.dismiss()
            beginQuote(msg)
        }

        // 撤回：自己发的、未撤回、且在窗口内；超窗时保留置灰入口并提示原因
        when {
            !mine || recalled -> recall.visibility = View.GONE
            canRecall(msg) -> {
                recall.visibility = View.VISIBLE
                recall.setOnClickListener {
                    sheet.dismiss()
                    doRecall(msg)
                }
            }
            else -> {
                recall.visibility = View.VISIBLE
                recall.setTextColor(ContextCompat.getColor(this, R.color.text_tertiary))
                recall.setOnClickListener {
                    sheet.dismiss()
                    Toast.makeText(this, R.string.chat_recall_expired, Toast.LENGTH_SHORT).show()
                }
            }
        }

        // 删除只影响自己这一侧，对方记录保留，所以要二次确认
        delete.setOnClickListener {
            sheet.dismiss()
            confirmDelete(msg)
        }
        sheet.show()
    }

    /** 2 分钟撤回窗口：时间解析失败一律按“不可撤回”处理，避免误放行。 */
    private fun canRecall(msg: SocialMessage): Boolean {
        val sentAt = ChatTime.epochMillis(msg.createdAt) ?: return false
        return System.currentTimeMillis() - sentAt <= RECALL_WINDOW_MS
    }

    private fun copyMessage(msg: SocialMessage) {
        if (msg.content.isEmpty()) return
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        cm.setPrimaryClip(ClipData.newPlainText("sky-guide-message", msg.content))
        Toast.makeText(this, R.string.chat_copy_done, Toast.LENGTH_SHORT).show()
    }

    private fun doRecall(msg: SocialMessage) {
        SupabaseSocialApi.recallMessage(this, msg.id) { result ->
            if (isFinishing || isDestroyed) return@recallMessage
            result.onSuccess {
                // 服务端已把 content / media_url 清空，本地同步成撤回态即可
                adapter.replace(msg.copy(content = "", mediaUrl = null, isRecalled = true))
            }.onFailure { err ->
                val detail = err.message.orEmpty()
                val tip = if (detail.contains("RECALL_EXPIRED")) {
                    getString(R.string.chat_recall_expired)
                } else {
                    getString(R.string.chat_recall_failed, ChatText.snippet(detail, 160))
                }
                Toast.makeText(this, tip, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun confirmDelete(msg: SocialMessage) {
        AlertDialog.Builder(this)
            .setTitle(R.string.chat_delete_confirm_title)
            .setMessage(R.string.chat_delete_confirm_message)
            .setPositiveButton(R.string.chat_action_delete) { _, _ -> doDelete(msg) }
            .setNegativeButton(R.string.chat_quote_cancel, null)
            .show()
    }

    private fun doDelete(msg: SocialMessage) {
        SupabaseSocialApi.deleteMessageForMe(this, msg.id) { result ->
            if (isFinishing || isDestroyed) return@deleteMessageForMe
            result.onSuccess {
                adapter.removeById(msg.id)
                // 删掉的正好是引用条指向的原消息时，撤回引用态，避免发出悬空引用
                if (quoting?.id == msg.id) clearQuote()
            }.onFailure { err ->
                Toast.makeText(
                    this,
                    getString(R.string.chat_delete_failed, ChatText.snippet(err.message.orEmpty(), 160)),
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    /** 点击引用小框：原消息在当前列表则滚动定位 + 短暂高亮，否则明确提示。 */
    private fun jumpToQuoted(msg: SocialMessage) {
        val targetId = msg.replyToId?.toString() ?: return
        val pos = adapter.positionOf(targetId)
        if (pos < 0) {
            Toast.makeText(this, R.string.chat_quote_missing, Toast.LENGTH_SHORT).show()
            return
        }
        (recyclerView.layoutManager as? LinearLayoutManager)
            ?.scrollToPositionWithOffset(pos, recyclerView.height / 3)
        adapter.highlight(targetId)
        handler.postDelayed({
            if (!isFinishing && !isDestroyed) adapter.highlight(null)
        }, HIGHLIGHT_MS)
    }

    private fun send() {
        // 正文原样发送：不 trim、不过滤特殊字符；换行、零宽字符、组合 Emoji 全部保留
        val text = input.text.toString()
        if (text.isEmpty()) return
        if (friendBlocked) {
            Toast.makeText(this, R.string.chat_not_friend, Toast.LENGTH_SHORT).show()
            return
        }
        val quoted = quoting
        val replyToId = quoted?.id?.toLongOrNull()
        // 引用表情时摘要固定写 [表情]：对方端本地没有这条消息，靠 id 回查不到，
        // 只有 reply_preview 带上 [表情] 引用框才不会退化成 [原消息] 或空框。
        val replyPreview = quoted?.let { msg ->
            if (msg.messageType == "sticker") {
                getString(R.string.chat_sticker_content)
            } else {
                ChatText.preview(msg.content)
            }
        }
        input.setText("")
        // 发送后一律清空引用状态，并收起表情面板，避免输入区被挤住
        clearQuote()
        collapseStickerPanel()
        SupabaseSocialApi.sendMessage(this, peerId, text, replyToId, replyPreview) { result ->
            if (isFinishing) return@sendMessage
            if (result.isSuccess) {
                // 发完立刻刷新一次，保证本端即时可见；对方端由 Realtime 推送
                reload(true)
            } else {
                // 失败回滚文本与引用状态，避免丢失用户输入
                input.setText(text)
                if (quoted != null) beginQuote(quoted)
                // 把服务端/网络返回的真实原因带出来（超长、编码、权限都能定位），
                // 比统一报“加载失败”更便于排查特殊字符/长文本类问题
                val detail = result.exceptionOrNull()?.message.orEmpty()
                val tip = if (detail.isBlank()) {
                    getString(R.string.load_failed_social)
                } else {
                    getString(R.string.chat_send_failed_detail, ChatText.snippet(detail, 160))
                }
                Toast.makeText(this, tip, Toast.LENGTH_LONG).show()
            }
        }
    }

    // ==================== 自定义表情 / GIF ====================

    /** 表情入口：展开/收起面板；首次展开时加载我的表情列表。 */
    private fun toggleStickerPanel() {
        if (stickerPanel.visibility == View.VISIBLE) {
            collapseStickerPanel()
            return
        }
        // 打开前收起键盘、清掉输入焦点，避免键盘和面板同时挤压输入区
        input.clearFocus()
        hideKeyboard()
        stickerPanel.visibility = View.VISIBLE
        if (!stickersLoaded) loadStickers()
    }

    /** 收起表情面板，恢复正常输入区高度。 */
    private fun collapseStickerPanel() {
        if (stickerPanel.visibility != View.GONE) {
            stickerPanel.visibility = View.GONE
        }
    }

    private fun hideKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager ?: return
        imm.hideSoftInputFromWindow(input.windowToken, 0)
    }

    private fun loadStickers() {
        stickersLoaded = true
        SupabaseSocialApi.fetchStickers(this) { result ->
            if (isFinishing) return@fetchStickers
            val list = result.getOrNull()
            if (list == null) {
                stickersLoaded = false
                Toast.makeText(this, R.string.chat_sticker_load_failed, Toast.LENGTH_SHORT).show()
                return@fetchStickers
            }
            stickerAdapter.submit(list)
            tvStickerEmpty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
        }
    }

    /** 添加表情：先申请相册权限，同意后再打开系统相册（所有图片类型，含 GIF）。 */
    private fun addStickerWithPermission() {
        val perm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_IMAGES
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
        val granted = ContextCompat.checkSelfPermission(this, perm) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            pickSticker.launch("image/*")
        } else {
            requestMedia.launch(perm)
        }
    }

    /** 读取所选图片字节 → 上传 stickers 桶 → 写 user_stickers → 刷新面板。 */
    private fun uploadSticker(uri: Uri) {
        val bytes: ByteArray? = runCatching {
            contentResolver.openInputStream(uri)?.use { it.readBytes() }
        }.getOrNull()
        if (bytes == null || bytes.isEmpty()) {
            Toast.makeText(this, R.string.chat_sticker_pick_failed, Toast.LENGTH_SHORT).show()
            return
        }
        val data = bytes
        // GIF 要保留 gif 扩展名，否则 Glide 拿不到动图 MIME
        val mime = contentResolver.getType(uri).orEmpty()
        val ext = when {
            mime.contains("gif", ignoreCase = true) -> "gif"
            mime.contains("png", ignoreCase = true) -> "png"
            mime.contains("webp", ignoreCase = true) -> "webp"
            else -> "jpg"
        }
        Toast.makeText(this, R.string.chat_sticker_uploading, Toast.LENGTH_SHORT).show()
        SupabaseSocialApi.uploadSticker(this, data, ext) { uploadResult ->
            if (isFinishing) return@uploadSticker
            val url = uploadResult.getOrNull()
            if (url == null) {
                Toast.makeText(
                    this,
                    getString(R.string.chat_sticker_add_failed, uploadResult.exceptionOrNull()?.message.orEmpty()),
                    Toast.LENGTH_LONG
                ).show()
                return@uploadSticker
            }
            SupabaseSocialApi.addSticker(this, url) { addResult ->
                if (isFinishing) return@addSticker
                if (addResult.isSuccess) {
                    Toast.makeText(this, R.string.chat_sticker_added, Toast.LENGTH_SHORT).show()
                    loadStickers()
                } else {
                    Toast.makeText(
                        this,
                        getString(R.string.chat_sticker_add_failed, addResult.exceptionOrNull()?.message.orEmpty()),
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    /** 点表情直接发送：message_type=sticker + media_url，content 用 [表情] 占位（兼容引用摘要）。 */
    private fun sendSticker(url: String) {
        if (friendBlocked) {
            Toast.makeText(this, R.string.chat_not_friend, Toast.LENGTH_SHORT).show()
            return
        }
        val quoted = quoting
        val replyToId = quoted?.id?.toLongOrNull()
        // 引用 sticker 时摘要显示 [表情]，不崩
        val replyPreview = quoted?.let { msg ->
            if (msg.messageType == "sticker") {
                getString(R.string.chat_sticker_content)
            } else {
                ChatText.preview(msg.content)
            }
        }
        // 发送后立刻清空输入/引用并收起面板，输入区恢复正常高度
        input.setText("")
        clearQuote()
        collapseStickerPanel()
        SupabaseSocialApi.sendMessage(
            this, peerId, getString(R.string.chat_sticker_content),
            replyToId, replyPreview, "sticker", url
        ) { result ->
            if (isFinishing) return@sendMessage
            if (result.isSuccess) {
                reload(true)
            } else {
                // 失败也不回填引用，避免残留上一次的引用状态
                Toast.makeText(this, R.string.chat_sticker_send_failed, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun deleteSticker(sticker: UserSticker) {
        SupabaseSocialApi.deleteSticker(this, sticker) { result ->
            if (isFinishing) return@deleteSticker
            if (result.isSuccess) {
                Toast.makeText(this, R.string.chat_sticker_deleted, Toast.LENGTH_SHORT).show()
                loadStickers()
            } else {
                Toast.makeText(
                    this,
                    getString(R.string.chat_sticker_add_failed, result.exceptionOrNull()?.message.orEmpty()),
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    companion object {
        const val EXTRA_PEER_ID = "peer_id"
        const val EXTRA_PEER_NAME = "peer_name"
        const val EXTRA_PEER_SKY = "peer_sky"

        /** 连不上 Realtime 多久后启用兜底轮询。 */
        private const val FALLBACK_DELAY_MS = 8_000L

        /** 兜底轮询间隔，远大于原来的 3 秒。 */
        private const val FALLBACK_INTERVAL_MS = 15_000L

        /** 撤回窗口：与服务端 recall_message 里的 2 分钟校验保持一致。 */
        private const val RECALL_WINDOW_MS = 120_000L

        /** 引用跳转后高亮停留时长。 */
        private const val HIGHLIGHT_MS = 1_600L
    }
}
