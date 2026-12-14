package com.ethan72.skyguide

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

/**
 * 个人资料页：改昵称、换头像。
 *
 * - 头像走相册：Android 13+ 申请 READ_MEDIA_IMAGES，以下版本申请 READ_EXTERNAL_STORAGE；
 *   权限只用来读用户主动选中的那张图，不做任何后台扫描；
 * - 昵称保存复用 [SupabaseSocialApi.upsertMyProfile]，光遇 ID 只读展示（好友搜索的唯一凭证）。
 */
class ProfileDetailActivity : AppCompatActivity() {

    private lateinit var etNickname: EditText
    private lateinit var etSkyId: EditText
    private lateinit var tvSkyIdNote: TextView
    private lateinit var tvAvatarLetter: TextView
    private lateinit var ivAvatar: ImageView
    private lateinit var btnSave: View

    private var currentProfile: ProfileHit? = null
    private var pendingPickAvatar = false

    private val pickImage = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) uploadAvatar(uri)
    }

    private val requestMediaPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                pickImage.launch("image/*")
            } else {
                Toast.makeText(this, R.string.avatar_permission_denied, Toast.LENGTH_LONG).show()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_profile_detail)

        etNickname = findViewById(R.id.etNickname)
        etSkyId = findViewById(R.id.etSkyId)
        tvSkyIdNote = findViewById(R.id.tvSkyIdNote)
        tvAvatarLetter = findViewById(R.id.tvAvatarLetter)
        ivAvatar = findViewById(R.id.ivAvatar)
        btnSave = findViewById(R.id.btnSave)

        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }
        findViewById<View>(R.id.boxAvatar).setOnClickListener { pickAvatarWithPermission() }
        findViewById<View>(R.id.tvChangeAvatar).setOnClickListener { pickAvatarWithPermission() }
        btnSave.setOnClickListener { saveProfile() }

        loadProfile()
    }

    private fun loadProfile() {
        if (!SessionStore.isLoggedIn(this)) {
            Toast.makeText(this, R.string.login_required_social, Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        SupabaseSocialApi.fetchMyProfile(this) { result ->
            if (isFinishing) return@fetchMyProfile
            val hit = result.getOrNull()
            currentProfile = hit
            render(hit)
        }
    }

    /** 只有 root@sky.com 允许修改光遇 ID（数据库触发器会再校验一次）。 */
    private fun isAdmin(): Boolean =
        SessionStore.email(this)?.trim().equals(ADMIN_EMAIL, ignoreCase = true) == true

    private fun render(hit: ProfileHit?) {
        val nickname = hit?.nickname?.takeIf { it.isNotBlank() }
            ?: SessionStore.email(this)?.substringBefore('@').orEmpty()
        etNickname.setText(nickname)
        etNickname.setSelection(etNickname.text.length)

        val skyId = hit?.skyId?.takeIf { it.isNotBlank() && !it.equals("null", true) }
        val admin = isAdmin()
        etSkyId.setText(skyId.orEmpty())
        etSkyId.isEnabled = admin
        etSkyId.isFocusable = admin
        etSkyId.isFocusableInTouchMode = admin
        etSkyId.alpha = if (admin) 1f else 0.65f
        tvSkyIdNote.setText(
            if (admin) R.string.profile_sky_id_admin_hint else R.string.profile_sky_id_immutable
        )
        tvAvatarLetter.text = nickname.take(1).uppercase().ifBlank { "?" }

        val url = hit?.avatarUrl?.takeIf { it.isNotBlank() }
        if (url != null) {
            ivAvatar.visibility = View.VISIBLE
            tvAvatarLetter.visibility = View.GONE
            AvatarLoader.load(ivAvatar, url)
        } else {
            ivAvatar.visibility = View.GONE
            ivAvatar.setImageDrawable(null)
            tvAvatarLetter.visibility = View.VISIBLE
        }
    }

    private fun mediaPermission(): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_IMAGES
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }

    private fun pickAvatarWithPermission() {
        val perm = mediaPermission()
        val granted = ContextCompat.checkSelfPermission(this, perm) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            pickImage.launch("image/*")
            return
        }
        pendingPickAvatar = true
        requestMediaPermission.launch(perm)
    }

    private fun uploadAvatar(uri: Uri) {
        val bytes = runCatching {
            contentResolver.openInputStream(uri)?.use { it.readBytes() }
        }.getOrNull()
        if (bytes == null || bytes.isEmpty()) {
            Toast.makeText(this, R.string.avatar_pick_failed, Toast.LENGTH_SHORT).show()
            return
        }
        val ext = contentResolver.getType(uri)?.substringAfter('/', "jpg") ?: "jpg"
        btnSave.isEnabled = false
        Toast.makeText(this, R.string.avatar_uploading, Toast.LENGTH_SHORT).show()
        SupabaseSocialApi.uploadAvatar(this, bytes, ext) { result ->
            if (isFinishing) return@uploadAvatar
            btnSave.isEnabled = true
            val error = result.exceptionOrNull()
            if (error != null) {
                Toast.makeText(
                    this,
                    getString(R.string.profile_save_failed_detail, error.message.orEmpty()),
                    Toast.LENGTH_LONG
                ).show()
                return@uploadAvatar
            }
            Toast.makeText(this, R.string.avatar_upload_success, Toast.LENGTH_SHORT).show()
            val newUrl = result.getOrNull()
            if (newUrl != null) {
                ivAvatar.visibility = View.VISIBLE
                tvAvatarLetter.visibility = View.GONE
                AvatarLoader.load(ivAvatar, newUrl)
            }
            loadProfile()
        }
    }

    private fun saveProfile() {
        val nickname = etNickname.text.toString().trim()
        if (nickname.isEmpty()) {
            etNickname.error = getString(R.string.error_nickname_empty)
            return
        }

        val admin = isAdmin()
        val typedSky = etSkyId.text.toString().trim()
        // 管理员：输入了就真正 PATCH sky_id；普通用户：永远不发 sky_id 字段
        val skyToSave: String? = if (admin) {
            if (typedSky.isEmpty()) {
                null
            } else {
                if (!SupabaseSocialApi.isValidSkyId(typedSky)) {
                    etSkyId.error = getString(R.string.error_sky_id_invalid)
                    return
                }
                typedSky
            }
        } else {
            if (currentProfile?.skyId.isNullOrBlank()) {
                Toast.makeText(this, R.string.profile_required_for_friend, Toast.LENGTH_LONG).show()
                return
            }
            null
        }

        btnSave.isEnabled = false
        SupabaseSocialApi.upsertMyProfile(this, nickname, skyToSave) { result ->
            if (isFinishing) return@upsertMyProfile
            btnSave.isEnabled = true
            val error = result.exceptionOrNull()
            when {
                error is SupabaseSocialApi.SkyIdTakenException ->
                    Toast.makeText(this, R.string.error_sky_id_taken, Toast.LENGTH_LONG).show()
                error is SupabaseSocialApi.SkyIdImmutableException ->
                    Toast.makeText(this, R.string.error_sky_id_immutable, Toast.LENGTH_LONG).show()
                error is SupabaseSocialApi.TablePermissionException ->
                    Toast.makeText(this, R.string.profile_save_no_permission, Toast.LENGTH_LONG).show()
                error != null ->
                    Toast.makeText(
                        this,
                        getString(R.string.profile_save_failed_detail, error.message.orEmpty()),
                        Toast.LENGTH_LONG
                    ).show()
                else -> {
                    Toast.makeText(this, R.string.profile_saved, Toast.LENGTH_SHORT).show()
                    finish()
                }
            }
        }
    }

    @Deprecated("保留兼容，仅提示")
    private fun showSettingsHint() {
        AlertDialog.Builder(this)
            .setMessage(R.string.permission_denied_settings)
            .setPositiveButton(R.string.action_got_it, null)
            .show()
    }

    companion object {
        /** 唯一允许修改光遇 ID 的管理员账号。 */
        private const val ADMIN_EMAIL = "root@sky.com"
    }
}
