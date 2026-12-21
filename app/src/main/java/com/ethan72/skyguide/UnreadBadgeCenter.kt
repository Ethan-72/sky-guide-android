package com.ethan72.skyguide

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.google.android.material.bottomnavigation.BottomNavigationView
import java.lang.ref.WeakReference

/**
 * 底部「消息」未读角标 + 会话未读状态的全局唯一数据源。
 *
 * 数据来源优先级（阶段十三起服务端为准）：
 * 1) [SupabaseSocialApi.fetchUnreadSummary] 拉 chat_unread_summary：按 chat_reads 的
 *    last_read_at 计算真实未读，冷启动、切前台、断线重连都以它为准，红点不丢不虚高；
 * 2) chat_messages 的 Realtime INSERT（[MessageNotifier] 里那条进程内单连接）收到即 +1，
 *    只为「立刻亮」服务，后续会被服务端校准覆盖；
 * 3) 进入某个会话立刻摘掉它（[clearFor]），并同步把 chat_reads 写前进；
 * 4) 定时轮询 [POLL_INTERVAL_MS] 兜底，防断线期间漏计。
 *
 * 角标语义与桌面端一致：未读「会话数」。会话列表项红点复用同一份数据（[hasUnread]），
 * 保证底部角标与列表项永远一致。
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
                refreshPendingRequests(ctx)
                main.postDelayed(this, POLL_INTERVAL_MS)
            }
        }
    }

    /** peerId -> 未读条数；只保留 >0 的会话，key 集合即「未读会话集合」。 */
    private val unreadCounts = LinkedHashMap<String, Int>()

    /** 待处理好友申请数量，驱动底部「好友」Tab 角标。 */
    private var pendingRequests = 0

    /** 会话列表等页面用它在红点变化时刷新。 */
    private val listeners = LinkedHashSet<() -> Unit>()

    /** 主界面 onResume 挂上角标容器，并启动兜底轮询。 */
    fun attach(ctx: Context, nav: BottomNavigationView) {
        appContext = ctx.applicationContext
        navRef = WeakReference(nav)
        render()
        if (!polling) {
            polling = true
            refreshFromServer(ctx.applicationContext)
            refreshPendingRequests(ctx.applicationContext)
            main.postDelayed(pollTask, POLL_INTERVAL_MS)
        }
    }

    /** 主界面 onPause：解绑视图，停掉轮询（避免后台空转）。 */
    fun detach() {
        navRef = null
        polling = false
        main.removeCallbacks(pollTask)
    }

    /** 注册未读状态变化的监听（会话列表刷新红点用）。 */
    fun addListener(listener: () -> Unit) {
        listeners.add(listener)
    }

    fun removeListener(listener: () -> Unit) {
        listeners.remove(listener)
    }

    /** 该会话是否有未读：底部角标与会话列表项共用同一判定。 */
    fun hasUnread(peerId: String): Boolean = unreadCounts[peerId]?.let { it > 0 } == true

    fun countFor(peerId: String): Int = unreadCounts[peerId] ?: 0

    /** 当前待处理好友申请数量（好友页与底部 Tab 共用）。 */
    fun pendingRequestCount(): Int = pendingRequests

    /** 好友页拉完申请列表后回填数量，驱动底部「好友」Tab 角标。 */
    fun setPendingRequests(count: Int) {
        val safe = if (count < 0) 0 else count
        runOnMain {
            if (pendingRequests == safe) return@runOnMain
            pendingRequests = safe
            render()
            notifyListeners()
        }
    }

    /** 主动向服务端校准申请数量（冷启动、切前台、轮询兜底）。 */
    fun refreshPendingRequests(ctx: Context) {
        if (!SessionStore.isLoggedIn(ctx)) {
            setPendingRequests(0)
            return
        }
        SupabaseSocialApi.fetchIncomingRequestCount(ctx) { result ->
            val count = result.getOrNull() ?: return@fetchIncomingRequestCount
            setPendingRequests(count)
        }
    }

    /**
     * Realtime 收到一条发给自己的新消息：立刻把该会话标记为未读并刷新角标。
     * 由 [MessageNotifier] 调用，已经在对应聊天室内的情况不会走到这里。
     */
    fun notifyIncoming(peerId: String) {
        if (peerId.isBlank()) return
        runOnMain {
            unreadCounts[peerId] = (unreadCounts[peerId] ?: 0) + 1
            render()
            notifyListeners()
        }
    }

    /** 进入某个会话：立即清零该会话的未读，不等轮询。 */
    fun clearFor(peerId: String) {
        if (peerId.isBlank()) return
        runOnMain {
            if (unreadCounts.remove(peerId) != null) {
                render()
                notifyListeners()
            }
        }
    }

    /** 退出登录/注销时清空（本地已读水位由调用方一并清）。 */
    fun reset() {
        runOnMain {
            unreadCounts.clear()
            pendingRequests = 0
            render()
            notifyListeners()
        }
    }

    /** 用服务端统计整体覆盖本地未读集合：冷启动、切前台、轮询校准都走这里。 */
    fun refreshFromServer(ctx: Context) {
        if (!SessionStore.isLoggedIn(ctx)) {
            reset()
            return
        }
        SupabaseSocialApi.fetchUnreadSummary(ctx) { result ->
            val map = result.getOrNull() ?: return@fetchUnreadSummary
            runOnMain {
                unreadCounts.clear()
                unreadCounts.putAll(map.filterValues { it > 0 })
                render()
                notifyListeners()
            }
        }
    }

    private fun notifyListeners() {
        if (listeners.isEmpty()) return
        listeners.toList().forEach { it.invoke() }
    }

    private fun render() {
        val nav = navRef?.get() ?: return
        val count = unreadCounts.size
        if (count <= 0) {
            nav.removeBadge(R.id.tab_messages)
        } else {
            nav.getOrCreateBadge(R.id.tab_messages).apply {
                maxCharacterCount = 3
                number = count
                isVisible = true
            }
        }
        val requests = pendingRequests
        if (requests <= 0) {
            nav.removeBadge(R.id.tab_friends)
        } else {
            nav.getOrCreateBadge(R.id.tab_friends).apply {
                maxCharacterCount = 3
                number = requests
                isVisible = true
            }
        }
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post(block)
    }
}
