package com.ethan72.skyguide

import android.Manifest
import android.content.ContentValues
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/**
 * 我的二维码页。
 *
 * - 二维码内容固定为 `SKYGUIDE:<光遇ID>`，扫一扫端解析同一协议；
 * - 保存图片：Android 10+ 走 MediaStore 的 Pictures/SkyGuide，无需存储权限；
 *   Android 10 以下需 WRITE_EXTERNAL_STORAGE，运行时申请。
 */
class QrCodeActivity : AppCompatActivity() {

    private lateinit var skyId: String
    private var qrBitmap: Bitmap? = null

    private val requestWrite = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) saveQrToGallery() else Toast.makeText(this, R.string.permission_denied_settings, Toast.LENGTH_LONG).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_qrcode)

        skyId = intent.getStringExtra(EXTRA_SKY_ID).orEmpty()
        val nickname = intent.getStringExtra(EXTRA_NICKNAME).orEmpty()

        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }
        findViewById<TextView>(R.id.tvNickname).text =
            nickname.takeIf { it.isNotBlank() } ?: SessionStore.email(this)?.substringBefore('@').orEmpty()
        findViewById<TextView>(R.id.tvSkyId).text = getString(R.string.friend_sky_id, skyId)

        if (skyId.isBlank()) {
            Toast.makeText(this, R.string.qr_login_required, Toast.LENGTH_LONG).show()
            finish()
            return
        }

        val bitmap = generateQr(PROTOCOL_PREFIX + skyId)
        if (bitmap == null) {
            Toast.makeText(this, R.string.qr_generate_failed, Toast.LENGTH_LONG).show()
            finish()
            return
        }
        qrBitmap = bitmap
        findViewById<ImageView>(R.id.ivQr).setImageBitmap(bitmap)
        findViewById<View>(R.id.btnSaveQr).setOnClickListener { saveQr() }
    }

    private fun generateQr(content: String): Bitmap? = runCatching {
        val size = 720
        val hints = mapOf(
            EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
            EncodeHintType.MARGIN to 1,
            EncodeHintType.CHARACTER_SET to "UTF-8"
        )
        val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, size, size, hints)
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        for (x in 0 until size) {
            for (y in 0 until size) {
                bmp.setPixel(x, y, if (matrix.get(x, y)) Color.parseColor("#FF11131A") else Color.WHITE)
            }
        }
        bmp
    }.getOrNull()

    private fun saveQr() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            val perm = Manifest.permission.WRITE_EXTERNAL_STORAGE
            if (ContextCompat.checkSelfPermission(this, perm) != PackageManager.PERMISSION_GRANTED) {
                requestWrite.launch(perm)
                return
            }
        }
        saveQrToGallery()
    }

    private fun saveQrToGallery() {
        val bmp = qrBitmap ?: return
        Toast.makeText(this, R.string.qr_saving, Toast.LENGTH_SHORT).show()
        val result = runCatching {
            val name = "SKYGUIDE_${skyId}_${System.currentTimeMillis()}.png"
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/SkyGuide")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
            }
            val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("无法在相册创建文件")
            contentResolver.openOutputStream(uri)?.use {
                if (!bmp.compress(Bitmap.CompressFormat.PNG, 100, it)) {
                    throw IllegalStateException("写入图片失败")
                }
            } ?: throw IllegalStateException("无法写入相册")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val done = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
                contentResolver.update(uri, done, null, null)
            }
            uri
        }
        result.onSuccess {
            Toast.makeText(this, R.string.qr_saved, Toast.LENGTH_SHORT).show()
        }.onFailure {
            Toast.makeText(
                this,
                getString(R.string.qr_save_failed, it.message.orEmpty()),
                Toast.LENGTH_LONG
            ).show()
        }
    }

    companion object {
        const val PROTOCOL_PREFIX = "SKYGUIDE:"
        const val EXTRA_SKY_ID = "sky_id"
        const val EXTRA_NICKNAME = "nickname"
    }
}
