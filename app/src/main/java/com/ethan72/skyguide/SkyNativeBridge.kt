package com.ethan72.skyguide

import android.content.Context
import android.webkit.JavascriptInterface

/**
 * 注入给本地 H5 的原生桥。
 *
 * 目前只做一件事：把第三方数据接口密钥从 BuildConfig 交给页面。
 * 这样密钥只存在于 local.properties（已 gitignore）与安装包内的 BuildConfig 中，
 * 不会随 assets/www 的构建产物被提交进仓库。
 *
 * 安全边界：只在加载本地 file:///android_asset/www/index.html 的 WebView 上注册，
 * 外部网页（扫码跳转等）不会拿到这个对象。
 */
class SkyNativeBridge(context: Context? = null) {

    private val appContext: Context? = context?.applicationContext

    /** 第三方接口密钥（local.properties 的 WEB_API_KEY），未配置时返回空串，H5 会给出缺 key 提示。 */
    @JavascriptInterface
    fun getApiKey(): String = BuildConfig.WEB_API_KEY

    /**
     * H5 里用户手动点「日 / 夜」时回写原生日夜设置。
     *
     * 不写回的话：系统深色时用户在页面里选「日」，下次进页面 WebThemeBridge 又把原生深色
     * 注入进来，页面被拉回黑色 —— 这是「白天黑底」的残留路径。
     */
    @JavascriptInterface
    fun setTheme(dark: Boolean): Boolean {
        val ctx = appContext ?: return false
        ThemePrefs.set(ctx, if (dark) ThemePrefs.MODE_DARK else ThemePrefs.MODE_LIGHT)
        return true
    }

    /** 运行平台标识，H5 侧做端上差异处理用。 */
    @JavascriptInterface
    fun getPlatform(): String = "android"

    /** 版本名，便于 H5 日志排查。 */
    @JavascriptInterface
    fun getVersionName(): String = BuildConfig.VERSION_NAME

    companion object {
        const val NAME = "SkyNative"
    }
}
