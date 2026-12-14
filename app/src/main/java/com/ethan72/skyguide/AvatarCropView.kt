package com.ethan72.skyguide

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import androidx.appcompat.widget.AppCompatImageView
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 1:1 头像裁剪视图。
 *
 * - 图片初始按「铺满」缩放，保证裁剪框里永远没有空白；
 * - 单指拖动、双指缩放、双击在 1x/2.5x 间切换；
 * - 位移实时 clamp，图片边缘不会被拖出裁剪框；
 * - [cropSquare] 用当前矩阵把屏幕裁剪框反算回原图坐标，输出正方形位图。
 *
 * 只处理静态位图：聊天里的自定义表情/GIF 不走这里，动图不会被静态化。
 */
class AvatarCropView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : AppCompatImageView(context, attrs) {

    private var source: Bitmap? = null
    private val transform = Matrix()
    private var scale = 1f
    private var minScale = 1f
    private var maxScale = 4f
    private var offsetX = 0f
    private var offsetY = 0f
    private var lastX = 0f
    private var lastY = 0f

    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2f)
        color = Color.WHITE
    }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(0.8f)
        color = Color.parseColor("#66FFFFFF")
    }
    private val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.5f)
        color = Color.parseColor("#CCFFFFFF")
    }

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val bmp = source ?: return false
                if (bmp.width == 0) return false
                val target = (scale * detector.scaleFactor).coerceIn(minScale, maxScale)
                if (target == scale) return false
                // 以双指中心为锚点缩放，视觉上图片不会“跳”
                val fx = detector.focusX
                val fy = detector.focusY
                val ratio = target / scale
                offsetX = fx - (fx - offsetX) * ratio
                offsetY = fy - (fy - offsetY) * ratio
                scale = target
                clampOffsets()
                applyTransform()
                return true
            }
        }
    )

    private val gestureDetector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true

            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (source == null) return false
                val target = if (scale > minScale * 1.4f) minScale else minScale * 2.5f
                val ratio = target / scale
                offsetX = e.x - (e.x - offsetX) * ratio
                offsetY = e.y - (e.y - offsetY) * ratio
                scale = target.coerceIn(minScale, maxScale)
                clampOffsets()
                applyTransform()
                return true
            }
        }
    )

    init {
        scaleType = ScaleType.MATRIX
        isClickable = true
    }

    /** 设置待裁剪图片；传 null 清空。 */
    fun setSourceBitmap(bitmap: Bitmap?) {
        source = bitmap
        if (bitmap == null) {
            setImageDrawable(null)
            return
        }
        setImageBitmap(bitmap)
        if (width > 0 && height > 0) resetTransform() else post { resetTransform() }
    }

    private fun resetTransform() {
        val bmp = source ?: return
        if (width == 0 || height == 0 || bmp.width == 0 || bmp.height == 0) return
        val vw = width.toFloat()
        val vh = height.toFloat()
        // 铺满：短边对齐，长边溢出，裁剪框内不会出现空白
        minScale = max(vw / bmp.width, vh / bmp.height)
        maxScale = minScale * 4f
        scale = minScale
        offsetX = (vw - bmp.width * scale) / 2f
        offsetY = (vh - bmp.height * scale) / 2f
        clampOffsets()
        applyTransform()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        resetTransform()
    }

    private fun applyTransform() {
        transform.setScale(scale, scale)
        transform.postTranslate(offsetX, offsetY)
        imageMatrix = transform
    }

    private fun clampOffsets() {
        val bmp = source ?: return
        val shownW = bmp.width * scale
        val shownH = bmp.height * scale
        offsetX = if (shownW <= width) {
            (width - shownW) / 2f
        } else {
            offsetX.coerceIn(width - shownW, 0f)
        }
        offsetY = if (shownH <= height) {
            (height - shownH) / 2f
        } else {
            offsetY.coerceIn(height - shownH, 0f)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (source == null) return false
        scaleDetector.onTouchEvent(event)
        gestureDetector.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastX = event.x
                lastY = event.y
                // 拖动过程中父容器不要抢事件
                parent?.requestDisallowInterceptTouchEvent(true)
            }

            MotionEvent.ACTION_MOVE -> {
                if (!scaleDetector.isInProgress) {
                    offsetX += event.x - lastX
                    offsetY += event.y - lastY
                    lastX = event.x
                    lastY = event.y
                    clampOffsets()
                    applyTransform()
                }
            }

            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL -> parent?.requestDisallowInterceptTouchEvent(false)
        }
        return true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        // 1:1 边框
        canvas.drawRect(0f, 0f, w, h, borderPaint)
        // 三分线，方便把人脸放中间
        canvas.drawLine(w / 3f, 0f, w / 3f, h, gridPaint)
        canvas.drawLine(w * 2f / 3f, 0f, w * 2f / 3f, h, gridPaint)
        canvas.drawLine(0f, h / 3f, w, h / 3f, gridPaint)
        canvas.drawLine(0f, h * 2f / 3f, w, h * 2f / 3f, gridPaint)
        // 圆形预览参考线，和「我」页圆形头像保持一致
        val radius = min(w, h) / 2f - dp(1f)
        canvas.drawCircle(w / 2f, h / 2f, radius, maskPaint)
    }

    /**
     * 按当前缩放/位移裁出正方形并缩放到 [target] 像素。
     * 返回 null 表示还没准备好（未设图或尺寸为 0）。
     */
    fun cropSquare(target: Int): Bitmap? {
        val bmp = source ?: return null
        if (width == 0 || height == 0 || target <= 0) return null
        val inverse = Matrix()
        if (!transform.invert(inverse)) return null
        val mapped = RectF(0f, 0f, width.toFloat(), height.toFloat())
        inverse.mapRect(mapped)

        var side = min(mapped.width(), mapped.height())
        if (side <= 1f) return null
        var left = mapped.centerX() - side / 2f
        var top = mapped.centerY() - side / 2f
        // 双保险：任何情况下都不让源矩形越出图片，避免边缘出现黑/白边
        side = min(side, min(bmp.width.toFloat(), bmp.height.toFloat()))
        left = left.coerceIn(0f, bmp.width - side)
        top = top.coerceIn(0f, bmp.height - side)

        val src = Rect(
            left.roundToInt(),
            top.roundToInt(),
            (left + side).roundToInt(),
            (top + side).roundToInt()
        )
        if (src.width() <= 0 || src.height() <= 0) return null

        val output = Bitmap.createBitmap(target, target, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(bmp, src, Rect(0, 0, target, target), paint)
        return output
    }

    private fun dp(value: Float): Float = value * resources.displayMetrics.density
}
