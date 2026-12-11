package com.ethan72.skyguide

import android.content.Context
import androidx.appcompat.app.AppCompatDelegate

/** 深色模式偏好的持久化与应用（AppCompatDelegate 方案，切换后立即生效）。 */
object ThemePrefs {

    private const val FILE = "sky_theme"
    private const val KEY_MODE = "night_mode"

    const val MODE_FOLLOW_SYSTEM = AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
    const val MODE_DARK = AppCompatDelegate.MODE_NIGHT_YES
    const val MODE_LIGHT = AppCompatDelegate.MODE_NIGHT_NO

    private fun sp(ctx: Context) = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun mode(ctx: Context): Int = sp(ctx).getInt(KEY_MODE, MODE_FOLLOW_SYSTEM)

    fun save(ctx: Context, mode: Int) {
        sp(ctx).edit().putInt(KEY_MODE, mode).apply()
    }

    /** 应用已保存的模式；跟随系统时显式写入 FOLLOW_SYSTEM，保证从深色切回也能还原。 */
    fun apply(ctx: Context) {
        AppCompatDelegate.setDefaultNightMode(mode(ctx))
    }

    /** 当前实际是否深色：显式模式下看 AppCompatDelegate，跟随系统时读系统配置。 */
    fun isDarkNow(ctx: Context): Boolean {
        return when (AppCompatDelegate.getDefaultNightMode()) {
            AppCompatDelegate.MODE_NIGHT_YES -> true
            AppCompatDelegate.MODE_NIGHT_NO -> false
            else -> {
                val mask = ctx.resources.configuration.uiMode and
                    android.content.res.Configuration.UI_MODE_NIGHT_MASK
                mask == android.content.res.Configuration.UI_MODE_NIGHT_YES
            }
        }
    }

    fun set(ctx: Context, mode: Int) {
        save(ctx, mode)
        AppCompatDelegate.setDefaultNightMode(mode)
    }
}
