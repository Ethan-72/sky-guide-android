package com.ethan72.skyguide

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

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

    /** 当前被引用回复的消息；null 表示普通发送。 */
    private var quoting: SocialMessage? = null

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

        findViewById<TextView>(R.id.tvChatTitle).text =
            peerName.ifBlank { peerSky.ifBlank { peerId.take(8) } }
        findViewById<TextView>(R.id.tvChatSub).text = peerSky
        findViewById<View>(R.id.tvBack).setOnClickListener { finish() }

        if (!SessionStore.isLoggedIn(this) || peerId.isBlank() || myId.isBlank()) {
            Toast.makeText(this, R.string.chat_login_required, Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        adapter = ChatAdapter(myId)
        recyclerView.layoutManager = LinearLayoutManager(this).apply { stackFromEnd = true }
        recyclerView.adapter = adapter

        // QQ 式左滑引用：只监听左滑，达到阈值触发回弹 + 轻震动
        val touchHelper = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(
            0, ItemTouchHelper.LEFT
        ) {
            override fun onMove(
                rv: RecyclerView, vh: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder
            ): Boolean = false

            override fun getSwipeThreshold(vh: RecyclerView.ViewHolder): Float = 0.25f

            override fun onSwiped(vh: RecyclerView.ViewHolder, direction: Int) {
                val pos = vh.bindingAdapterPosition
                val msg = adapter.messageAt(pos)
                // 不删除消息，立即回弹让列表恢复原位
                adapter.notifyItemChanged(pos)
                if (msg != null && pos != RecyclerView.NO_POSITION) {
                    beginQuote(msg)
                    recyclerView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                }
            }
        })
        touchHelper.attachToRecyclerView(recyclerView)

        findViewById<View>(R.id.btnQuoteCancel).setOnClickListener { clearQuote() }
        findViewById<Button>(R.id.btnChatSend).setOnClickListener { send() }

        // 首屏历史一次性拉取，之后完全交给 Realtime 推送
        reload(true)
    }

    override fun onResume() {
        super.onResume()
        if (peerId.isBlank() || myId.isBlank()) return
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

    private fun reload(scrollToBottom: Boolean) {
        SupabaseSocialApi.fetchMessages(this, peerId) { result ->
            if (isFinishing) return@fetchMessages
            val list = result.getOrNull()
            if (list == null) {
                Toast.makeText(this, R.string.load_failed_social, Toast.LENGTH_SHORT).show()
                return@fetchMessages
            }
            val changed = adapter.submit(list)
            emptyView.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
            if (list.isNotEmpty() && (changed || scrollToBottom)) {
                recyclerView.scrollToPosition(list.size - 1)
            }
        }
    }

    /** 左滑触发：记录被引用消息并在输入区上方显示预览条。 */
    private fun beginQuote(msg: SocialMessage) {
        quoting = msg
        val who = if (msg.senderId == myId) getString(R.string.chat_quote_you) else peerNameForQuote()
        val summary = msg.content.trim().replace('\n', ' ').let {
            if (it.length > 60) it.take(60) + "…" else it
        }
        tvQuotePreview.text = getString(R.string.chat_quote_prefix, who, summary)
        quoteBar.visibility = View.VISIBLE
    }

    private fun peerNameForQuote(): String =
        findViewById<TextView>(R.id.tvChatTitle).text.toString().ifBlank { peerId.take(8) }

    private fun clearQuote() {
        quoting = null
        quoteBar.visibility = View.GONE
    }

    private fun send() {
        val text = input.text.toString().trim()
        if (text.isEmpty()) return
        val quoted = quoting
        val replyToId = quoted?.id?.toLongOrNull()
        val replyPreview = quoted?.content?.trim()?.replace('\n', ' ')
            ?.let { if (it.length > 60) it.take(60) + "…" else it }
        input.setText("")
        clearQuote()
        SupabaseSocialApi.sendMessage(this, peerId, text, replyToId, replyPreview) { result ->
            if (isFinishing) return@sendMessage
            if (result.isSuccess) {
                // 发完立刻刷新一次，保证本端即时可见；对方端由 Realtime 推送
                reload(true)
            } else {
                // 失败回滚文本与引用状态，避免丢失用户输入
                input.setText(text)
                if (quoted != null) beginQuote(quoted)
                Toast.makeText(this, R.string.load_failed_social, Toast.LENGTH_SHORT).show()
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
    }
}
