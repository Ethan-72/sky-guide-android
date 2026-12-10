package com.ethan72.skyguide

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton

/**
 * 登录页：纯本地交互，不发起任何网络请求，也不保存密码。
 * 密码框的“小眼睛”由 activity_login.xml 中 TextInputLayout 的
 * endIconMode="password_toggle" 提供，Material 自带图标与状态同步。
 */
class LoginActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_login)

        val btnLogin = findViewById<MaterialButton>(R.id.btnLogin)
        val btnRegister = findViewById<MaterialButton>(R.id.btnRegister)
        val btnSkipLogin = findViewById<MaterialButton>(R.id.btnSkipLogin)

        btnLogin.setOnClickListener {
            Toast.makeText(this, R.string.toast_login_wip, Toast.LENGTH_SHORT).show()
        }

        btnRegister.setOnClickListener {
            Toast.makeText(this, R.string.toast_register_wip, Toast.LENGTH_SHORT).show()
        }

        btnSkipLogin.setOnClickListener {
            startActivity(Intent(this, MainActivity::class.java))
            finish()
        }
    }
}
