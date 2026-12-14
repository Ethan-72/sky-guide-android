package com.ethan72.skyguide

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import java.io.File

/**
 * 个人资料页：改昵称、换头像。
 *
 * - 头像：系统 Photo Picker 选图 → 1:1 裁剪 → 压缩后上传（Android 13+ 不再申请相册权限，
 *   低版本仍动态申请；拒绝只 Toast）；
 * - 昵称保存复用 [SupabaseSocialApi.upsertMyProfile]；
 * - 光遇 ID 仅 root@sky.com 可改，写入走数据库 RPC（security definer 再校验一次身份与唯一性）。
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

    private val pickImage = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) startCrop(uri)
    }

    private val cropAvatar = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode != Activity.RESULT_OK) return@registerForActivityResult
        val path = result.data?.getStringExtra(AvatarCropActivity.EXTRA_RESULT_PATH) ?: return@registerForActivityResult
        uploadAvatar(File(path))
    }

    /** 低版本系统图库（ACTION_PICK），不走文档选择器。 */
    private val legacyPickAvatar = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode != Activity.RESULT_OK) return@registerForActivityResult
        result.data?.data?.let { startCrop(it) }
    }

    private val requestMediaPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                openGallery()
            } else {
                // 拒绝只提示、不打开相册；被永久拒绝时提示去系统设置里开启
                val stuck = !ActivityCompat.shouldShowRequestPermissionRationale(this, mediaPermission())
                Toast.makeText(
                    this,
                    if (stuck) R.string.permission_denied_settings else R.string.avatar_permission_denied,
                    Toast.LENGTH_LONG
                ).show()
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

    /** 只有 root@sky.com 允许修改光遇 ID（本地判断用于 UI，数据库 RPC 会再校验一次）。 */
    private fun isAdmin(): Boolean = SupabaseSocialApi.isAdminAccount(this)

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
        tvAvatarLetter.text = ChatText.firstGrapheme(nickname, "?")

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

    /** 13+ 要 READ_MEDIA_IMAGES；Android 14 用户选「仅选中的照片」时只授 VISUAL_USER_SELECTED。 */
    private fun hasMediaPermission(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_IMAGES) ==
                PackageManager.PERMISSION_GRANTED
            ) return true
            return Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
                ContextCompat.checkSelfPermission(
                    this, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
                ) == PackageManager.PERMISSION_GRANTED
        }
        return ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE) ==
            PackageManager.PERMISSION_GRANTED
    }

    /** 点头像一律先动态申请相册权限；没授权只提示、不打开相册。 */
    private fun pickAvatarWithPermission() {
        if (hasMediaPermission()) {
            openGallery()
            return
        }
        pendingPickAvatar = true
        requestMediaPermission.launch(mediaPermission())
    }

    private fun openGallery() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        } else {
            legacyPickAvatar.launch(
                Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
            )
        }
    }

    private fun startCrop(uri: Uri) {
        cropAvatar.launch(Intent(this, AvatarCropActivity::class.java).setData(uri))
    }

    /** 上传裁剪后的 512×512 JPEG；先确认 token 身份，再把行数校验交给 API 层。 */
    private fun uploadAvatar(file: File) {
        val bytes = runCatching { file.readBytes() }.getOrNull()
        file.delete()
        if (bytes == null || bytes.isEmpty()) {
            Toast.makeText(this, R.string.avatar_pick_failed, Toast.LENGTH_SHORT).show()
            return
        }
        btnSave.isEnabled = false
        Toast.makeText(this, R.string.avatar_uploading, Toast.LENGTH_SHORT).show()
        SupabaseSocialApi.uploadAvatar(this, bytes, "jpg") { result ->
            if (isFinishing) return@uploadAvatar
            btnSave.isEnabled = true
            val error = result.exceptionOrNull()
            if (error != null) {
                Toast.makeText(
                    this,
                    getString(R.string.avatar_upload_failed_detail, error.message.orEmpty()),
                    Toast.LENGTH_LONG
                ).show()
                return@uploadAvatar
            }
            Toast.makeText(this, R.string.avatar_upload_success, Toast.LENGTH_SHORT).show()
            val newUrl = result.getOrNull()
            if (newUrl != null) {
                AvatarLoader.clear()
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
        // 管理员：输入了就真正写 sky_id（空值不允许，避免误清空好友搜索凭证）；普通用户：永远不发 sky_id
        val currentSky = currentProfile?.skyId?.takeIf { it.isNotBlank() && !it.equals("null", true) }
        val skyToSave: String? = if (admin) {
            if (typedSky.isEmpty()) {
                etSkyId.error = getString(R.string.error_sky_id_empty)
                return
            }
            if (!SupabaseSocialApi.isValidSkyId(typedSky)) {
                etSkyId.error = getString(R.string.error_sky_id_invalid)
                return
            }
            if (typedSky == currentSky) null else typedSky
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
                    val saved = result.getOrNull()
                    // 服务端返回的行必须真的带上新 ID，否则不能提示「已保存」
                    if (skyToSave != null && saved?.skyId != skyToSave) {
                        Toast.makeText(
                            this,
                            getString(R.string.profile_save_failed_detail, "光遇ID未写入数据库"),
                            Toast.LENGTH_LONG
                        ).show()
                        return@upsertMyProfile
                    }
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
        /** 与 SupabaseSocialApi 保持一致：仅 root@sky.com 可改光遇 ID。 */
        private const val ADMIN_EMAIL = "root@sky.com"
    }
}
