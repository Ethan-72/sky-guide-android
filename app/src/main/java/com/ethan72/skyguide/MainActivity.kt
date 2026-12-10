package com.ethan72.skyguide

import android.content.Intent
import android.os.Bundle
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.button.MaterialButton

/**
 * 主界面。
 * A4：显示当前登录邮箱、退出登录（清本地 session + 回登录页并清空返回栈）、设置入口占位。
 * 目前为游客/未登录时也能进入，账号区显示「未登录（游客模式）」。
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

        val tvEmail = findViewById<TextView>(R.id.tvEmail)
        val btnSettings = findViewById<MaterialButton>(R.id.btnSettings)
        val btnLogout = findViewById<MaterialButton>(R.id.btnLogout)

        val email = SessionStore.email(this)
        tvEmail.text = if (!email.isNullOrBlank() && SessionStore.isLoggedIn(this)) {
            getString(R.string.account_current, email)
        } else {
            getString(R.string.account_not_logged_in)
        }

        // 设置入口占位：后续在这里做管理员权限区分
        btnSettings.setOnClickListener {
            Toast.makeText(this, R.string.toast_coming_soon, Toast.LENGTH_SHORT).show()
        }

        btnLogout.setOnClickListener {
            val token = SessionStore.accessToken(this)
            if (!token.isNullOrBlank()) {
                SupabaseAuth.signOut(token)
            }
            SessionStore.clear(this)
            val intent = Intent(this, LoginActivity::class.java)
            intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            startActivity(intent)
            finish()
        }
    }
}
