package com.ethan72.skyguide.fragments

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import com.ethan72.skyguide.LoginActivity
import com.ethan72.skyguide.ProfileHit
import com.ethan72.skyguide.R
import com.ethan72.skyguide.SessionStore
import com.ethan72.skyguide.SupabaseAuth
import com.ethan72.skyguide.SupabaseSocialApi
import com.ethan72.skyguide.ThemePrefs

/**
 * 「我」Tab：账号信息 / 完善资料 / 深色模式 / 关于 / 退出登录。
 *
 * - 完善资料：昵称 + 光遇 ID，缺失光遇 ID 的老账号进入本页会被强制补填一次；
 * - 深色模式：跟随系统 / 深色 / 浅色，AppCompatDelegate 切换后立即生效；
 * - 语言入口暂未实现，布局里已隐藏；
 * - 管理员入口仅对写死的管理员邮箱渲染，其他账号不显示。
 */
class ProfileFragment : Fragment(R.layout.fragment_profile) {

    private lateinit var tvEmail: TextView
    private lateinit var tvProfileInfo: TextView
    private var selfProfile: ProfileHit? = null
    private var forcedDialogShown = false

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val ctx = requireContext()
        tvEmail = view.findViewById(R.id.tvEmail)
        tvProfileInfo = view.findViewById(R.id.tvProfileInfo)

        view.findViewById<View>(R.id.btnCompleteProfile).setOnClickListener {
            showProfileDialog(forced = false, current = selfProfile)
        }

        view.findViewById<View>(R.id.btnDarkMode).setOnClickListener {
            showDarkModeDialog()
        }

        // 语言暂未实现：布局里已设为 gone，这里再兜一层，避免任何情况下露出空壳
        view.findViewById<View>(R.id.btnLanguage).visibility = View.GONE

        // 管理员入口：只有写死的管理员邮箱才渲染
        val adminEntry = view.findViewById<View>(R.id.btnAdmin)
        val email = SessionStore.email(ctx).orEmpty()
        val isAdmin = email.isNotBlank() && email.equals(ADMIN_EMAIL, ignoreCase = true)
        adminEntry.visibility = if (isAdmin) View.VISIBLE else View.GONE
        adminEntry.setOnClickListener {
            Toast.makeText(ctx, R.string.toast_coming_soon, Toast.LENGTH_SHORT).show()
        }

        view.findViewById<View>(R.id.btnAbout).setOnClickListener {
            AlertDialog.Builder(ctx)
                .setTitle(R.string.profile_about)
                .setMessage(R.string.about_disclaimer)
                .setPositiveButton(R.string.action_got_it, null)
                .show()
        }

