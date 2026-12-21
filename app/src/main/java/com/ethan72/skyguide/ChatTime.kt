package com.ethan72.skyguide

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * 聊天时间格式化。
 *
 * Supabase 的 timestamptz 返回 UTC 的 ISO8601（形如 2026-12-11T09:20:31.123456+00:00），
 * 这里解析后换算成本地时区，只输出 HH:mm:ss 用于气泡下方的时间戳。
 *
 * 之所以不用 java.time：minSdk 是 24，java.time 需要 API 26 或开启 desugaring，
 * 用 SimpleDateFormat 避免为此额外引入构建配置。
 */
object ChatTime {

    private val iso: SimpleDateFormat =
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
            isLenient = false
        }

    private val hhmmss: SimpleDateFormat =
        SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    /** 解析失败或格式异常时返回空串，由调用方决定是否隐藏时间控件。 */
    @Synchronized
    fun hhmmss(raw: String?): String {
        val s = raw?.trim().orEmpty()
        if (s.length < 19) return ""
        val parsed = runCatching { iso.parse(s.substring(0, 19)) }.getOrNull() ?: return ""
        val offset = offsetMinutes(s)
        return hhmmss.format(Date(parsed.time - offset * 60_000L))
    }

    /**
     * 把 timestamptz 字符串解析成 UTC 毫秒时间戳，用于撤回窗口等时间比较。
     * 解析失败返回 null，调用方按“超时/不可撤回”处理，绝不放行。
     */
    @Synchronized
    fun epochMillis(raw: String?): Long? {
        val s = raw?.trim().orEmpty()
        if (s.length < 19) return null
        val parsed = runCatching { iso.parse(s.substring(0, 19)) }.getOrNull() ?: return null
        return parsed.time - offsetMinutes(s) * 60_000L
    }

    /** 解析尾部时区偏移，返回相对 UTC 的分钟数（东八区为 +480）。 */
    private fun offsetMinutes(s: String): Long {
        if (s.endsWith("Z") || s.endsWith("z")) return 0L
        val idx = s.lastIndexOfAny(charArrayOf('+', '-'))
        // 索引位置靠前说明命中的是日期里的 '-'，代表没有带时区偏移
        if (idx <= 10) return 0L
        val tail = s.substring(idx + 1).replace(":", "")
        if (tail.length < 4 || tail.any { !it.isDigit() }) return 0L
        val sign = if (s[idx] == '-') -1L else 1L
        val hours = tail.substring(0, 2).toLong()
        val minutes = tail.substring(2, 4).toLong()
        return sign * (hours * 60 + minutes)
    }
}
