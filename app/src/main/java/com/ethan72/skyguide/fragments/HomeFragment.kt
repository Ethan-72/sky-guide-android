package com.ethan72.skyguide.fragments

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.webkit.JsResult
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.ProgressBar
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.fragment.app.Fragment
import com.ethan72.skyguide.R
import com.ethan72.skyguide.SkyNativeBridge
import com.ethan72.skyguide.WebThemeBridge

/**
 * 首页：直接加载线上 H5，JS / DOM Storage / 网页内路由与弹窗均已开启。
 */
class HomeFragment : Fragment(R.layout.fragment_home) {

    private var webView: WebView? = null
    private var progressBar: ProgressBar? = null
    private var backCallback: OnBackPressedCallback? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        webView = view.findViewById(R.id.webView)
        progressBar = view.findViewById(R.id.progressBar)

        val wv = webView ?: return
        val settings = wv.settings
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.javaScriptCanOpenWindowsAutomatically = true
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = true
        settings.cacheMode = WebSettings.LOAD_DEFAULT
        settings.setSupportZoom(false)
        settings.builtInZoomControls = false
        settings.displayZoomControls = false
        // H5 已随 APK 打包，必须允许 WebView 读取 file:///android_asset 下的脚本与样式。
        settings.allowFileAccess = true
        @Suppress("DEPRECATION")
        settings.allowFileAccessFromFileURLs = true
        @Suppress("DEPRECATION")
        settings.allowUniversalAccessFromFileURLs = true
        settings.userAgentString = settings.userAgentString + " SkyGuideAndroid/1.0"

        // 原生 JS 桥：index.html 首屏脚本会读 window.SkyNative.getApiKey() 拿第三方接口密钥。
        // 早期版本只 import 了 SkyNativeBridge 却漏了 addJavascriptInterface，
        // 所以内嵌页永远拿不到 key，直接报「缺少接口密钥 / 长图加载失败」。
        // 只在加载本地 assets/www 的 WebView 上注册；外链由 handleUrl() 交给系统浏览器。
        wv.addJavascriptInterface(SkyNativeBridge(requireContext().applicationContext), SkyNativeBridge.NAME)

        wv.webViewClient = object : WebViewClient() {
            @Deprecated("Deprecated in Java")
            override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
                return handleUrl(url)
            }

            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean {
                return handleUrl(request?.url?.toString())
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                // 首屏脚本执行前先种原生主题标记，避免先按时间渲染成深色再闪成浅色
                WebThemeBridge.applyEarly(view, requireContext())
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                progressBar?.visibility = View.GONE
                // 页面加载完成即把原生端的日夜状态同步给 H5
                WebThemeBridge.apply(view, requireContext())
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                // 远程图片/接口失败由 H5 自己展示占位，只有主文档失败才提示整页加载失败。
                if (request?.isForMainFrame == true) {
                    Toast.makeText(
                        requireContext(),
                        R.string.webview_load_error,
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }

        wv.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                progressBar?.visibility = if (newProgress >= 100) View.GONE else View.VISIBLE
                progressBar?.progress = newProgress
            }

            override fun onJsAlert(
                view: WebView?,
                url: String?,
                message: String?,
                result: JsResult?
            ): Boolean {
                AlertDialog.Builder(requireContext())
                    .setTitle("提示")
                    .setMessage(message)
                    .setPositiveButton(android.R.string.ok) { _, _ -> result?.confirm() }
                    .setOnCancelListener { result?.cancel() }
                    .show()
                return true
            }

            override fun onJsConfirm(
                view: WebView?,
                url: String?,
                message: String?,
                result: JsResult?
            ): Boolean {
                AlertDialog.Builder(requireContext())
                    .setTitle("确认")
                    .setMessage(message)
                    .setPositiveButton(android.R.string.ok) { _, _ -> result?.confirm() }
                    .setNegativeButton(android.R.string.cancel) { _, _ -> result?.cancel() }
                    .setOnCancelListener { result?.cancel() }
                    .show()
                return true
            }

            override fun onJsPrompt(
                view: WebView?,
                url: String?,
                message: String?,
                defaultValue: String?,
                result: android.webkit.JsPromptResult?
            ): Boolean {
                val input = EditText(requireContext()).apply { setText(defaultValue) }
                AlertDialog.Builder(requireContext())
                    .setTitle("输入")
                    .setMessage(message)
                    .setView(input)
                    .setPositiveButton(android.R.string.ok) { _, _ ->
                        result?.confirm(input.text.toString())
                    }
                    .setNegativeButton(android.R.string.cancel) { _, _ -> result?.cancel() }
                    .setOnCancelListener { result?.cancel() }
                    .show()
                return true
            }
        }

        if (savedInstanceState == null) {
            wv.loadUrl(SITE_URL)
        } else {
            wv.restoreState(savedInstanceState)
        }

        backCallback = object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() {
                if (wv.canGoBack()) {
                    wv.goBack()
                } else {
                    isEnabled = false
                    requireActivity().onBackPressedDispatcher.onBackPressed()
                }
            }
        }
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, backCallback!!)
        backCallback?.isEnabled = !isHidden
    }

    override fun onResume() {
        super.onResume()
        // 从「我」页面切完深色模式回来时补一次注入，覆盖 WebView 恢复状态但未触发 onPageFinished 的情况
        WebThemeBridge.apply(webView, requireContext())
    }

    private fun handleUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return true
        if (url.startsWith(SITE_URL)) return false
        return try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            true
        } catch (e: Exception) {
            true
        }
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        backCallback?.isEnabled = !hidden
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        webView?.saveState(outState)
    }

    companion object {
        private const val SITE_URL = "file:///android_asset/www/index.html"
    }
}
