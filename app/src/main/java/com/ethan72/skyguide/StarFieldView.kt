package com.ethan72.skyguide

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.sin
import kotlin.random.Random

/**
 * 开屏动画的星空背景。
 * 代码随机生成 15~20 颗星星：大小、最大亮度、闪烁相位与频率全部错开，
 * 避免整屏同步闪烁的机械感。
 */
class StarFieldView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private class Star(
        val xRatio: Float,
        val yRatio: Float,
        val radiusDp: Float,
        val alphaMax: Int,
        val phase: Float,
        val speed: Float
    )

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stars = ArrayList<Star>(20)
    private var animator: ValueAnimator? = null

    /** 已流逝的秒数，供闪烁相位计算。 */
    private var elapsedSec = 0f

    init {
        paint.color = Color.WHITE
        val rnd = Random(System.nanoTime())
        val count = rnd.nextInt(15, 21) // 15~20 颗
        repeat(count) {
            stars.add(
                Star(
                    xRatio = 0.05f + rnd.nextFloat() * 0.90f,
                    yRatio = 0.05f + rnd.nextFloat() * 0.90f,
                    radiusDp = 0.8f + rnd.nextFloat() * 2.0f,
                    alphaMax = 110 + rnd.nextInt(120),
                    phase = rnd.nextFloat(),
                    speed = 0.25f + rnd.nextFloat() * 0.60f
                )
            )
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (animator == null) {
            animator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 6000L
                repeatCount = ValueAnimator.INFINITE
                interpolator = LinearInterpolator()
                addUpdateListener {
                    elapsedSec = (it.animatedValue as Float) * 6f
                    invalidate()
                }
                start()
            }
        }
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val density = resources.displayMetrics.density
        for (star in stars) {
            val wave = sin((elapsedSec * star.speed + star.phase) * TWO_PI) // -1f..1f
            val factor = 0.35f + 0.65f * ((wave + 1f) / 2f)
            paint.alpha = (star.alphaMax * factor).toInt().coerceIn(0, 255)
            canvas.drawCircle(
                star.xRatio * w,
                star.yRatio * h,
                star.radiusDp * density,
                paint
            )
        }
    }

    private companion object {
        const val TWO_PI = (2.0 * Math.PI).toFloat()
    }
}
