package com.ethan72.skyguide

import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

/**
 * 管理员中心（阶段十二）：公告管理 / 留言管理 / 用户概览。
 *
 * 入口只对 root@sky.com 显示，但这里的隐藏只是体验层；
 * 真正的越权拦截在 Supabase 端：announcements 的写策略、
 * messages 的 delete 策略、admin_users_overview() 都校验 is_admin()，
 * 普通用户直接打接口会被 RLS/RPC 拒绝。
 */
class AdminActivity : AppCompatActivity() {

    private enum class Tab { ANNOUNCEMENTS, MESSAGES, USERS }

    private lateinit var content: LinearLayout
    private lateinit var tvStatus: TextView
    private lateinit var tabAnnouncements: TextView
    private lateinit var tabMessages: TextView
    private lateinit var tabUsers: TextView
    private var current = Tab.ANNOUNCEMENTS

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_admin)

        content = findViewById(R.id.contentContainer)
        tvStatus = findViewById(R.id.tvStatus)
        tabAnnouncements = findViewById(R.id.tabAnnouncements)
        tabMessages = findViewById(R.id.tabMessages)
        tabUsers = findViewById(R.id.tabUsers)

        findViewById<ImageView>(R.id.btnBack).setOnClickListener { finish() }
        tabAnnouncements.setOnClickListener { switchTab(Tab.ANNOUNCEMENTS) }
        tabMessages.setOnClickListener { switchTab(Tab.MESSAGES) }
        tabUsers.setOnClickListener { switchTab(Tab.USERS) }

        // 前端再挡一次，避免普通用户误入后看到一堆 403 提示
        if (!SupabaseSocialApi.isAdminAccount(this)) {
            Toast.makeText(this, R.string.admin_forbidden, Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        switchTab(Tab.ANNOUNCEMENTS)
    }

    // ---------- tab 切换 ----------

    private fun switchTab(tab: Tab) {
        current = tab
        val accent = ContextCompat.getColor(this, R.color.accent_sky)
        val normal = ContextCompat.getColor(this, R.color.text_primary)
        tabAnnouncements.setTextColor(if (tab == Tab.ANNOUNCEMENTS) accent else normal)
        tabMessages.setTextColor(if (tab == Tab.MESSAGES) accent else normal)
        tabUsers.setTextColor(if (tab == Tab.USERS) accent else normal)
        when (tab) {
            Tab.ANNOUNCEMENTS -> loadAnnouncements()
            Tab.MESSAGES -> loadGuestMessages()
            Tab.USERS -> loadUsers()
        }
    }

    // ---------- 公告 ----------

    private fun loadAnnouncements() {
        content.removeAllViews()
        content.addView(primaryButton(getString(R.string.admin_new_announcement)) { showEditor(null) })
        content.addView(hint(getString(R.string.admin_loading)))
        SupabaseSocialApi.fetchAnnouncements(this, false) { result ->
            if (isFinishing || isDestroyed) return@fetchAnnouncements
            content.removeAllViews()
            content.addView(primaryButton(getString(R.string.admin_new_announcement)) { showEditor(null) })
            result.onSuccess { list ->
                if (list.isEmpty()) {
                    content.addView(hint(getString(R.string.admin_empty)))
                } else {
                    list.forEach { content.addView(announcementCard(it)) }
                }
            }.onFailure { content.addView(hint(getString(R.string.admin_load_failed, describe(it)))) }
        }
    }

    private fun announcementCard(item: SupabaseSocialApi.Announcement): View {
        val card = card()
        val titleText = item.title + if (item.isPinned) "  " + getString(R.string.admin_state_pinned) else ""
        card.addView(line(titleText, 16f, R.color.text_primary, true))
        val state = getString(if (item.isActive) R.string.admin_state_active else R.string.admin_state_inactive)
        card.addView(line(item.createdAt + "  ·  " + state, 12f, R.color.text_tertiary, false))
        card.addView(line(item.content, 14f, R.color.text_secondary, false))

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(10), 0, 0)
        }
        actions.addView(actionText(getString(R.string.admin_action_edit)) { showEditor(item) })
        actions.addView(actionText(getString(if (item.isPinned) R.string.admin_action_unpin else R.string.admin_action_pin)) {
            saveAnnouncement(item, item.title, item.content, item.isActive, !item.isPinned)
        })
        actions.addView(actionText(getString(if (item.isActive) R.string.admin_action_offline else R.string.admin_action_online)) {
            saveAnnouncement(item, item.title, item.content, !item.isActive, item.isPinned)
        })
        actions.addView(actionText(getString(R.string.admin_action_delete)) {
            confirm(getString(R.string.admin_delete_confirm)) {
                SupabaseSocialApi.deleteAnnouncement(this, item.id) { r ->
                    r.onSuccess { afterChange(getString(R.string.admin_saved)) }.onFailure { toast(describe(it)) }
                }
            }
        })
        card.addView(actions)
        return card
    }

    private fun showEditor(item: SupabaseSocialApi.Announcement?) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(0))
        }
        val etTitle = EditText(this).apply {
            hint = getString(R.string.admin_hint_title)
            setText(item?.title.orEmpty())
            maxLines = 1
            setSingleLine()
        }
        val etContent = EditText(this).apply {
            hint = getString(R.string.admin_hint_content)
            setText(item?.content.orEmpty())
            minLines = 4
            gravity = Gravity.TOP
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
        box.addView(etTitle)
        box.addView(etContent)

        AlertDialog.Builder(this)
            .setTitle(if (item == null) R.string.admin_create_title else R.string.admin_edit_title)
            .setView(box)
            .setNegativeButton(R.string.admin_action_cancel, null)
            .setPositiveButton(R.string.admin_action_save) { _, _ ->
                val title = etTitle.text.toString().trim()
                val body = etContent.text.toString().trim()
                if (title.isEmpty() || body.isEmpty()) {
                    toast(getString(R.string.admin_title_required))
                    return@setPositiveButton
                }
                if (item == null) {
                    SupabaseSocialApi.createAnnouncement(this, title, body, false) { r ->
                        r.onSuccess { afterChange(getString(R.string.admin_saved)) }.onFailure { toast(describe(it)) }
                    }
                } else {
                    saveAnnouncement(item, title, body, item.isActive, item.isPinned)
                }
            }
            .show()
    }

    private fun saveAnnouncement(
        item: SupabaseSocialApi.Announcement,
        title: String,
        body: String,
        active: Boolean,
        pinned: Boolean
    ) {
        SupabaseSocialApi.updateAnnouncement(this, item.id, title, body, active, pinned) { r ->
            r.onSuccess { afterChange(getString(R.string.admin_saved)) }.onFailure { toast(describe(it)) }
        }
    }

    // ---------- 留言 ----------

    private fun loadGuestMessages() {
        content.removeAllViews()
        content.addView(hint(getString(R.string.admin_loading)))
        SupabaseSocialApi.fetchGuestMessages(this) { result ->
            if (isFinishing || isDestroyed) return@fetchGuestMessages
            content.removeAllViews()
            result.onSuccess { list ->
                if (list.isEmpty()) {
                    content.addView(hint(getString(R.string.admin_empty)))
                    return@onSuccess
                }
                list.forEach { msg ->
                    val card = card()
                    val who = if (msg.nickname.isBlank()) getString(R.string.admin_message_guest) else msg.nickname
                    card.addView(line(who + "  ·  " + msg.createdAt, 13f, R.color.text_tertiary, false))
                    card.addView(line(msg.content, 15f, R.color.text_primary, false))
                    val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                    actions.addView(actionText(getString(R.string.admin_action_delete)) {
                        confirm(getString(R.string.admin_delete_confirm)) {
                            SupabaseSocialApi.deleteGuestMessage(this, msg.id) { r ->
                                r.onSuccess { afterChange(getString(R.string.admin_saved)) }.onFailure { toast(describe(it)) }
                            }
                        }
                    })
                    card.addView(actions)
                    content.addView(card)
                }
            }.onFailure { content.addView(hint(getString(R.string.admin_load_failed, describe(it)))) }
        }
    }

    // ---------- 用户概览 ----------

    private fun loadUsers() {
        content.removeAllViews()
        content.addView(hint(getString(R.string.admin_loading)))
        SupabaseSocialApi.fetchAdminUsers(this) { result ->
            if (isFinishing || isDestroyed) return@fetchAdminUsers
            content.removeAllViews()
            result.onSuccess { list ->
                if (list.isEmpty()) {
                    content.addView(hint(getString(R.string.admin_empty)))
                    return@onSuccess
                }
                list.forEach { u ->
                    val card = card()
                    val nick = if (u.nickname.isBlank()) getString(R.string.admin_message_guest) else u.nickname
                    card.addView(line(nick, 16f, R.color.text_primary, true))
                    val sky = if (u.skyId.isBlank()) getString(R.string.admin_no_sky_id) else u.skyId
                    card.addView(line("光遇 ID: " + sky + "  ·  " + u.role, 12f, R.color.text_tertiary, false))
                    card.addView(
                        line(getString(R.string.admin_stats, u.friendCount, u.messageCount), 13f, R.color.text_secondary, false)
                    )
                    content.addView(card)
                }
            }.onFailure { content.addView(hint(getString(R.string.admin_load_failed, describe(it)))) }
        }
    }

    // ---------- 通用 UI ----------

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = ContextCompat.getDrawable(this@AdminActivity, R.drawable.bg_glass_card)
        setPadding(dp(16), dp(14), dp(16), dp(14))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(10) }
    }

    private fun line(text: String, sizeSp: Float, colorRes: Int, bold: Boolean): TextView =
        TextView(this).apply {
            this.text = text
            textSize = sizeSp
            setTextColor(ContextCompat.getColor(this@AdminActivity, colorRes))
            setPadding(0, if (bold) 0 else dp(4), 0, 0)
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
        }

    private fun hint(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 13f
        setTextColor(ContextCompat.getColor(this@AdminActivity, R.color.text_tertiary))
        setPadding(dp(4), dp(18), dp(4), dp(4))
    }

    private fun actionText(label: String, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label
        textSize = 13f
        setTextColor(ContextCompat.getColor(this@AdminActivity, R.color.accent_sky))
        setPadding(0, dp(8), dp(18), dp(8))
        isClickable = true
        setOnClickListener { onClick() }
    }

    private fun primaryButton(label: String, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label
        textSize = 15f
        gravity = Gravity.CENTER
        setTextColor(ContextCompat.getColor(this@AdminActivity, R.color.btn_text_on_accent))
        background = ContextCompat.getDrawable(this@AdminActivity, R.drawable.bg_btn_primary)
        setPadding(dp(18), dp(12), dp(18), dp(12))
        isClickable = true
        setOnClickListener { onClick() }
    }

    private fun afterChange(message: String) {
        toast(message)
        when (current) {
            Tab.ANNOUNCEMENTS -> loadAnnouncements()
            Tab.MESSAGES -> loadGuestMessages()
            Tab.USERS -> loadUsers()
        }
    }

    private fun confirm(message: String, onOk: () -> Unit) {
        AlertDialog.Builder(this)
            .setMessage(message)
            .setNegativeButton(R.string.admin_action_cancel, null)
            .setPositiveButton(R.string.admin_action_delete) { _, _ -> onOk() }
            .show()
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private fun describe(t: Throwable): String {
        val raw = t.message ?: t.javaClass.simpleName
        val denied = t is SupabaseSocialApi.TablePermissionException ||
            raw.contains("42501") || raw.contains("ADMIN_ONLY") || raw.contains("permission denied", true)
        return if (denied) getString(R.string.admin_forbidden) else raw
    }
}
