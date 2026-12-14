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
        // 只有零宽字符/控制符时视作“没有可展示内容”，否则会出现看不见文字的空灰框
        if (!hasVisibleChar(flat)) return null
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

    /**
     * 取首字的「完整字素簇」，用于头像占位字母。
     *
     * `String.take(1)` 会直接切 UTF-16 码元，昵称首字是组合 Emoji（如 👨‍👩‍👧‍👦、🏳️‍🌈）
     * 或代理对字符时只会拿到半个字符，界面上就是乱码方框。这里按字素簇边界取整个首字符，
     * 单码点的拉丁字母仍转大写；多码点（Emoji / 组合符）与中文原样返回。
     *
     * @param fallback 取不到可见字符时返回的占位符。
     */
    fun firstGrapheme(raw: String?, fallback: String = "?"): String {
        if (raw.isNullOrEmpty()) return fallback
        // 跳过前导空白与零宽字符，避免把 U+200B 当成首字
        var start = 0
        while (start < raw.length) {
            val cp = raw.codePointAt(start)
            if (!isInvisible(cp)) break
            start += Character.charCount(cp)
        }
        if (start >= raw.length) return fallback
        val rest = raw.substring(start)

        val boundary = BreakIterator.getCharacterInstance(Locale.getDefault())
        boundary.setText(rest)
        val end = boundary.next()
        if (end <= 0) return fallback
        val head = rest.substring(0, end)
        if (!hasVisibleChar(head)) return fallback
        // 单码点字母才做大写；多码点（Emoji/组合符号）直接原样，避免拆散
        val single = head.codePointCount(0, head.length) == 1
        return if (single && Character.isLetter(head.codePointAt(0))) {
            head.uppercase(Locale.getDefault())
        } else {
            head
        }
    }

    /**
     * 安全截断一段文本用于提示/日志展示：不切断代理对，超出时补省略号。
     * 只用于界面提示与错误摘要，消息正文永远不经过这里。
     */
    fun snippet(raw: String?, limit: Int = 120): String {
        if (raw.isNullOrEmpty()) return ""
        if (limit <= 0) return ""
        if (raw.length <= limit) return raw
        // 用码点边界回退，保证不产生孤立代理字符
        var end = limit
        while (end > 0 && Character.isLowSurrogate(raw[end])) end--
        if (end <= 0) return ""
        return raw.substring(0, end).trimEnd() + "…"
    }

    /** 是否至少有一个“看得见”的字符（排除空白、零宽连接符、控制符等）。 */
    private fun hasVisibleChar(text: String): Boolean {
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            if (!isInvisible(cp)) return true
            i += Character.charCount(cp)
        }
        return false
    }

    private fun isInvisible(codePoint: Int): Boolean {
        if (Character.isWhitespace(codePoint) || Character.isSpaceChar(codePoint)) return true
        return when (Character.getType(codePoint)) {
            Character.CONTROL.toInt(), Character.FORMAT.toInt(), Character.UNASSIGNED.toInt() -> true
            else -> false
        }
    }
}
