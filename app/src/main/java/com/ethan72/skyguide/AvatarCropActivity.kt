package com.ethan72.skyguide

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors

/**
 * 头像裁剪页。
 *
 * 选图后真正进入这里：拖动 / 双指缩放 / 1:1 框选，点「完成」才按当前框裁出
 * 512×512 JPEG（质量 90）写入 cache，再把路径回传给调用方上传。
 * 全程不上传原图，避免几 MB 大图直传导致 Storage 超时/被拒。
 */
class AvatarCropActivity : AppCompatActivity() {

    private lateinit var cropView: AvatarCropView
    private lateinit var progress: ProgressBar
    private lateinit var btnConfirm: TextView

    private val worker = Executors.newSingleThreadExecutor()
    private var sourceBitmap: Bitmap? = null
    private var loading = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_avatar_crop)

        cropView = findViewById(R.id.cropView)
        progress = findViewById(R.id.progressCrop)
        btnConfirm = findViewById(R.id.btnCropConfirm)

        findViewById<View>(R.id.btnCropCancel).setOnClickListener { finish() }
        btnConfirm.setOnClickListener { confirmCrop() }

        val uri = intent.data
        if (uri == null) {
            Toast.makeText(this, R.string.avatar_crop_failed, Toast.LENGTH_LONG).show()
            finish()
            return
        }
        btnConfirm.isEnabled = false
        loadBitmap(uri)
    }

    /** 解码时先按 2048 上限降采样，再按 EXIF 方向旋正，避免大图 OOM / 横竖颠倒。 */
    private fun loadBitmap(uri: Uri) {
        worker.execute {
            val bitmap = runCatching { decode(uri) }.getOrNull()
            runOnUiThread {
                if (isFinishing || isDestroyed) {
                    bitmap?.recycle()
                    return@runOnUiThread
                }
                loading = false
                progress.visibility = View.GONE
                if (bitmap == null) {
                    Toast.makeText(this, R.string.avatar_crop_failed, Toast.LENGTH_LONG).show()
                    finish()
                    return@runOnUiThread
                }
                sourceBitmap = bitmap
                cropView.setSourceBitmap(bitmap)
                btnConfirm.isEnabled = true
            }
        }
    }

    private fun decode(uri: Uri): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            ?: return null
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, MAX_EDGE)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, options)
        } ?: return null

        val degrees = runCatching {
            contentResolver.openInputStream(uri)?.use { input ->
                when (
                    ExifInterface(input).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_NORMAL
                    )
                ) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
            } ?: 0f
        }.getOrDefault(0f)

        if (degrees == 0f) return decoded
        return runCatching {
            Bitmap.createBitmap(
                decoded, 0, 0, decoded.width, decoded.height,
                Matrix().apply { postRotate(degrees) }, true
            )
        }.getOrDefault(decoded)
    }

    private fun sampleSize(width: Int, height: Int, maxEdge: Int): Int {
        var sample = 1
        var w = width
        var h = height
        while (w / 2 >= maxEdge && h / 2 >= maxEdge) {
            w /= 2
            h /= 2
            sample *= 2
        }
        return sample
    }

    private fun confirmCrop() {
        if (loading) {
            Toast.makeText(this, R.string.avatar_crop_loading, Toast.LENGTH_SHORT).show()
            return
        }
        btnConfirm.isEnabled = false
        progress.visibility = View.VISIBLE
        // 裁剪读的是 View 的矩阵，留在主线程算；只有压缩写文件放到后台
        val cropped = runCatching { cropView.cropSquare(OUTPUT_SIZE) }.getOrNull()
        if (cropped == null) {
            progress.visibility = View.GONE
            btnConfirm.isEnabled = true
            Toast.makeText(this, R.string.avatar_crop_write_failed, Toast.LENGTH_LONG).show()
            return
        }
        worker.execute {
            val file = runCatching {
                val dir = File(cacheDir, "avatar_crop").apply { mkdirs() }
                val out = File(dir, "crop_${System.currentTimeMillis()}.jpg")
                FileOutputStream(out).use { stream ->
                    cropped.compress(Bitmap.CompressFormat.JPEG, 90, stream)
                }
                if (!cropped.isRecycled) cropped.recycle()
                out
            }.getOrNull()

            runOnUiThread {
                if (isFinishing || isDestroyed) {
                    file?.delete()
                    return@runOnUiThread
                }
                if (file == null || !file.exists() || file.length() == 0L) {
                    progress.visibility = View.GONE
                    btnConfirm.isEnabled = true
                    Toast.makeText(this, R.string.avatar_crop_write_failed, Toast.LENGTH_LONG).show()
                    return@runOnUiThread
                }
                setResult(
                    RESULT_OK,
                    Intent().putExtra(EXTRA_RESULT_PATH, file.absolutePath)
                )
                finish()
            }
        }
    }

    override fun onDestroy() {
        worker.shutdownNow()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_RESULT_PATH = "extra_result_path"
        private const val MAX_EDGE = 2048
        private const val OUTPUT_SIZE = 512
    }
}
