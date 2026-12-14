package com.ethan72.skyguide.fragments

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import com.ethan72.skyguide.AvatarLoader
import com.ethan72.skyguide.LoginActivity
import com.ethan72.skyguide.MessageNotifier
import com.ethan72.skyguide.ProfileDetailActivity
import com.ethan72.skyguide.ProfileHit
import com.ethan72.skyguide.QrCodeActivity
import com.ethan72.skyguide.R
import com.ethan72.skyguide.SessionStore
import com.ethan72.skyguide.SettingsActivity
import com.ethan72.skyguide.SupabaseSocialApi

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

    // 点头像换图：先申请相册权限，同意后才打开系统相册
    private val pickAvatar: ActivityResultLauncher<String> =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            if (uri != null) uploadAvatar(uri)
        }

    private val requestAvatarPermission: ActivityResultLauncher<String> =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                pickAvatar.launch("image/*")
            } else {
                Toast.makeText(
                    requireContext(), R.string.avatar_permission_denied, Toast.LENGTH_LONG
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

        // 管理员入口：只认登录邮箱，端上不做任何密码校验
        val email = SessionStore.email(ctx).orEmpty()
        val isAdmin = email.isNotBlank() && email.equals(ADMIN_EMAIL, ignoreCase = true)
        boxAdmin.visibility = if (isAdmin) View.VISIBLE else View.GONE
        view.findViewById<View>(R.id.rowAdmin).setOnClickListener {
            Toast.makeText(ctx, R.string.toast_coming_soon, Toast.LENGTH_SHORT).show()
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
        val loggedIn = SessionStore.isLoggedIn(ctx) && !SessionStore.email(ctx).isNullOrBlank()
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
            ?: SessionStore.email(ctx)?.substringBefore('@')
            ?: getString(R.string.profile_guest_name)
        val skyId = hit?.skyId?.takeIf { it.isNotBlank() }

        tvNickname.text = nickname
        tvSkyId.text = if (skyId != null) {
            getString(R.string.friend_sky_id, skyId)
        } else {
            getString(R.string.profile_no_sky_id)
        }
        tvAvatarLetter.text = nickname.take(1).uppercase()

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

    /** 头像点击：游客引导登录；登录态每次都主动检查权限，拒绝时不打开相册。 */
    private fun pickAvatarWithPermission() {
        val ctx = requireContext()
        if (!SessionStore.isLoggedIn(ctx)) {
            goLogin()
            return
        }
        val perm = avatarPermission()
        if (ContextCompat.checkSelfPermission(ctx, perm) == PackageManager.PERMISSION_GRANTED) {
            pickAvatar.launch("image/*")
        } else {
            requestAvatarPermission.launch(perm)
        }
    }

    /** 上传选中图片到 avatars 桶并回写 profiles.avatar_url。 */
    private fun uploadAvatar(uri: Uri) {
        val ctx = requireContext()
        val bytes = runCatching {
            ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        }.getOrNull()
        if (bytes == null || bytes.isEmpty()) {
            Toast.makeText(ctx, R.string.avatar_pick_failed, Toast.LENGTH_LONG).show()
            return
        }
        val ext = ctx.contentResolver.getType(uri)?.substringAfter('/', "jpg") ?: "jpg"
        Toast.makeText(ctx, R.string.avatar_uploading, Toast.LENGTH_SHORT).show()
        SupabaseSocialApi.uploadAvatar(ctx, bytes, ext) { result ->
            if (!isAdded) return@uploadAvatar
            val url = result.getOrNull()
            if (url == null) {
                val detail = result.exceptionOrNull()?.message.orEmpty()
                Toast.makeText(
                    ctx, getString(R.string.profile_save_failed_detail, detail), Toast.LENGTH_LONG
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
