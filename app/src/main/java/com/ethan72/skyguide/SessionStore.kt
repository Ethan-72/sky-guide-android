package com.ethan72.skyguide

import android.content.Context

/**
 * 会话落盘：保存 token、邮箱和用户 UUID，绝不保存密码。
 * UUID 来自 Supabase Auth 响应里的 user.id，社交表查询靠它判断"当前用户"。
 * 用 SharedPreferences 已足够当前阶段；后续要做加密可换 EncryptedSharedPreferences。
 */
object SessionStore {

    private const val FILE = "sky_guide_session"
    private const val KEY_EMAIL = "email"
    private const val KEY_USER_ID = "user_id"
    private const val KEY_ACCESS = "access_token"
    private const val KEY_REFRESH = "refresh_token"

    private fun sp(ctx: Context) = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun save(
        ctx: Context,
        email: String,
        accessToken: String,
        refreshToken: String,
        userId: String = ""
    ) {
        sp(ctx).edit()
            .putString(KEY_EMAIL, email)
            .putString(KEY_ACCESS, accessToken)
            .putString(KEY_REFRESH, refreshToken)
            .putString(KEY_USER_ID, userId)
            .apply()
    }

    fun email(ctx: Context): String? = sp(ctx).getString(KEY_EMAIL, null)

    /** Supabase auth.users.id，社交表 RLS 查询的当前用户标识。 */
    fun userId(ctx: Context): String? = sp(ctx).getString(KEY_USER_ID, null)

    /** 兼容旧登录会话：从 /auth/v1/user 补回 UUID 时只更新这一个字段。 */
    fun saveUserId(ctx: Context, userId: String) {
        sp(ctx).edit().putString(KEY_USER_ID, userId).apply()
    }

    fun accessToken(ctx: Context): String? = sp(ctx).getString(KEY_ACCESS, null)

    fun refreshToken(ctx: Context): String? = sp(ctx).getString(KEY_REFRESH, null)

    fun isLoggedIn(ctx: Context): Boolean = !accessToken(ctx).isNullOrBlank()

    /** 社交功能需要同时有 token 和 UUID；游客态两者都没有。 */
    fun hasSocialIdentity(ctx: Context): Boolean =
        isLoggedIn(ctx) && !userId(ctx).isNullOrBlank()

    fun clear(ctx: Context) {
        sp(ctx).edit().clear().apply()
    }
}
