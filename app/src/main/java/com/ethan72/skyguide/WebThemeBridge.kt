package com.ethan72.skyguide

import android.content.Context
import android.webkit.WebView

/**
 * 原生 <-> H5 日夜模式联动桥。
 *
 * 原生切换深色模式后，通过 evaluateJavascript 把当前状态注入 H5：
 * 设置 html[data-theme]、class dark/light、color-scheme、theme-color，
 * 并派发 sky-theme-change 事件，H5 侧 window.SkyTheme 监听后立即套用样式。
 */
object WebThemeBridge {

    fun isDark(ctx: Context): Boolean = ThemePrefs.isDarkNow(ctx)

    fun apply(webView: WebView?, ctx: Context) {
        val wv = webView ?: return
        wv.evaluateJavascript(script(isDark(ctx)), null)
    }

    fun script(dark: Boolean): String {
        val flag = if (dark) "true" else "false"
        return """
            (function(){
              var dark = $flag;
              var root = document.documentElement;
              if (!root) { return; }
              root.setAttribute('data-theme', dark ? 'dark' : 'light');
              root.classList.toggle('dark', dark);
              root.classList.toggle('light', !dark);
              root.style.colorScheme = dark ? 'dark' : 'light';
              try {
                root.style.backgroundColor = dark ? '#0f1115' : '#EEF1F7';
                var body = document.body;
                if (body) {
                  body.style.setProperty('background-color', dark ? '#0f1115' : '#EEF1F7', 'important');
                  body.style.setProperty('color', dark ? '#e8e8e8' : '#1a1a1a', 'important');
                }
              } catch (e) {}
              try {
                var meta = document.querySelector('meta[name="theme-color"]');
                if (!meta) {
                  meta = document.createElement('meta');
                  meta.setAttribute('name', 'theme-color');
                  document.head.appendChild(meta);
                }
                meta.setAttribute('content', dark ? '#0f1115' : '#ffffff');
              } catch (e) {}
              try {
                window.dispatchEvent(new CustomEvent('sky-theme-change', { detail: { dark: dark } }));
              } catch (e) {}
            })();
        """.trimIndent()
    }
}
