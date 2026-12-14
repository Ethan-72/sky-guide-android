package com.ethan72.skyguide

import java.text.BreakIterator
import java.util.Locale

/**
 * 聊天文本工具：只用于「摘要/预览」展示，不改动消息正文。
 *
 * 正文必须原样保留：组合 Emoji、零宽字符、换行、各种特殊符号都直接入库和显示。
 * 摘要则按 Unicode 字素簇边界截断，避免 String.take(n) 把代理对或 ZWJ 组合
 * Emoji 截成半个字符，进而在引用框/会话列表里显示成乱码。
 */
object ChatText {

    /**
     * 把一段消息文本压成单行摘要；换行换成空格，超过 [limit] 个字素簇时安全截断。
     * 返回 null 表示这段内容没有可展示的摘要（空串或纯空白）。
     */
    fun preview(raw: String?, limit: Int = 60): String? {
        if (raw.isNullOrBlank()) return null
        val flat = raw.replace('\r', ' ').replace('\n', ' ').trim()
        if (flat.isEmpty()) return null
        if (limit <= 0) return ""

        if (flat.codePointCount(0, flat.length) <= limit) return flat

        val boundary = BreakIterator.getCharacterInstance(Locale.getDefault())
        boundary.setText(flat)
        var last = 0
        var consumed = 0
        while (true) {
            val next = boundary.next()
            if (next == BreakIterator.DONE) break
            val clusters = flat.codePointCount(last, next)
            if (consumed + clusters > limit) break
            consumed += clusters
            last = next
        }
        val cut = flat.substring(0, last).trimEnd()
        return cut + "…"
    }
}
