package com.ethan72.skyguide

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.google.android.material.bottomnavigation.BottomNavigationView
import java.lang.ref.WeakReference

/**
 * 底部「消息」未读角标的全局入口。
 *
 * 数据来源优先级：
 * 1) chat_messages 的 Realtime INSERT（[MessageNotifier] 里那条进程内单连接）——收到即 +
 *    不再等下一次网络请求，这是「红点慢」的根因修复点；
 * 2) 进入某个会话立刻从待读集合里摘掉它（[clearFor]）；
 * 3) 定时轮询 [POLL_INTERVAL_MS] 只做兜底，校准服务端真实未读，防止断线期间漏计。
 *
 * 角标语义与桌面端一致：未读「会话数」，不是消息条数。
 */
object UnreadBadgeCenter {

    /** 兜底轮询间隔：只补断线/后台期间的漏计，不承担实时性。 */
    private const val POLL_INTERVAL_MS = 45_000L

    private val main = Handler(Looper.getMainLooper())
    private var navRef: WeakReference<BottomNavigationView>? = null
    private var appContext: Context? = null
    private var polling = false
    private val pollTask = object : Runnable {
        override fun run() {
            val ctx = appContext
            if (polling && ctx != null && navRef?.get() != null) {
                refreshFromServer(ctx)
                main.postDelayed(this, POLL_INTERVAL_MS)
            }
        }
    }

    /** 当前判定为「有未读」的会话 peerId 集合。 */
    private val unreadPeers = LinkedHashSet<String>()

    /** 主界面 onResume 挂上角标容器，并启动兜底轮询。 */
    fun attach(ctx: Context, nav: BottomNavigationView) {
        appContext = ctx.applicationContext
        navRef = WeakReference(nav)
        render()
        if (!polling) {
            polling = true
            main.postDelayed(pollTask, POLL_INTERVAL_MS)
        }
    }

    /** 主界面 onPause：解绑视图，停掉轮询（避免后台空转）。 */
    fun detach() {
        navRef = null
        polling = false
        main.removeCallbacks(pollTask)
    }

    /**
     * Realtime 收到一条发给自己的新消息：立刻把该会话标记为未读并刷新角标。
     * 由 [MessageNotifier] 调用，已在对应聊天室内的情况不会走到这里。
     */
    fun notifyIncoming(peerId: String) {
        if (peerId.isBlank()) return
        runOnMain {
            if (unreadPeers.add(peerId)) render()
        }
    }

    /** 进入某个会话：立即清零该会话的未读，不等轮询。 */
    fun clearFor(peerId: String) {
        if (peerId.isBlank()) return
        runOnMain {
            if (unreadPeers.remove(peerId)) render()
        }
    }

    /** 退出登录/注销时清空。 */
    fun reset() {
        runOnMain {
            unreadPeers.clear()
            render()
        }
    }

    /** 从服务端校准未读会话集合（兜底轮询与首次进入都走这里）。 */
    fun refreshFromServer(ctx: Context) {
        SupabaseSocialApi.fetchConversations(ctx) { result ->
            val list = result.getOrNull() ?: return@fetchConversations
            val computed = list
                .filter { it.peerId.isNotBlank() }
                .filter { ReadMarks.isUnread(ctx, it.peerId, it.lastAt) }
                .map { it.peerId }
            runOnMain {
                unreadPeers.clear()
                unreadPeers.addAll(computed)
                render()
            }
        }
    }

    private fun render() {
        val nav = navRef?.get() ?: return
        val count = unreadPeers.size
        if (count <= 0) {
            nav.removeBadge(R.id.tab_messages)
            return
        }
        nav.getOrCreateBadge(R.id.tab_messages).apply {
            maxCharacterCount = 3
            number = count
            isVisible = true
        }
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post(block)
    }
}
