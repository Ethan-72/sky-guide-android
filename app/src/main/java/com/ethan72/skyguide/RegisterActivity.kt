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
 * 注册页：邮箱 / 密码 / 确认密码 / 昵称 / 光遇 ID。
 *
 * 流程：
 * 1. 本地校验（邮箱格式、密码 >= 6、两次密码一致、昵称非空、光遇 ID 非空且格式合法）；
 * 2. 预检查光遇 ID 是否被占用（未登录态用 anon key 查询，RLS 拦截时交由数据库唯一约束兜底）；
 * 3. 调 Supabase signUp，昵称与光遇 ID 同时写入 user_metadata（邮箱确认开启时也能在登录后自动落库）；
 * 4. 注册成功且已拿到 session 时立即写入 profiles，冲突则提示「该光遇ID已被使用」。
 */
class RegisterActivity : AppCompatActivity() {

    private lateinit var tilEmail: TextInputLayout
    private lateinit var tilPassword: TextInputLayout
    private lateinit var tilConfirm: TextInputLayout
    private lateinit var tilNickname: TextInputLayout
    private lateinit var tilSkyId: TextInputLayout
    private lateinit var etEmail: TextInputEditText
    private lateinit var etPassword: TextInputEditText
    private lateinit var etConfirm: TextInputEditText
    private lateinit var etNickname: TextInputEditText
    private lateinit var etSkyId: TextInputEditText
    private lateinit var btnRegister: MaterialButton

    private val emailRegex =
        Regex("^[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+\\.[A-Za-z]{2,}$")
    private val skyIdRegex = Regex("^[A-Za-z0-9_]{2,20}$")

    private var busy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_register)

        tilEmail = findViewById(R.id.tilRegEmail)
        tilPassword = findViewById(R.id.tilRegPassword)
        tilConfirm = findViewById(R.id.tilRegConfirm)
        tilNickname = findViewById(R.id.tilRegNickname)
        tilSkyId = findViewById(R.id.tilRegSkyId)
        etEmail = findViewById(R.id.etRegEmail)
        etPassword = findViewById(R.id.etRegPassword)
        etConfirm = findViewById(R.id.etRegConfirm)
        etNickname = findViewById(R.id.etRegNickname)
        etSkyId = findViewById(R.id.etRegSkyId)
        btnRegister = findViewById(R.id.btnDoRegister)

        etEmail.doAfterTextChanged { tilEmail.error = null }
        etPassword.doAfterTextChanged { tilPassword.error = null }
        etConfirm.doAfterTextChanged { tilConfirm.error = null }
        etNickname.doAfterTextChanged { tilNickname.error = null }
        etSkyId.doAfterTextChanged { tilSkyId.error = null }

        btnRegister.setOnClickListener { submit() }

        findViewById<android.view.View>(R.id.tvBackLogin).setOnClickListener { finish() }
    }

    private fun text(et: TextInputEditText): String = et.text?.toString()?.trim().orEmpty()

    private fun submit() {
        if (busy) return
        if (!SupabaseAuth.isConfigured) {
            toast(getString(R.string.toast_not_configured))
            return
        }
        if (!validate()) return

        val email = text(etEmail)
        val password = etPassword.text?.toString().orEmpty()
        val nickname = text(etNickname)
        val skyId = text(etSkyId)

        setBusy(true)
        // 1. 先查光遇 ID 是否已被占用
        SupabaseSocialApi.isSkyIdTaken(skyId) { taken ->
            if (taken) {
                setBusy(false)
                tilSkyId.error = getString(R.string.error_sky_id_taken)
                etSkyId.requestFocus()
                return@isSkyIdTaken
            }
            // 2. 再注册
            SupabaseAuth.signUp(email, password, nickname, skyId) { result ->
                when (result) {
                    is AuthResult.Failure -> {
                        setBusy(false)
                        tilEmail.error = result.message
                    }
                    is AuthResult.Success -> {
                        if (result.needConfirm) {
                            setBusy(false)
                            toast(getString(R.string.toast_signup_confirm))
                            finish()
                            return@signUp
                        }
                        SessionStore.save(
                            this,
                            result.email,
                            result.accessToken,
                            result.refreshToken,
                            result.userId
                        )
                        // 3. 立刻把昵称与光遇 ID 写入 profiles
                        SupabaseSocialApi.upsertMyProfile(this, nickname, skyId) { saveResult ->
                            setBusy(false)
                            val error = saveResult.exceptionOrNull()
                            when {
                                error is SupabaseSocialApi.SkyIdTakenException -> {
                                    tilSkyId.error = getString(R.string.error_sky_id_taken)
                                    etSkyId.requestFocus()
                                    toast(getString(R.string.error_sky_id_taken))
                                }
                                error != null -> {
                                    // 资料写入失败不阻断登录，进入 App 后由「完善资料」补
                                    toast(getString(R.string.toast_register_ok))
                                    goMain()
                                }
                                else -> {
                                    toast(getString(R.string.toast_register_ok))
                                    goMain()
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun validate(): Boolean {
        val email = text(etEmail)
        val password = etPassword.text?.toString().orEmpty()
        val confirm = etConfirm.text?.toString().orEmpty()
        val nickname = text(etNickname)
        val skyId = text(etSkyId)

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
        val confirmError = when {
            confirm.isEmpty() -> getString(R.string.error_confirm_empty)
            confirm != password -> getString(R.string.error_password_mismatch)
            else -> null
        }
        val nicknameError = if (nickname.isEmpty()) getString(R.string.error_nickname_empty) else null
        val skyIdError = when {
            skyId.isEmpty() -> getString(R.string.error_sky_id_empty)
            !skyIdRegex.matches(skyId) -> getString(R.string.error_sky_id_invalid)
            else -> null
        }

        tilEmail.error = emailError
        tilPassword.error = passwordError
        tilConfirm.error = confirmError
        tilNickname.error = nicknameError
        tilSkyId.error = skyIdError

        return when {
            emailError != null -> { etEmail.requestFocus(); false }
            passwordError != null -> { etPassword.requestFocus(); false }
            confirmError != null -> { etConfirm.requestFocus(); false }
            nicknameError != null -> { etNickname.requestFocus(); false }
            skyIdError != null -> { etSkyId.requestFocus(); false }
            else -> true
        }
    }

    private fun setBusy(value: Boolean) {
        busy = value
        btnRegister.isEnabled = !value
        btnRegister.text = if (value) getString(R.string.btn_loading) else getString(R.string.register_action)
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
