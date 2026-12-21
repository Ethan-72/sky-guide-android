package com.ethan72.skyguide

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.webkit.WebView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.ethan72.skyguide.fragments.ProfileFragment
import java.io.File
import java.util.Locale

/**
 * 设置页。
 *
 * - 深色模式走弹窗三选一（跟随系统 / 深色 / 浅色），立即生效并同步 WebView/H5；
 * - 清理缓存：真实统计并清理 WebView 缓存 / 图片缓存 / 临时文件，不动登录态与聊天数据；
 * - 语言：当前无真实多语言实现，入口已隐藏，避免点击只弹「开发中」；
 * - 关于/免责声明；版本号取 PackageManager；
 * - 管理员入口只在登录邮箱为 root@sky.com 时出现，进入管理员中心（后端 RLS 二次校验）；
 * - 底部红色按钮：已登录为「退出登录」，游客为「去登录」。
 */
class SettingsActivity : AppCompatActivity() {

    private lateinit var tvDarkModeValue: TextView
    private lateinit var tvCacheValue: TextView
    private lateinit var btnAuthAction: android.widget.Button
    private lateinit var btnDeleteAccount: android.widget.Button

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
        tvCacheValue = findViewById(R.id.tvCacheValue)
        btnAuthAction = findViewById(R.id.btnAuthAction)
        btnDeleteAccount = findViewById(R.id.btnDeleteAccount)

        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }
        findViewById<View>(R.id.rowDarkMode).setOnClickListener { showDarkModeSheet() }
        findViewById<View>(R.id.rowCache).setOnClickListener { confirmClearCache() }
        findViewById<View>(R.id.rowAbout).setOnClickListener { showAbout() }

        val rowAdmin = findViewById<View>(R.id.rowAdmin)
        val boxAdmin = findViewById<View>(R.id.boxAdmin)
        val email = SessionStore.email(this).orEmpty()
        val isAdmin = email.isNotBlank() && email.equals(ProfileFragment.ADMIN_EMAIL, ignoreCase = true)
        boxAdmin.visibility = if (isAdmin) View.VISIBLE else View.GONE
        rowAdmin.setOnClickListener {
            startActivity(Intent(this, AdminActivity::class.java))
        }

        findViewById<TextView>(R.id.tvVersion).text = runCatching {
            packageManager.getPackageInfo(packageName, 0).versionName
        }.getOrNull() ?: "--"

        btnAuthAction.setOnClickListener { onAuthAction() }
        btnDeleteAccount.setOnClickListener { confirmDeleteAccount() }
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
        btnDeleteAccount.visibility = if (loggedIn) View.VISIBLE else View.GONE
        refreshCacheSize()
    }

    /** 参与清理的所有缓存目录：应用 cache / code_cache / 外部 cache。 */
    private fun cacheDirs(): List<File> {
        val dirs = ArrayList<File>(3)
        cacheDir?.let { dirs.add(it) }
        codeCacheDir?.let { dirs.add(it) }
        externalCacheDir?.let { dirs.add(it) }
        return dirs
    }

    private fun dirSize(dir: File?): Long {
        if (dir == null || !dir.exists()) return 0L
        val children = dir.listFiles() ?: return 0L
        var total = 0L
        for (child in children) {
            total += if (child.isDirectory) dirSize(child) else child.length()
        }
        return total
    }

    private fun formatSize(bytes: Long): String = when {
        bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
        bytes >= 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        else -> "$bytes B"
    }

    /** 后台统计缓存占用，只读不写，用于入口右侧展示。 */
    private fun refreshCacheSize() {
        tvCacheValue.setText(R.string.settings_cache_calculating)
        Thread {
            val total = cacheDirs().sumOf { dirSize(it) }
            runOnUiThread {
                if (!isFinishing && !isDestroyed) tvCacheValue.text = formatSize(total)
            }
        }.start()
    }

    private fun confirmClearCache() {
        AlertDialog.Builder(this)
            .setTitle(R.string.settings_cache)
            .setMessage(R.string.settings_cache_confirm)
            .setNegativeButton(R.string.action_back, null)
            .setPositiveButton(R.string.settings_cache) { _, _ -> clearCacheFiles() }
            .show()
    }

    /**
     * 真实清理：删除 cache/code_cache/external cache 下的文件 + WebView HTTP 缓存 + 头像内存缓存。
     * 不动 SharedPreferences（登录态 SessionStore 在里面）、不动 WebView 的 Cookies/localStorage，
     * 也不动聊天数据库，所以清理后仍然是登录状态、会话列表照常。
     */
    private fun clearCacheFiles() {
        val ctx = applicationContext
        Thread {
            val before = cacheDirs().sumOf { dirSize(it) }
            var error: String? = null
            try {
                for (dir in cacheDirs()) {
                    dir.listFiles()?.forEach { child -> runCatching { child.deleteRecursively() } }
                }
            } catch (e: Exception) {
                error = e.message
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                runCatching { WebView(ctx).clearCache(true) }
                AvatarLoader.clear()
                if (error != null) {
                    Toast.makeText(
                        this,
                        getString(R.string.settings_cache_failed, error.orEmpty()),
                        Toast.LENGTH_SHORT
                    ).show()
                } else {
                    val freed = (before - cacheDirs().sumOf { dirSize(it) }).coerceAtLeast(0L)
                    val msg = if (freed <= 0L) {
                        getString(R.string.settings_cache_none)
                    } else {
                        getString(R.string.settings_cache_cleared, formatSize(freed))
                    }
                    Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                }
                refreshCacheSize()
            }
        }.start()
    }

    /** 注销账号：二次确认不可恢复，成功后清云端数据 + 本地会话并回登录页。 */
    private fun confirmDeleteAccount() {
        AlertDialog.Builder(this)
            .setTitle(R.string.settings_delete_account_title)
            .setMessage(R.string.settings_delete_account_confirm)
            .setNegativeButton(R.string.action_back, null)
            .setPositiveButton(R.string.settings_delete_account_ok) { _, _ ->
                btnDeleteAccount.isEnabled = false
                btnDeleteAccount.setText(R.string.settings_deleting)
                SupabaseSocialApi.deleteMyAccount(this) { result ->
                    if (isFinishing) return@deleteMyAccount
                    val error = result.exceptionOrNull()
                    if (error != null) {
                        btnDeleteAccount.isEnabled = true
                        btnDeleteAccount.setText(R.string.settings_delete_account)
                        Toast.makeText(
                            this,
                            getString(R.string.settings_delete_account_failed, error.message.orEmpty()),
                            Toast.LENGTH_LONG
                        ).show()
                        return@deleteMyAccount
                    }
                    MessageNotifier.stop()
                    AvatarLoader.clear()
                    SessionStore.clear(this)
                    Toast.makeText(this, R.string.settings_delete_account_ok_toast, Toast.LENGTH_SHORT).show()
                    val intent = Intent(this, LoginActivity::class.java)
                    intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                    startActivity(intent)
                    finish()
                }
            }
            .show()
    }

    /** 退出登录/注销：清本地已读水位与全局未读集合，避免下个账号继承上一个账号的红点。 */
    private fun clearLocalReadState() {
        ReadMarks.clear(this)
        UnreadBadgeCenter.reset()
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
                clearLocalReadState()
                SessionStore.clear(this)
                val intent = Intent(this, LoginActivity::class.java)
                intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                startActivity(intent)
                finish()
            }
            .show()
    }
}
