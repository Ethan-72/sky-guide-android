package com.ethan72.skyguide

import android.content.Intent
import android.os.Bundle
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout

/**
 * 登录页。
 * A2：本地校验（邮箱格式 + 密码 >= 6 位）。
 * A3：接入 Supabase Auth，注册 / 登录走 /auth/v1，成功后只保存 token 与邮箱，不保存密码。
 */
class LoginActivity : AppCompatActivity() {

    private lateinit var tilEmail: TextInputLayout
    private lateinit var tilPassword: TextInputLayout
    private lateinit var etEmail: TextInputEditText
    private lateinit var etPassword: TextInputEditText
    private lateinit var btnLogin: MaterialButton
    private lateinit var btnRegister: MaterialButton
    private lateinit var btnSkipLogin: MaterialButton

    private val emailRegex =
        Regex("^[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+\\.[A-Za-z]{2,}$")

    private var busy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_login)

        tilEmail = findViewById(R.id.tilEmail)
        tilPassword = findViewById(R.id.tilPassword)
        etEmail = findViewById(R.id.etEmail)
        etPassword = findViewById(R.id.etPassword)
        btnLogin = findViewById(R.id.btnLogin)
        btnRegister = findViewById(R.id.btnRegister)
        btnSkipLogin = findViewById(R.id.btnSkipLogin)

        etEmail.doAfterTextChanged { tilEmail.error = null }
        etPassword.doAfterTextChanged { tilPassword.error = null }

        btnLogin.setOnClickListener {
            if (busy) return@setOnClickListener
            if (!validate()) return@setOnClickListener
            if (!SupabaseAuth.isConfigured) {
                toast(getString(R.string.toast_not_configured))
                return@setOnClickListener
            }
            setBusy(true)
            SupabaseAuth.signIn(text(etEmail), text(etPassword)) { result ->
                setBusy(false)
                when (result) {
                    is AuthResult.Success -> {
                        SessionStore.save(
                            this,
                            result.email,
                            result.accessToken,
                            result.refreshToken,
                            result.userId
                        )
                        toast(getString(R.string.toast_login_ok))
                        goMain()
                    }
                    is AuthResult.Failure -> {
                        tilPassword.error = result.message
                    }
                }
            }
        }

        btnRegister.setOnClickListener {
            if (busy) return@setOnClickListener
            if (!validate()) return@setOnClickListener
            if (!SupabaseAuth.isConfigured) {
                toast(getString(R.string.toast_not_configured))
                return@setOnClickListener
            }
            setBusy(true)
            SupabaseAuth.signUp(text(etEmail), text(etPassword)) { result ->
                setBusy(false)
                when (result) {
                    is AuthResult.Success -> {
                        if (result.needConfirm) {
                            toast(getString(R.string.toast_signup_confirm))
                        } else {
                            SessionStore.save(
                                this,
                                result.email,
                                result.accessToken,
                                result.refreshToken,
                                result.userId
                            )
                            toast(getString(R.string.toast_signup_ok))
                            goMain()
                        }
                    }
                    is AuthResult.Failure -> {
                        tilEmail.error = result.message
                    }
                }
            }
        }

        btnSkipLogin.setOnClickListener {
            if (busy) return@setOnClickListener
            goMain()
        }
    }

    private fun text(et: TextInputEditText): String = et.text?.toString()?.trim().orEmpty()

    private fun validate(): Boolean {
        val email = text(etEmail)
        val password = etPassword.text?.toString().orEmpty()

        val emailError = when {
            email.isEmpty() -> getString(R.string.error_email_empty)
            !emailRegex.matches(email) -> getString(R.string.error_email_invalid)
            else -> null
        }
        val passwordError = when {
            password.isEmpty() -> getString(R.string.error_password_empty)
            password.length < 6 -> getString(R.string.error_password_too_short)
            else -> null
        }

        tilEmail.error = emailError
        tilPassword.error = passwordError

        return when {
            emailError != null -> { etEmail.requestFocus(); false }
            passwordError != null -> { etPassword.requestFocus(); false }
            else -> true
        }
    }

    private fun setBusy(value: Boolean) {
        busy = value
        btnLogin.isEnabled = !value
        btnRegister.isEnabled = !value
        btnSkipLogin.isEnabled = !value
        btnLogin.text = if (value) getString(R.string.btn_loading) else getString(R.string.login_action_login)
    }

    private fun goMain() {
        hideKeyboard()
        startActivity(Intent(this, MainActivity::class.java))
        finish()
    }

    private fun hideKeyboard() {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(currentFocus?.windowToken, 0)
        currentFocus?.clearFocus()
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
}
