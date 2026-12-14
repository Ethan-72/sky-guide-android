package com.ethan72.skyguide

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.ethan72.skyguide.fragments.FriendsFragment
import com.ethan72.skyguide.fragments.HomeFragment
import com.ethan72.skyguide.fragments.MessageFragment
import com.ethan72.skyguide.fragments.ProfileFragment
import com.google.android.material.bottomnavigation.BottomNavigationView

/**
 * 主界面：BottomNavigationView + 四个 Fragment。
 * 首页是 WebView；消息、好友为原生 RecyclerView Tab；我 tab 为占位。
 */
class MainActivity : AppCompatActivity() {

    private val requestNotifications: ActivityResultLauncher<String> =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (!granted) {
                Toast.makeText(this, R.string.notification_permission_denied, Toast.LENGTH_LONG).show()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_main)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }

        if (savedInstanceState == null) {
            val home = HomeFragment()
            val messages = MessageFragment()
            val friends = FriendsFragment()
            val profile = ProfileFragment()

            supportFragmentManager.beginTransaction().apply {
                add(R.id.fragment_container, home, TAG_HOME)
                add(R.id.fragment_container, messages, TAG_MESSAGES).hide(messages)
                add(R.id.fragment_container, friends, TAG_FRIENDS).hide(friends)
                add(R.id.fragment_container, profile, TAG_PROFILE).hide(profile)
                commit()
            }
        }

        val nav = findViewById<BottomNavigationView>(R.id.bottomNav)
        nav.setOnItemSelectedListener { item ->
            val tag = when (item.itemId) {
                R.id.tab_home -> TAG_HOME
                R.id.tab_messages -> TAG_MESSAGES
                R.id.tab_friends -> TAG_FRIENDS
                R.id.tab_profile -> TAG_PROFILE
                else -> TAG_HOME
            }
            showTab(tag)
            true
        }
        if (savedInstanceState == null) nav.selectedItemId = R.id.tab_home

        // 首次登录进入首页时补齐 profiles 资料，否则好友搜索找不到自己，别人也搜不到你
        if (SessionStore.isLoggedIn(this)) {
            SupabaseSocialApi.ensureProfile(this)
            MessageNotifier.start()
            requestNotificationPermissionIfNeeded()
        }
    }

    /** Android 13+ 只问一次；拒绝只提示，不影响其他功能。 */
    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val prefs = getSharedPreferences("sky_guide_notifications", MODE_PRIVATE)
        if (prefs.getBoolean("asked", false)) return
        prefs.edit().putBoolean("asked", true).apply()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        ) return
        requestNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    override fun onResume() {
        super.onResume()
        if (SessionStore.isLoggedIn(this)) refreshUnreadBadge()
    }

    /** 底部「消息」Tab 角标：统计本地已读水位之后的会话数，进入会话即清零。 */
    private fun refreshUnreadBadge() {
        SupabaseSocialApi.fetchConversations(this) { result ->
            if (isFinishing || isDestroyed) return@fetchConversations
            val list = result.getOrNull() ?: return@fetchConversations
            val nav = findViewById<BottomNavigationView>(R.id.bottomNav)
            val count = list.count { ReadMarks.isUnread(this, it.peerId, it.lastAt) }
            if (count <= 0) {
                nav.removeBadge(R.id.tab_messages)
                return@fetchConversations
            }
            nav.getOrCreateBadge(R.id.tab_messages).apply {
                maxCharacterCount = 3
                number = count
                isVisible = true
            }
        }
    }

    private fun showTab(tag: String) {
        val target = supportFragmentManager.findFragmentByTag(tag) ?: return
        supportFragmentManager.beginTransaction().apply {
            supportFragmentManager.fragments.forEach { hide(it) }
            show(target)
            commit()
        }
    }

    companion object {
        private const val TAG_HOME = "home"
        private const val TAG_MESSAGES = "messages"
        private const val TAG_FRIENDS = "friends"
        private const val TAG_PROFILE = "profile"
    }
}
