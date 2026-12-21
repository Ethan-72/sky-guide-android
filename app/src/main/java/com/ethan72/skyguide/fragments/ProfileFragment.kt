package com.ethan72.skyguide.fragments

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import android.content.Context
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import com.ethan72.skyguide.AvatarCropActivity
import com.ethan72.skyguide.AvatarLoader
import com.ethan72.skyguide.ChatText
import com.ethan72.skyguide.LoginActivity
import com.ethan72.skyguide.MessageNotifier
import com.ethan72.skyguide.ProfileDetailActivity
import com.ethan72.skyguide.ProfileHit
import com.ethan72.skyguide.QrCodeActivity
import com.ethan72.skyguide.R
import com.ethan72.skyguide.SessionStore
import com.ethan72.skyguide.SettingsActivity
import com.ethan72.skyguide.SupabaseSocialApi
import java.io.File

/**
 * 「我」Tab：1:1 仿微信结构。
 *
 * - 头部资料卡片：大头像 + 昵称 + 光遇 ID，右上角二维码入口；点卡片进个人资料页；
 * - 分组菜单：个人资料 / 我的二维码、设置 / 关于我们、管理员入口（仅 root@sky.com）；
 * - 退出登录不再放在这一层，统一收进设置页，保持和微信一致的层级；
 * - 游客态：卡片与各行均引导去登录。
 */
class ProfileFragment : Fragment(R.layout.fragment_profile) {

    private lateinit var tvNickname: TextView
    private lateinit var tvSkyId: TextView
    private lateinit var tvAvatarLetter: TextView
    private lateinit var ivAvatar: ImageView
    private lateinit var tvGuestHint: TextView
    private lateinit var boxAdmin: View
    private lateinit var btnProfileAuth: Button
    private lateinit var groupAccount: View
    private lateinit var ivQrEntry: View

    private var selfProfile: ProfileHit? = null
    private var autoPromptedProfile = false

