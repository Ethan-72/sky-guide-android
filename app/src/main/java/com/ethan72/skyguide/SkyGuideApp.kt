package com.ethan72.skyguide

import android.app.Application

/** 进程启动即应用深色模式偏好，保证任何页面（含 WebView 容器）首帧主题正确。 */
class SkyGuideApp : Application() {
    override fun onCreate() {
        super.onCreate()
        ThemePrefs.apply(this)
        // 模块四：进程级消息监听与通知渠道，登录态由 MessageNotifier 自己判断
        MessageNotifier.init(this)
    }
}
