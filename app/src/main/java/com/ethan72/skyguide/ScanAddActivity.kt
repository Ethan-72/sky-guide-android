package com.ethan72.skyguide

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions

/**
 * 扫一扫加好友。
 *
 * 流程：相机动态权限 → zxing 扫码 → 解析 `SKYGUIDE:<光遇ID>` → 搜索 → 展示结果并发好友申请。
 * 任何一步异常都只提示并退出，不抛崩溃（无相机、权限拒绝、内容非法、网络失败统一兜底）。
 */
class ScanAddActivity : AppCompatActivity() {

    private var handled = false

    private val scanLauncher = registerForActivityResult(ScanContract()) { result ->
        val contents = result.contents
        if (contents.isNullOrBlank()) {
            finish()
            return@registerForActivityResult
        }
        handleScan(contents)
    }

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                startScan()
            } else {
                Toast.makeText(this, R.string.scan_camera_denied, Toast.LENGTH_LONG).show()
                finish()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (!SessionStore.isLoggedIn(this)) {
            Toast.makeText(this, R.string.scan_login_required, Toast.LENGTH_LONG).show()
            finish()
            return
        }

        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) startScan() else permissionLauncher.launch(Manifest.permission.CAMERA)
    }

    private fun startScan() {
        val options = ScanOptions().apply {
            setDesiredBarcodeFormats(ScanOptions.QR_CODE)
            setPrompt(getString(R.string.scan_prompt))
            setBeepEnabled(false)
            setOrientationLocked(true)
            setBarcodeImageEnabled(false)
        }
        runCatching { scanLauncher.launch(options) }.onFailure {
            Toast.makeText(this, R.string.camera_open_failed, Toast.LENGTH_LONG).show()
            finish()
        }
    }

    private fun handleScan(raw: String) {
        if (handled) return
        handled = true
        val skyId = parseSkyId(raw)
        if (skyId == null) {
            Toast.makeText(this, R.string.scan_invalid, Toast.LENGTH_LONG).show()
            finish()
            return
        }
        SupabaseSocialApi.searchBySkyId(this, skyId) { result ->
            if (isFinishing) return@searchBySkyId
            result.onFailure {
                Toast.makeText(this, R.string.toast_network_busy, Toast.LENGTH_LONG).show()
                finish()
            }.onSuccess { hit ->
                when {
                    hit == null -> {
                        Toast.makeText(this, R.string.scan_not_found, Toast.LENGTH_LONG).show()
                        finish()
                    }
                    hit.id == SessionStore.userId(this) -> {
                        Toast.makeText(this, R.string.scan_self, Toast.LENGTH_LONG).show()
                        finish()
                    }
                    else -> showConfirm(hit)
                }
            }
        }
    }

    /** 兼容 `SKYGUIDE:xxx`、带空白的文本，以及被包在 URL 参数里的同样内容。 */
    private fun parseSkyId(raw: String): String? {
        val text = raw.trim()
        val lower = text.lowercase()
        val index = lower.indexOf(PROTOCOL_PREFIX.lowercase())
        val candidate = if (index >= 0) {
            text.substring(index + PROTOCOL_PREFIX.length)
        } else {
            return null
        }.trim().trimEnd('/').substringBefore('&').substringBefore('?').trim()
        if (candidate.isEmpty()) return null
        return if (SupabaseSocialApi.isValidSkyId(candidate)) candidate else null
    }

    private fun showConfirm(hit: ProfileHit) {
        AlertDialog.Builder(this)
            .setTitle(R.string.scan_add_title)
            .setMessage(
                getString(R.string.scan_confirm_message, hit.nickname, hit.skyId)
            )
            .setNegativeButton(R.string.action_back) { _, _ -> finish() }
            .setPositiveButton(R.string.scan_send_request) { _, _ ->
                SupabaseSocialApi.sendFriendRequest(this, hit.id) { result ->
                    if (isFinishing) return@sendFriendRequest
                    if (result.isSuccess) {
                        Toast.makeText(this, R.string.scan_request_sent, Toast.LENGTH_LONG).show()
                    } else {
                        Toast.makeText(
                            this,
                            result.exceptionOrNull()?.message ?: getString(R.string.toast_network_busy),
                            Toast.LENGTH_LONG
                        ).show()
                    }
                    finish()
                }
            }
            .setCancelable(false)
            .show()
    }

    companion object {
        private const val PROTOCOL_PREFIX = "SKYGUIDE:"
    }
}
