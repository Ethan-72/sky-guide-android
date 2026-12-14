package com.ethan72.skyguide

import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.animation.DecelerateInterpolator
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity

/**
 * 开屏页。
 * 纯黑背景 + 代码随机生成的星空，Logo 从底端上浮并淡入，背后淡蓝光晕呼吸，
 * 停留 2 秒后按登录态跳转主界面或登录页。
 */
class SplashActivity : AppCompatActivity() {

    private companion object {
        /** 总停留时长，动画结束后不再额外等待。 */
        const val HOLD_MS = 2000L

        /** 开屏最长停留：异常时也不超过 5 秒。 */
        const val TIMEOUT_MS = 5000L
        const val LOGO_RISE_DP = 120f
        const val LOGO_DURATION_MS = 720L
        const val TITLE_DURATION_MS = 520L
        const val TITLE_DELAY_MS = 180L
        const val PREFS = "splash_prefs"
        const val KEY_PLAYED = "splash_played"
    }

    /** 本次页面启动的动画集合，onDestroy 统一取消。 */
    private val running = ArrayList<android.animation.Animator>()
    private val logoHandler = android.os.Handler(android.os.Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_splash)

        // 开屏页不留返回栈：按返回与动画结束走同一出口，绝不退回开屏。
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                goNext()
            }
        })

        val glow = findViewById<View>(R.id.splashGlow)
        val logo = findViewById<View>(R.id.splashLogo)
        val title = findViewById<View>(R.id.splashTitle)

        val rise = LOGO_RISE_DP * resources.displayMetrics.density
        logo.translationY = rise
        logo.alpha = 0f
        title.translationY = rise * 0.45f
        title.alpha = 0f
        glow.alpha = 0f

        // 只有首次启动播放动画；之后再冷启动直接给终态并立即跳转，不再让用户干等 2 秒
        if (!isFirstLaunch()) {
            logo.translationY = 0f
            logo.alpha = 1f
            title.translationY = 0f
            title.alpha = 1f
            glow.alpha = 1f
            goNext()
            return
        }
        markLaunched()

        // Logo：从底端上浮 + 淡入
        val logoSet = AnimatorSet().apply {
            playTogether(
                ObjectAnimator.ofFloat(logo, View.TRANSLATION_Y, rise, 0f),
                ObjectAnimator.ofFloat(logo, View.ALPHA, 0f, 1f)
            )
            duration = LOGO_DURATION_MS
            interpolator = DecelerateInterpolator()
            start()
        }
        running += logoSet

        // 文字：稍晚一点跟上，节奏更自然
        val titleSet = AnimatorSet().apply {
            playTogether(
                ObjectAnimator.ofFloat(title, View.TRANSLATION_Y, rise * 0.45f, 0f),
                ObjectAnimator.ofFloat(title, View.ALPHA, 0f, 1f)
            )
            duration = TITLE_DURATION_MS
            startDelay = TITLE_DELAY_MS
            interpolator = DecelerateInterpolator()
            start()
        }
        running += titleSet

        // 光晕：先淡入，再缓慢呼吸
        val glowFadeIn = ObjectAnimator.ofFloat(glow, View.ALPHA, 0f, 1f).apply {
            duration = 900L
            interpolator = DecelerateInterpolator()
        }
        val glowBreath = ObjectAnimator.ofFloat(glow, View.ALPHA, 1f, 0.62f, 1f).apply {
            duration = 1600L
        }
        val glowSet = AnimatorSet().apply {
            playSequentially(glowFadeIn, glowBreath)
            start()
        }
        running += glowSet

        logoHandler.postDelayed({ goNext() }, HOLD_MS)
        // 兜底：动画回调异常或系统卡顿时，最长 5 秒也必进主界面
        logoHandler.postDelayed({ goNext() }, TIMEOUT_MS)
    }

    /** 首次启动标记存本地：卸载重装或清数据后会重新播一次。 */
    private fun isFirstLaunch(): Boolean {
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        return !prefs.getBoolean(KEY_PLAYED, false)
    }

    private fun markLaunched() {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_PLAYED, true).apply()
    }

    override fun onDestroy() {
        // 页面销毁时立刻停掉动画，避免 postDelayed 回调打到已销毁的 Activity
        running.forEach { it.cancel() }
        running.clear()
        logoHandler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    /** 是否已跳转：动画结束、返回键、超时兜底三条路径只允许跳一次。 */
    private var navigated = false

    private fun goNext() {
        if (isFinishing || isDestroyed || navigated) return
        navigated = true
        val target = if (SessionStore.isLoggedIn(this)) {
            MainActivity::class.java
        } else {
            LoginActivity::class.java
        }
        startActivity(Intent(this, target))
        @Suppress("DEPRECATION")
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
        finish()
    }
}
