package com.ethan72.skyguide

import android.os.Handler
import android.os.Looper
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** A3：Supabase Auth 的最小封装。只做注册 / 登录 / 登出，不碰业务表。 */
sealed class AuthResult {
    data class Success(
        val email: String,
        val userId: String,
        val accessToken: String,
        val refreshToken: String,
        val needConfirm: Boolean
    ) : AuthResult()
    data class Failure(val message: String) : AuthResult()
}

object SupabaseAuth {

    private val client = okhttp3.OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private val JSON = "application/json; charset=utf-8".toMediaType()
    private val executor = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    val isConfigured: Boolean
        get() = BuildConfig.SUPABASE_URL.isNotBlank() && BuildConfig.SUPABASE_ANON_KEY.isNotBlank()

    private fun baseUrl(): String = BuildConfig.SUPABASE_URL.trimEnd('/')

    private fun headers(builder: okhttp3.Request.Builder) {
        builder.addHeader("apikey", BuildConfig.SUPABASE_ANON_KEY)
        builder.addHeader("Authorization", "Bearer ${BuildConfig.SUPABASE_ANON_KEY}")
        builder.addHeader("Content-Type", "application/json")
    }

    private fun run(callback: (AuthResult) -> Unit, block: () -> AuthResult) {
        executor.execute {
            val result = try {
                block()
            } catch (e: Exception) {
                AuthResult.Failure("网络异常：" + (e.message ?: e.javaClass.simpleName))
            }
            main.post { callback(result) }
        }
    }

    /** 提取 Supabase 的错误描述，兼容 error_description / msg / error 三种字段。 */
    private fun errorText(code: Int, body: String): String {
        val json = try { JSONObject(body) } catch (e: Exception) { null }
        val desc = json?.optString("error_description").orEmpty()
            .ifBlank { json?.optString("msg").orEmpty() }
            .ifBlank { json?.optString("error").orEmpty() }
        val errorCode = json?.optString("error_code").orEmpty()
        val raw = (errorCode + " " + desc).lowercase()
        return when {
            code == 429 || raw.contains("rate limit") -> "操作太频繁，请过几分钟再试"
            desc.contains("Invalid login credentials", true) -> "邮箱或密码不正确"
            desc.contains("already registered", true) -> "该邮箱已注册，请直接登录"
            desc.contains("Password should be", true) -> "密码强度不够，至少 6 位"
            desc.contains("Unable to validate email", true) -> "邮箱格式不正确"
            desc.contains("Email not confirmed", true) -> "邮箱还未验证，请先到邮箱点确认链接"
            desc.isNotBlank() -> desc
            code == 401 -> "邮箱或密码不正确"
            else -> "请求失败（HTTP $code）"
        }
    }

    fun signIn(email: String, password: String, callback: (AuthResult) -> Unit) = run(callback) {
        val body = JSONObject().put("email", email).put("password", password).toString()
        val req = okhttp3.Request.Builder()
            .url(baseUrl() + "/auth/v1/token?grant_type=password")
            .post(body.toRequestBody(JSON))
            .apply { headers(this) }
            .build()

        client.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) return@run AuthResult.Failure(errorText(resp.code, text))
            val json = JSONObject(text)
            val user = json.optJSONObject("user")
            AuthResult.Success(
                email = user?.optString("email").orEmpty().ifBlank { email },
                userId = user?.optString("id").orEmpty(),
                accessToken = json.optString("access_token"),
                refreshToken = json.optString("refresh_token"),
                needConfirm = false
            )
        }
    }

    fun signUp(
        email: String,
        password: String,
        nickname: String = "",
        skyId: String = "",
        callback: (AuthResult) -> Unit
    ) = run(callback) {
        // 昵称与光遇 ID 同时写入 user_metadata：邮箱确认开启时也能在首次登录后自动落库到 profiles
        val meta = JSONObject()
            .apply {
                if (nickname.isNotBlank()) put("nickname", nickname.trim())
                if (skyId.isNotBlank()) put("sky_id", skyId.trim())
            }
        val body = JSONObject()
            .put("email", email)
            .put("password", password)
            .apply { if (meta.length() > 0) put("data", meta) }
            .toString()
        val req = okhttp3.Request.Builder()
            .url(baseUrl() + "/auth/v1/signup")
            .post(body.toRequestBody(JSON))
            .apply { headers(this) }
            .build()

        client.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) return@run AuthResult.Failure(errorText(resp.code, text))
            val json = JSONObject(text)
            val user = json.optJSONObject("user")
            val userEmail = user?.optString("email").orEmpty().ifBlank { email }
            val userId = user?.optString("id").orEmpty()
            val token = json.optString("access_token")
            if (token.isBlank()) {
                // 项目开启了邮箱确认，注册成功但还没给 session
                AuthResult.Success(
                    email = userEmail,
                    userId = userId,
                    accessToken = "",
                    refreshToken = "",
                    needConfirm = true
                )
            } else {
                AuthResult.Success(
                    email = userEmail,
                    userId = userId,
                    accessToken = token,
                    refreshToken = json.optString("refresh_token"),
                    needConfirm = false
                )
            }
        }
    }

    fun signOut(token: String) {
        executor.execute {
            try {
                val req = okhttp3.Request.Builder()
                    .url(baseUrl() + "/auth/v1/logout")
                    .post("".toRequestBody(JSON))
                    .apply { headers(this) }
                    .addHeader("Authorization", "Bearer $token")
                    .build()
                client.newCall(req).execute().close()
            } catch (_: Exception) {
            }
        }
    }
}