        view.findViewById<View>(R.id.btnLogout).setOnClickListener {
            val token = SessionStore.accessToken(ctx)
            if (!token.isNullOrBlank()) SupabaseAuth.signOut(token)
            SessionStore.clear(ctx)
            val intent = Intent(ctx, LoginActivity::class.java)
            intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            startActivity(intent)
            requireActivity().finish()
        }
    }

    override fun onResume() {
        super.onResume()
        loadProfile()
    }

    private fun loadProfile() {
        val ctx = requireContext()
        val email = SessionStore.email(ctx)
        val loggedIn = !email.isNullOrBlank() && SessionStore.isLoggedIn(ctx)
        tvEmail.text = if (loggedIn) {
            getString(R.string.account_current, email)
        } else {
            getString(R.string.account_not_logged_in)
        }
        if (!loggedIn) {
            tvProfileInfo.text = getString(R.string.account_not_logged_in)
            return
        }
        SupabaseSocialApi.fetchMyProfile(ctx) { result ->
            if (!isAdded || view == null) return@fetchMyProfile
            val hit = result.getOrNull()
            selfProfile = hit
            val nick = hit?.nickname?.takeIf { it.isNotBlank() }
            val sky = hit?.skyId?.takeIf { it.isNotBlank() }
            tvProfileInfo.text = when {
                sky != null -> getString(R.string.profile_info, sky, nick.orEmpty())
                else -> getString(R.string.profile_info_missing)
            }
            // 光遇 ID 为空：强制补填一次，否则别人永远搜不到你
            if (sky == null && !forcedDialogShown) {
                forcedDialogShown = true
                showProfileDialog(forced = true, current = hit)
            }
        }
    }

    private fun showProfileDialog(forced: Boolean, current: ProfileHit?) {
        val ctx = requireContext()
        val density = resources.displayMetrics.density
        val pad = (20 * density).toInt()

        val container = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (12 * density).toInt(), pad, 0)
        }
        val etNickname = EditText(ctx).apply {
            hint = getString(R.string.register_hint_nickname)
            setText(current?.nickname.orEmpty())
            setSingleLine(true)
        }
        val etSkyId = EditText(ctx).apply {
            hint = getString(R.string.register_hint_sky_id)
            setText(current?.skyId.orEmpty())
            setSingleLine(true)
        }
        container.addView(etNickname)
        container.addView(etSkyId)

        val builder = AlertDialog.Builder(ctx)
            .setTitle(if (forced) R.string.profile_complete_forced else R.string.profile_edit_title)
            .setView(container)
            .setPositiveButton(R.string.profile_save, null)
        if (!forced) builder.setNegativeButton(android.R.string.cancel, null)
        val dialog = builder.create()
        dialog.setCancelable(!forced)
        dialog.setCanceledOnTouchOutside(!forced)
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val nickname = etNickname.text.toString().trim()
                val skyId = etSkyId.text.toString().trim()
                when {
                    nickname.isEmpty() -> {
                        etNickname.error = getString(R.string.error_nickname_empty)
                    }
                    skyId.isEmpty() -> {
                        etSkyId.error = getString(R.string.error_sky_id_empty)
                    }
                    !SupabaseSocialApi.isValidSkyId(skyId) -> {
                        etSkyId.error = getString(R.string.error_sky_id_invalid)
                    }
                    else -> {
                        SupabaseSocialApi.upsertMyProfile(ctx, nickname, skyId) { saved ->
                            if (!isAdded) return@upsertMyProfile
                            val error = saved.exceptionOrNull()
                            when {
                                error is SupabaseSocialApi.SkyIdTakenException -> {
                                    etSkyId.error = getString(R.string.error_sky_id_taken)
                                }
                                error is SupabaseSocialApi.TablePermissionException -> {
                                    Toast.makeText(ctx, getString(R.string.profile_save_no_permission), Toast.LENGTH_LONG).show()
                                }
                                error != null -> {
                                    Toast.makeText(
                                        ctx,
                                        getString(R.string.profile_save_failed_detail, error.message.orEmpty()),
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                                else -> {
                                    selfProfile = saved.getOrNull()
                                    tvProfileInfo.text = getString(
                                        R.string.profile_info,
                                        skyId,
                                        nickname
                                    )
                                    Toast.makeText(ctx, R.string.profile_saved, Toast.LENGTH_SHORT).show()
                                    dialog.dismiss()
                                }
                            }
                        }
                    }
                }
            }
        }
        dialog.show()
    }

    private fun showDarkModeDialog() {
        val ctx = requireContext()
        val modes = intArrayOf(
            ThemePrefs.MODE_FOLLOW_SYSTEM,
            ThemePrefs.MODE_DARK,
            ThemePrefs.MODE_LIGHT
        )
        val labels = arrayOf(
            getString(R.string.dark_mode_follow_system),
            getString(R.string.dark_mode_on),
            getString(R.string.dark_mode_off)
        )
        val index = modes.indexOf(ThemePrefs.mode(ctx)).coerceAtLeast(0)
        AlertDialog.Builder(ctx)
            .setTitle(R.string.dark_mode_title)
            .setSingleChoiceItems(labels, index) { dlg, which ->
                ThemePrefs.set(ctx, modes[which])
                dlg.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    companion object {
        /**
         * 管理员邮箱白名单：只有该账号登录后才会渲染「管理员入口」。
         * 仅比对登录成功后的 email，不在端上做任何密码校验（密码一律交给 Supabase Auth）。
         */
        private const val ADMIN_EMAIL = "root@sky.com"
    }
}
