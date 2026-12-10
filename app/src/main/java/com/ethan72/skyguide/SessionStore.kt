package com.ethan72.skyguide

import android.content.Context

/**
 * 会话落盘：只保存 token 与邮箱，绝不保存密码。
 * 用 SharedPreferences 已足够当前阶段；后续要做加密可换 EncryptedSharedPreferences。
 */
object SessionStore {

    private const val FILE = "sky_guide_session"
    private const val KEY_EMAIL = "email"
    private const val KEY_ACCESS = "access_token"
    private const val KEY_REFRESH = "refresh_token"

    private fun sp(ctx: Context) = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun save(ctx: Context, email: String, accessToken: String, refreshToken: String) {
        sp(ctx).edit()
            .putString(KEY_EMAIL, email)
            .putString(KEY_ACCESS, accessToken)
            .putString(KEY_REFRESH, refreshToken)
            .apply()
    }

    fun email(ctx: Context): String? = sp(ctx).getString(KEY_EMAIL, null)

    fun accessToken(ctx: Context): String? = sp(ctx).getString(KEY_ACCESS, null)

    fun isLoggedIn(ctx: Context): Boolean = !accessToken(ctx).isNullOrBlank()

    fun clear(ctx: Context) {
        sp(ctx).edit().clear().apply()
    }
}
