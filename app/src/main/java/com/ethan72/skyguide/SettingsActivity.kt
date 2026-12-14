package com.ethan72.skyguide

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.ethan72.skyguide.fragments.ProfileFragment

/**
 * 设置页。
 *
 * - 深色模式走底部弹窗三选一（跟随系统 / 深色 / 浅色），立即生效；
 * - 语言暂为占位；关于/免责声明；版本号取 PackageManager；
 * - 管理员入口只在登录邮箱为 root@sky.com 时出现；
 * - 底部红色按钮：已登录为「退出登录」，游客为「去登录」。
 */
class SettingsActivity : AppCompatActivity() {

    private lateinit var tvDarkModeValue: TextView
    private lateinit var btnAuthAction: android.widget.Button

    private val labels: Array<String> by lazy {
        arrayOf(
            getString(R.string.dark_mode_follow_system),
            getString(R.string.dark_mode_on),
            getString(R.string.dark_mode_off)
        )
    }
    private val modes = intArrayOf(
        ThemePrefs.MODE_FOLLOW_SYSTEM,
        ThemePrefs.MODE_DARK,
        ThemePrefs.MODE_LIGHT
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        tvDarkModeValue = findViewById(R.id.tvDarkModeValue)
        btnAuthAction = findViewById(R.id.btnAuthAction)

        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }
        findViewById<View>(R.id.rowDarkMode).setOnClickListener { showDarkModeSheet() }
        findViewById<View>(R.id.rowLanguage).setOnClickListener {
            Toast.makeText(this, R.string.settings_language_wip, Toast.LENGTH_SHORT).show()
        }
        findViewById<View>(R.id.rowAbout).setOnClickListener { showAbout() }

        val rowAdmin = findViewById<View>(R.id.rowAdmin)
        val boxAdmin = findViewById<View>(R.id.boxAdmin)
        val email = SessionStore.email(this).orEmpty()
        val isAdmin = email.isNotBlank() && email.equals(ProfileFragment.ADMIN_EMAIL, ignoreCase = true)
        boxAdmin.visibility = if (isAdmin) View.VISIBLE else View.GONE
        rowAdmin.setOnClickListener {
            Toast.makeText(this, R.string.toast_coming_soon, Toast.LENGTH_SHORT).show()
        }

        findViewById<TextView>(R.id.tvVersion).text = runCatching {
            packageManager.getPackageInfo(packageName, 0).versionName
        }.getOrNull() ?: "--"

        btnAuthAction.setOnClickListener { onAuthAction() }
    }

    override fun onResume() {
        super.onResume()
        refreshUiState()
    }

    private fun refreshUiState() {
        val mode = ThemePrefs.mode(this)
        val index = modes.indexOf(mode).takeIf { it >= 0 } ?: 0
        tvDarkModeValue.text = labels[index]

        val loggedIn = SessionStore.isLoggedIn(this) && !SessionStore.email(this).isNullOrBlank()
        btnAuthAction.setText(if (loggedIn) R.string.settings_logout else R.string.settings_login)
    }

    private fun showDarkModeSheet() {
        val current = ThemePrefs.mode(this)
        val index = modes.indexOf(current).takeIf { it >= 0 } ?: 0
        AlertDialog.Builder(this)
            .setTitle(R.string.dark_mode_title)
            .setSingleChoiceItems(labels, index) { dialog, which ->
                dialog.dismiss()
                ThemePrefs.set(this, modes[which])
                refreshUiState()
            }
            .setNegativeButton(R.string.action_back, null)
            .show()
    }

    private fun showAbout() {
        AlertDialog.Builder(this)
            .setTitle(R.string.settings_about)
            .setMessage(R.string.about_disclaimer)
            .setPositiveButton(R.string.action_got_it, null)
            .show()
    }

    private fun onAuthAction() {
        val loggedIn = SessionStore.isLoggedIn(this) && !SessionStore.email(this).isNullOrBlank()
        if (!loggedIn) {
            val intent = Intent(this, LoginActivity::class.java)
            intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            startActivity(intent)
            finish()
            return
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.settings_logout)
            .setMessage(R.string.settings_logout_confirm)
            .setNegativeButton(R.string.action_back, null)
            .setPositiveButton(R.string.settings_logout_ok) { _, _ ->
                MessageNotifier.stop()
                SessionStore.clear(this)
                val intent = Intent(this, LoginActivity::class.java)
                intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                startActivity(intent)
                finish()
            }
            .show()
    }
}
