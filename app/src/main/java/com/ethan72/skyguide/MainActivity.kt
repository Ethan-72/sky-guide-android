package com.ethan72.skyguide

import android.os.Bundle
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.ethan72.skyguide.fragments.HomeFragment
import com.ethan72.skyguide.fragments.PlaceholderFragment
import com.ethan72.skyguide.fragments.ProfileFragment
import com.google.android.material.bottomnavigation.BottomNavigationView

/**
 * 主界面：BottomNavigationView + 四个 Fragment。
 * 首页是 WebView，直接加载线上 H5；其余 Tab 为占位。
 */
class MainActivity : AppCompatActivity() {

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
            val messages = PlaceholderFragment.newInstance(R.string.placeholder_chat)
            val friends = PlaceholderFragment.newInstance(R.string.placeholder_contacts)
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
