package com.ethan72.skyguide

import android.Manifest
import android.app.Activity
import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.TaskStackBuilder
import androidx.core.content.ContextCompat

/**
 * 模块四：全局消息提醒。
 *
 * 进程内只保留一条 Realtime 连接，收到「发给当前用户」的消息时：
 * - 前台且当前不在对应聊天室：在当前页面顶部弹横幅，点击进聊天；
 * - 后台但进程存活：发高优先级系统通知，点击进聊天；
 * - 已经在对应聊天室：什么都不做，消息由聊天页自己追加。
 *
 * 限制：纯 WebSocket 连接，App 被系统杀掉或深度休眠后可能断连，
 * 本阶段只保证前台与存活后台能收到提醒。
 */
object MessageNotifier {

    private const val CHANNEL_ID = "skyguide_new_message"
    /** 同一会话短时间内的重复提醒间隔，防止轰炸。 */
    private const val DEDUPE_MS = 4_000L
    private const val BANNER_SHOW_MS = 5_000L

    private val main = Handler(Looper.getMainLooper())
    private var app: Application? = null
    private var realtime: SupabaseRealtimeClient? = null
    private var currentActivity: Activity? = null
    private var resumedCount = 0
    private var banner: View? = null
    private val lastAlert = mutableMapOf<String, Long>()

    /** 在 Application.onCreate 调用一次：注册生命周期、建通知渠道、已登录则启动监听。 */
    fun init(application: Application) {
        app = application
        createChannel(application)
        application.registerActivityLifecycleCallbacks(object :
            Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit

            override fun onActivityStarted(activity: Activity) {
                resumedCount += 1
                currentActivity = activity
            }

            override fun onActivityResumed(activity: Activity) {
                currentActivity = activity
            }

            override fun onActivityPaused(activity: Activity) = Unit

            override fun onActivityStopped(activity: Activity) {
                resumedCount -= 1
                if (resumedCount <= 0) {
                    resumedCount = 0
                    currentActivity = null
                }
            }

            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit

            override fun onActivityDestroyed(activity: Activity) {
                if (currentActivity === activity) currentActivity = null
            }
        })
        if (SessionStore.hasSocialIdentity(application)) start()
    }

    /** 登录成功后调用；未登录/游客态不会建立连接。 */
    fun start() {
        val ctx = app ?: return
        if (!SessionStore.hasSocialIdentity(ctx) || realtime != null) return
        val client = SupabaseRealtimeClient(ctx, onInsert = { onIncoming(it) })
        realtime = client
        client.connect()
    }

    /** 退出登录 / 注销账号后调用，断开连接并清掉防重复记录与横幅。 */
    fun stop() {
        realtime?.disconnect()
        realtime = null
        lastAlert.clear()
        removeBanner()
        UnreadBadgeCenter.reset()
    }

    private fun createChannel(ctx: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = ctx.getSystemService(NotificationManager::class.java) ?: return
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val channel = NotificationChannel(
            CHANNEL_ID,
            ctx.getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = ctx.getString(R.string.notification_channel_desc)
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 250, 120, 250)
            setSound(Settings.System.DEFAULT_NOTIFICATION_URI, attrs)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        manager.createNotificationChannel(channel)
    }

    private fun onIncoming(msg: SocialMessage) {
        val ctx = app ?: return
        val myId = SessionStore.userId(ctx) ?: return
        // 自己发出去的消息由聊天页即时展示，不需要提醒自己
        if (msg.receiverId != myId) return

        val peer = msg.senderId
        val activity = currentActivity
        if (activity is ChatActivity &&
            activity.intent.getStringExtra(ChatActivity.EXTRA_PEER_ID) == peer
        ) {
            UnreadBadgeCenter.clearFor(peer)
            return
        }

        // 角标走实时链路：Realtime INSERT 一到就点亮，不再等 45 秒兜底轮询
        UnreadBadgeCenter.notifyIncoming(peer)

        val now = System.currentTimeMillis()
        if (now - (lastAlert[peer] ?: 0L) < DEDUPE_MS) return
        lastAlert[peer] = now

        SupabaseSocialApi.fetchProfile(ctx, peer) { result ->
            val hit = result.getOrNull()
            val name = hit?.nickname?.takeIf { it.isNotBlank() }
                ?: hit?.skyId?.takeIf { it.isNotBlank() }
                ?: peer.take(8)
            val summary = if (msg.messageType == "sticker") {
                ctx.getString(R.string.chat_sticker_content)
            } else {
                ChatText.preview(msg.content).orEmpty()
            }
            val text = ctx.getString(R.string.notification_message_format, name, summary)
            main.post {
                if (resumedCount > 0 && currentActivity != null) {
                    showBanner(text, peer, name)
                } else {
                    showSystemNotification(ctx, text, peer, name)
                }
            }
        }
    }

    private fun showBanner(text: String, peerId: String, peerName: String) {
        val activity = currentActivity ?: return
        removeBanner()
        val decor = activity.window.decorView as? FrameLayout ?: return
        val view = LayoutInflater.from(activity).inflate(R.layout.view_message_banner, decor, false)
        view.findViewById<TextView>(R.id.tvBannerText).text = text
        view.setOnClickListener {
            openChat(activity, peerId, peerName)
            removeBanner()
        }
        val statusBar = activity.resources
            .getIdentifier("status_bar_height", "dimen", "android")
            .takeIf { it > 0 }
            ?.let { activity.resources.getDimensionPixelSize(it) }
            ?: 0
        val lp = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            gravity = Gravity.TOP
            topMargin = statusBar + 8
        }
        decor.addView(view, lp)
        banner = view
        main.postDelayed({ if (banner === view) removeBanner() }, BANNER_SHOW_MS)
    }

    private fun removeBanner() {
        banner?.let { (it.parent as? FrameLayout)?.removeView(it) }
        banner = null
    }

    private fun showSystemNotification(ctx: Context, text: String, peerId: String, peerName: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) return

        val intent = Intent(ctx, ChatActivity::class.java).apply {
            putExtra(ChatActivity.EXTRA_PEER_ID, peerId)
            putExtra(ChatActivity.EXTRA_PEER_NAME, peerName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val pending = TaskStackBuilder.create(ctx)
            .addNextIntentWithParentStack(intent)
            .getPendingIntent(
                peerId.hashCode(),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

        val notification = NotificationCompat.Builder(ctx, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_ice_cube)
            .setContentTitle(ctx.getString(R.string.notification_title))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setDefaults(NotificationCompat.DEFAULT_SOUND or NotificationCompat.DEFAULT_VIBRATE)
            .setLights(Notification.DEFAULT_LIGHTS, 500, 500)
            .setAutoCancel(true)
            .setContentIntent(pending)
            .build()
        NotificationManagerCompat.from(ctx).notify(peerId.hashCode(), notification)
    }

    private fun openChat(ctx: Context, peerId: String, peerName: String) {
        val intent = Intent(ctx, ChatActivity::class.java).apply {
            putExtra(ChatActivity.EXTRA_PEER_ID, peerId)
            putExtra(ChatActivity.EXTRA_PEER_NAME, peerName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        ctx.startActivity(intent)
    }
}
