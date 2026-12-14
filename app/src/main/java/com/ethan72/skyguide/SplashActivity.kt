package com.ethan72.skyguide

import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.animation.DecelerateInterpolator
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
        const val LOGO_RISE_DP = 120f
        const val LOGO_DURATION_MS = 720L
        const val TITLE_DURATION_MS = 520L
        const val TITLE_DELAY_MS = 180L
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_splash)

        val glow = findViewById<View>(R.id.splashGlow)
        val logo = findViewById<View>(R.id.splashLogo)
        val title = findViewById<View>(R.id.splashTitle)

        val rise = LOGO_RISE_DP * resources.displayMetrics.density
        logo.translationY = rise
        logo.alpha = 0f
        title.translationY = rise * 0.45f
        title.alpha = 0f
        glow.alpha = 0f

        // Logo：从底端上浮 + 淡入
        AnimatorSet().apply {
            playTogether(
                ObjectAnimator.ofFloat(logo, View.TRANSLATION_Y, rise, 0f),
                ObjectAnimator.ofFloat(logo, View.ALPHA, 0f, 1f)
            )
            duration = LOGO_DURATION_MS
            interpolator = DecelerateInterpolator()
            start()
        }

        // 文字：稍晚一点跟上，节奏更自然
        AnimatorSet().apply {
            playTogether(
                ObjectAnimator.ofFloat(title, View.TRANSLATION_Y, rise * 0.45f, 0f),
                ObjectAnimator.ofFloat(title, View.ALPHA, 0f, 1f)
            )
            duration = TITLE_DURATION_MS
            startDelay = TITLE_DELAY_MS
            interpolator = DecelerateInterpolator()
            start()
        }

        // 光晕：先淡入，再缓慢呼吸
        val glowFadeIn = ObjectAnimator.ofFloat(glow, View.ALPHA, 0f, 1f).apply {
            duration = 900L
            interpolator = DecelerateInterpolator()
        }
        val glowBreath = ObjectAnimator.ofFloat(glow, View.ALPHA, 1f, 0.62f, 1f).apply {
            duration = 1600L
        }
        AnimatorSet().apply {
            playSequentially(glowFadeIn, glowBreath)
            start()
        }

        logo.postDelayed({ goNext() }, HOLD_MS)
    }

    private fun goNext() {
        if (isFinishing || isDestroyed) return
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