    // 点头像换图：系统相册选图 → 1:1 裁剪 → 压缩后上传；不再走文档选择器
    private val pickAvatar: ActivityResultLauncher<PickVisualMediaRequest> =
        registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            if (uri != null) startCrop(uri)
        }

    private val cropAvatar: ActivityResultLauncher<Intent> =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode != Activity.RESULT_OK) return@registerForActivityResult
            val path = result.data?.getStringExtra(AvatarCropActivity.EXTRA_RESULT_PATH) ?: return@registerForActivityResult
            uploadAvatar(File(path))
        }

    /** 低版本走系统图库 ACTION_PICK，避免落到文档选择器。 */
    private val legacyPickAvatar: ActivityResultLauncher<Intent> =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode != Activity.RESULT_OK) return@registerForActivityResult
            result.data?.data?.let { startCrop(it) }
        }

    private val requestAvatarPermission: ActivityResultLauncher<String> =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                openGallery()
            } else {
                // 拒绝就只提示，绝不打开相册；被勾了「不再询问」时直接引导去系统设置，
                // 否则用户会一直看到同一句提示却永远打不开选图
                if (!isAdded) return@registerForActivityResult
                val stuck = !ActivityCompat.shouldShowRequestPermissionRationale(
                    requireActivity(), avatarPermission()
                )
                Toast.makeText(
                    requireContext(),
                    if (stuck) R.string.permission_denied_settings else R.string.avatar_permission_denied,
                    Toast.LENGTH_LONG
                ).show()
            }
        }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val ctx = requireContext()
        tvNickname = view.findViewById(R.id.tvNickname)
        tvSkyId = view.findViewById(R.id.tvSkyId)
        tvAvatarLetter = view.findViewById(R.id.tvAvatarLetter)
        ivAvatar = view.findViewById(R.id.ivAvatar)
        // 点「我」页面头像就走动态权限 → 选图 → 上传，不再只是进资料页
        ivAvatar.setOnClickListener { pickAvatarWithPermission() }
        tvAvatarLetter.setOnClickListener { pickAvatarWithPermission() }
        tvGuestHint = view.findViewById(R.id.tvGuestHint)
        boxAdmin = view.findViewById(R.id.boxAdmin)
        btnProfileAuth = view.findViewById(R.id.btnProfileAuth)
        groupAccount = view.findViewById(R.id.groupAccount)
        ivQrEntry = view.findViewById(R.id.ivQrEntry)

        view.findViewById<View>(R.id.cardHeader).setOnClickListener { openProfileDetail() }
        ivQrEntry.setOnClickListener { openQr() }
        view.findViewById<View>(R.id.rowProfile).setOnClickListener { openProfileDetail() }
        view.findViewById<View>(R.id.rowQr).setOnClickListener { openQr() }

        view.findViewById<View>(R.id.rowSettings).setOnClickListener {
            startActivity(Intent(ctx, SettingsActivity::class.java))
        }

        view.findViewById<View>(R.id.rowAbout).setOnClickListener {
            AlertDialog.Builder(ctx)
                .setTitle(R.string.profile_about)
                .setMessage(R.string.about_disclaimer)
                .setPositiveButton(R.string.action_got_it, null)
                .show()
        }

        // 管理员入口：邮箱来自本地会话，缺失时回退到 token 里的 email。
        // 普通用户必须彻底 GONE（用 GONE 而不是 INVISIBLE，避免占位泄漏入口）。
        val isAdmin = SupabaseSocialApi.isAdminAccount(ctx)
        boxAdmin.visibility = if (isAdmin) View.VISIBLE else View.GONE
        view.findViewById<View>(R.id.rowAdmin).setOnClickListener {
            if (!SupabaseSocialApi.isAdminAccount(ctx)) {
                // 会话期间掉登录/换账号时兜底，入口立即收起
                boxAdmin.visibility = View.GONE
                Toast.makeText(ctx, R.string.admin_forbidden, Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            startActivity(Intent(ctx, com.ethan72.skyguide.AdminActivity::class.java))
        }

        btnProfileAuth.setOnClickListener {
            if (SessionStore.isLoggedIn(ctx)) confirmLogout() else goLogin()
        }
    }

    /** 退出登录二次确认：清本机会话 + 头像缓存，回登录页。 */
    private fun confirmLogout() {
        val ctx = requireContext()
        AlertDialog.Builder(ctx)
            .setTitle(R.string.settings_logout)
            .setMessage(R.string.settings_logout_confirm)
            .setNegativeButton(R.string.action_back, null)
            .setPositiveButton(R.string.settings_logout_ok) { _, _ ->
                MessageNotifier.stop()
                // 清本地已读水位与未读集合，避免换账号后继承上一个账号的红点
                com.ethan72.skyguide.ReadMarks.clear(ctx)
                com.ethan72.skyguide.UnreadBadgeCenter.reset()
                SessionStore.clear(ctx)
                AvatarLoader.clear()
                goLogin()
            }
            .show()
    }

    override fun onResume() {
        super.onResume()
        loadProfile()
    }

    private fun loadProfile() {
        val ctx = requireContext()
        val loggedIn = SessionStore.isLoggedIn(ctx)
        if (!loggedIn) {
            selfProfile = null
            tvNickname.text = getString(R.string.profile_guest_name)
            tvSkyId.text = getString(R.string.profile_guest_hint)
            tvAvatarLetter.text = "?"
            tvAvatarLetter.visibility = View.VISIBLE
            ivAvatar.visibility = View.GONE
            tvGuestHint.visibility = View.VISIBLE
            // 游客隐藏需登录入口
            groupAccount.visibility = View.GONE
            ivQrEntry.visibility = View.GONE
            boxAdmin.visibility = View.GONE
            btnProfileAuth.setText(R.string.profile_login_now)
            return
        }
        tvGuestHint.visibility = View.GONE
        groupAccount.visibility = View.VISIBLE
        ivQrEntry.visibility = View.VISIBLE
        btnProfileAuth.setText(R.string.settings_logout)

        SupabaseSocialApi.fetchMyProfile(ctx) { result ->
            if (!isAdded) return@fetchMyProfile
            val hit = result.getOrNull()
            if (hit == null && result.isFailure) {
                // 读取失败时保留上一次渲染结果，不能把已保存的 ID 显示成「未设置」
                return@fetchMyProfile
            }
            selfProfile = hit
            renderProfile(hit)

            val sky = hit?.skyId?.takeIf { it.isNotBlank() }
            if (sky == null && !autoPromptedProfile) {
                autoPromptedProfile = true
                Toast.makeText(requireContext(), R.string.profile_complete_forced, Toast.LENGTH_LONG).show()
                startActivity(Intent(requireContext(), ProfileDetailActivity::class.java))
            }
        }
    }

    private fun renderProfile(hit: ProfileHit?) {
        val ctx = requireContext()
        val nickname = hit?.nickname?.takeIf { it.isNotBlank() }
            ?: SupabaseSocialApi.currentEmail(ctx)?.substringBefore('@')
            ?: getString(R.string.profile_guest_name)
        val skyId = hit?.skyId?.takeIf { it.isNotBlank() }

        tvNickname.text = nickname
        tvSkyId.text = if (skyId != null) {
            getString(R.string.friend_sky_id, skyId)
        } else {
            getString(R.string.profile_no_sky_id)
        }
        tvAvatarLetter.text = ChatText.firstGrapheme(nickname)

        val url = hit?.avatarUrl?.takeIf { it.isNotBlank() }
        if (url != null) {
            ivAvatar.visibility = View.VISIBLE
            AvatarLoader.load(ivAvatar, url)
        } else {
            ivAvatar.visibility = View.GONE
            ivAvatar.setImageDrawable(null)
        }
        tvAvatarLetter.visibility = if (url != null) View.GONE else View.VISIBLE
    }

    private fun avatarPermission(): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_IMAGES
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }

    /**
     * 头像点击：一律先动态申请相册权限（13+ READ_MEDIA_IMAGES，低版本 READ_EXTERNAL_STORAGE），
     * 没授权只提示、不打开相册；授权后才进系统图库。
     */
    private fun pickAvatarWithPermission() {
        val ctx = requireContext()
        if (!SessionStore.isLoggedIn(ctx)) {
            goLogin()
            return
        }
        if (hasAvatarPermission(ctx)) {
            openGallery()
            return
        }
        requestAvatarPermission.launch(avatarPermission())
    }

    /** Android 14 用户选「仅允许访问选中的照片」时，系统只授予 VISUAL_USER_SELECTED。 */
    private fun hasAvatarPermission(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_MEDIA_IMAGES) ==
                PackageManager.PERMISSION_GRANTED
            ) return true
            return Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
                ContextCompat.checkSelfPermission(
                    ctx, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
                ) == PackageManager.PERMISSION_GRANTED
        }
        return ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_EXTERNAL_STORAGE) ==
            PackageManager.PERMISSION_GRANTED
    }

    /** 系统图库入口：13+ 用 Photo Picker（原生相册），低版本用 ACTION_PICK。 */
    private fun openGallery() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pickAvatar.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        } else {
            legacyPickAvatar.launch(
                Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
            )
        }
    }

    private fun startCrop(uri: Uri) {
        cropAvatar.launch(
            Intent(requireContext(), AvatarCropActivity::class.java).setData(uri)
        )
    }

    /** 上传裁剪后的 JPEG（512×512），上传成功才刷新头像缓存。 */
    private fun uploadAvatar(file: File) {
        val ctx = requireContext()
        val bytes = runCatching { file.readBytes() }.getOrNull()
        file.delete()
        if (bytes == null || bytes.isEmpty()) {
            Toast.makeText(ctx, R.string.avatar_pick_failed, Toast.LENGTH_LONG).show()
            return
        }
        Toast.makeText(ctx, R.string.avatar_uploading, Toast.LENGTH_SHORT).show()
        SupabaseSocialApi.uploadAvatar(ctx, bytes, "jpg") { result ->
            if (!isAdded) return@uploadAvatar
            val url = result.getOrNull()
            if (url == null) {
                val detail = result.exceptionOrNull()?.message.orEmpty()
                Toast.makeText(
                    ctx, getString(R.string.avatar_upload_failed_detail, detail), Toast.LENGTH_LONG
                ).show()
                return@uploadAvatar
            }
            // 换新 URL 后清掉旧头像缓存，切到消息/好友页会重新拉取，聊天头像同步刷新
            AvatarLoader.clear()
            Toast.makeText(ctx, R.string.avatar_upload_success, Toast.LENGTH_SHORT).show()
            loadProfile()
        }
    }

    private fun openProfileDetail() {
        val ctx = requireContext()
        if (!SessionStore.isLoggedIn(ctx)) {
            goLogin()
            return
        }
        startActivity(Intent(ctx, ProfileDetailActivity::class.java))
    }

    private fun openQr() {
        val ctx = requireContext()
        if (!SessionStore.isLoggedIn(ctx)) {
            goLogin()
            return
        }
        val skyId = selfProfile?.skyId?.takeIf { it.isNotBlank() }
        if (skyId == null) {
            Toast.makeText(ctx, R.string.profile_required_for_friend, Toast.LENGTH_LONG).show()
            startActivity(Intent(ctx, ProfileDetailActivity::class.java))
            return
        }
        startActivity(
            Intent(ctx, QrCodeActivity::class.java)
                .putExtra(QrCodeActivity.EXTRA_SKY_ID, skyId)
                .putExtra(QrCodeActivity.EXTRA_NICKNAME, selfProfile?.nickname.orEmpty())
        )
    }

    private fun goLogin() {
        val ctx = requireContext()
        val intent = Intent(ctx, LoginActivity::class.java)
        intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        startActivity(intent)
        requireActivity().finish()
    }

    companion object {
        /** 管理员邮箱白名单：只有该账号登录后才会渲染「管理员入口」。 */
        const val ADMIN_EMAIL = "root@sky.com"
    }
}
