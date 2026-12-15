package com.ethan72.skyguide

import android.content.Context
import android.webkit.WebView

/**
 * 原生 <-> H5 日夜模式联动桥。
 *
 * 原生切换深色模式后，通过 evaluateJavascript 把当前状态注入 H5：
 * 设置 window.__SKY_NATIVE_THEME__、html[data-theme]、class dark/light、color-scheme、theme-color，
 * 派发 sky-theme-change 事件（H5 侧 index.vue 监听后切 .page 的 theme-light / theme-dark），
 * 并注入一层浅色兜底样式，防止 H5 里残留深色 scoped / 内联样式把下半屏留成黑底。
 */
object WebThemeBridge {

    private const val STYLE_ID = "sky-theme-bridge"

    /** 浅色兜底：优先覆盖 CSS 变量（不破坏玻璃结构），再兜容器的背景与文字 */
    private val LIGHT_FALLBACK_CSS = buildString {
        append("html[data-theme=\"light\"] .page,")
        append("html[data-theme=\"light\"] .theme-dark{")
        append("--bg:#EDF1F7 !important;")
        append("--text:#0B0D12 !important;")
        append("--text-dim:rgba(11,13,18,0.58) !important;")
        append("--text-faint:rgba(11,13,18,0.38) !important;")
        append("--glass-bg:rgba(255,255,255,0.66) !important;")
        append("--glass-bg-2:rgba(255,255,255,0.46) !important;")
        append("--glass-bd:rgba(255,255,255,0.92) !important;")
        append("--glass-hl:rgba(255,255,255,1) !important;")
        append("--glass-hl-btm:rgba(255,255,255,0.55) !important;")
        append("--glass-rim:rgba(255,255,255,0.65) !important;")
        append("--sheen:rgba(255,255,255,0.55) !important;")
        append("--line:rgba(11,13,18,0.06) !important;")
        append("--seg-bg:rgba(255,255,255,0.55) !important;")
        append("--seg-thumb:rgba(255,255,255,0.95) !important;")
        append("--seg-txt-on:#0B0D12 !important;")
        append("}")
        append("html[data-theme=\"light\"] body{background-color:#EDF1F7 !important;color:#0B0D12 !important;}")
        append("html[data-theme=\"light\"] .page{background-color:#EDF1F7 !important;color:#0B0D12 !important;}")
        append("html[data-theme=\"light\"] .glass,")
        append("html[data-theme=\"light\"] .list,")
        append("html[data-theme=\"light\"] .card,")
        append("html[data-theme=\"light\"] .poster-card,")
        append("html[data-theme=\"light\"] .guide-strip{")
        append("background-color:rgba(255,255,255,0.72) !important;")
        append("color:#0B0D12 !important;")
        append("border-color:rgba(255,255,255,0.92) !important;")
        append("}")
        append("html[data-theme=\"light\"] .task,")
        append("html[data-theme=\"light\"] .task-text,")
        append("html[data-theme=\"light\"] .section-title{")
        append("background-color:transparent !important;")
        append("color:#0B0D12 !important;")
        append("}")
    }

    fun isDark(ctx: Context): Boolean = ThemePrefs.isDarkNow(ctx)

    fun apply(webView: WebView?, ctx: Context) {
        val wv = webView ?: return
        wv.evaluateJavascript(script(isDark(ctx)), null)
    }

    /**
     * 页面刚开始加载时先种一个全局标记，让 H5 首屏脚本（index.html 里同步执行的那段）
     * 就能读到原生主题，避免「先按时间渲染成深色、桥接完再闪成浅色」。
     */
    fun applyEarly(webView: WebView?, ctx: Context) {
        val wv = webView ?: return
        val theme = if (isDark(ctx)) "dark" else "light"
        wv.evaluateJavascript("try{window.__SKY_NATIVE_THEME__='$theme';}catch(e){}", null)
    }

    fun script(dark: Boolean): String {
        val flag = if (dark) "true" else "false"
        val theme = if (dark) "dark" else "light"
        val css = LIGHT_FALLBACK_CSS.replace("\\", "\\\\").replace("'", "\\'")
        return """
            (function(){
              var dark = $flag;
              var root = document.documentElement;
              if (!root) { return; }
              try { window.__SKY_NATIVE_THEME__ = '$theme'; } catch (e) {}
              root.setAttribute('data-theme', '$theme');
              root.classList.toggle('dark', dark);
              root.classList.toggle('light', !dark);
              root.style.colorScheme = dark ? 'dark' : 'light';
              try {
                root.style.backgroundColor = dark ? '#0f1115' : '#EDF1F7';
                var body = document.body;
                if (body) {
                  body.style.setProperty('background-color', dark ? '#0f1115' : '#EDF1F7', 'important');
                  body.style.setProperty('color', dark ? '#e8e8e8' : '#0B0D12', 'important');
                }
              } catch (e) {}
              try {
                var meta = document.querySelector('meta[name="theme-color"]');
                if (!meta) {
                  meta = document.createElement('meta');
                  meta.setAttribute('name', 'theme-color');
                  document.head.appendChild(meta);
                }
                meta.setAttribute('content', dark ? '#0f1115' : '#EDF1F7');
              } catch (e) {}
              // 浅色兜底样式：浅色时挂载，深色时摘掉，保证不残留深色底
              try {
                var el = document.getElementById('$STYLE_ID');
                if (dark) {
                  if (el && el.parentNode) { el.parentNode.removeChild(el); }
                } else {
                  if (!el) {
                    el = document.createElement('style');
                    el.id = '$STYLE_ID';
                    (document.head || root).appendChild(el);
                  }
                  el.textContent = '$css';
                }
              } catch (e) {}
              try {
                window.dispatchEvent(new CustomEvent('sky-theme-change', { detail: { dark: dark } }));
              } catch (e) {}
            })();
        """.trimIndent()
    }
}
