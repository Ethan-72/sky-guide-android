package com.ethan72.skyguide

import android.content.Context

/**
 * 会话已读水位：只记本地，键为对端 UUID，值为最后一次已读消息时间（秒级前缀）。
 * 不新增服务端表，避免改库；换设备不回填，但不会误报未读。
 */
object ReadMarks {
    private const val PREFS = "read_marks"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** 统一裁成 "2026-12-15T01:02:03"，规避毫秒位与时区后缀导致的字符串比较错乱。 */
    private fun key(raw: String?): String {
        val s = raw?.trim().orEmpty()
        return if (s.length >= 19) s.substring(0, 19) else s
    }

    fun mark(ctx: Context, peerId: String, lastAt: String?) {
        val k = key(lastAt)
        if (peerId.isBlank() || k.isEmpty()) return
        prefs(ctx).edit().putString(peerId, k).apply()
    }

    fun isUnread(ctx: Context, peerId: String, lastAt: String?): Boolean {
        val k = key(lastAt)
        if (peerId.isBlank() || k.isEmpty()) return false
        val read = prefs(ctx).getString(peerId, null) ?: return true
        return k > read
    }

    fun clear(ctx: Context) {
        prefs(ctx).edit().clear().apply()
    }
}
