package com.knoils.resourcebox

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

// 纯函数；测试见 LogicTest

fun formatDate(iso: String?): String =
    if (iso.isNullOrEmpty()) "" else runCatching { Instant.parse(iso).atZone(ZoneId.systemDefault()).toLocalDate().toString() }.getOrDefault("")

fun formatDate(millis: Long): String = LocalDate.ofInstant(Instant.ofEpochMilli(millis), ZoneId.systemDefault()).toString()

/** 评论和私信的时间：今天只写几点，今年的不写年份 */
fun clock(iso: String, now: Long = System.currentTimeMillis()): String {
    val zone = ZoneId.systemDefault()
    val t = runCatching { Instant.parse(iso).atZone(zone) }.getOrNull() ?: return ""
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val day = when (t.toLocalDate()) {
        today -> ""
        today.minusDays(1) -> "昨天 "
        else -> if (t.year == today.year) "${t.monthValue}月${t.dayOfMonth}日 " else "${t.toLocalDate()} "
    }
    return day + String.format(Locale.US, "%02d:%02d", t.hour, t.minute)
}

fun formatCount(n: Long): String = when {
    n < 1000 -> "$n"
    n < 10000 -> String.format(Locale.US, "%.1fk", n / 1000.0)
    else -> String.format(Locale.US, "%.1fw", n / 10000.0)
}

/** 和后端的规则一致 */
fun isEmail(text: String) = text.length <= 100 && Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9-]+(\\.[A-Za-z0-9-]+)+").matches(text)

fun countdown(seconds: Long) = String.format(Locale.US, "%02d:%02d", seconds / 60, seconds % 60)

/** 版本号逐段比大小，v1.0.10 比 1.0.9 新 */
fun isNewer(tag: String, now: String): Boolean {
    fun parts(s: String) = Regex("\\d+").findAll(s).map { it.value.toInt() }.toList()
    val a = parts(tag)
    val b = parts(now)
    return (0 until maxOf(a.size, b.size)).map { a.getOrElse(it) { 0 } - b.getOrElse(it) { 0 } }.find { it != 0 }.let { it != null && it > 0 }
}

/** Release 说明里「更新内容」那一节，弹窗里用。没写就是空的 */
fun releaseNotes(body: String): String =
    body.lines().dropWhile { it.trim() != "## 更新内容" }.drop(1).takeWhile { !it.startsWith("## ") }.joinToString("\n") { it.trim().replace(Regex("^[-*] "), "• ") }.trim()

/** 创建时间在 7 天内算新资源 */
fun isNew(iso: String?, now: Long = System.currentTimeMillis()): Boolean {
    if (iso.isNullOrEmpty()) return false
    val t = runCatching { Instant.parse(iso).toEpochMilli() }.getOrNull() ?: return false
    return now - t in 0..7 * 86_400_000L
}

/** 空格分隔的任一关键词命中即高亮，返回命中区间 */
fun highlightRanges(text: String, keyword: String): List<IntRange> {
    val words = keyword.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (words.isEmpty()) return emptyList()
    return Regex(words.joinToString("|") { Regex.escape(it) }, RegexOption.IGNORE_CASE).findAll(text).map { it.range }.toList()
}

private val PLATFORM_COLORS = mapOf(
    "百度网盘" to 0xFF2932E1, "百度云" to 0xFF2932E1, "夸克网盘" to 0xFF3C6BFF, "夸克" to 0xFF3C6BFF,
    "蓝奏云" to 0xFF00A1D6, "蓝奏" to 0xFF00A1D6, "阿里云盘" to 0xFF637DFF, "123云盘" to 0xFFFF6A00, "123盘" to 0xFFFF6A00,
    "天翼云盘" to 0xFFE60012, "迅雷云盘" to 0xFF4D7FFF, "微云" to 0xFF12B7F5, "移动云盘" to 0xFF0086D1, "UC网盘" to 0xFFFF7300
)
private val FALLBACK_COLORS = listOf(0xFF2B4EFF, 0xFF12B76A, 0xFFFF9F1C, 0xFF7C5CFF, 0xFF00A3A3)

fun platformColor(name: String): Long = PLATFORM_COLORS[name] ?: FALLBACK_COLORS[name.sumOf { it.code } % FALLBACK_COLORS.size]

fun isHttpUrl(url: String) = Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(url)

data class TocItem(val level: Int, val text: String, val id: String)

/** 给安装文档的 h2 / h3 加锚点并生成目录 */
fun parseToc(html: String): Pair<String, List<TocItem>> {
    val toc = mutableListOf<TocItem>()
    val out = Regex("<h([23])([^>]*)>([\\s\\S]*?)</h\\1>", RegexOption.IGNORE_CASE).replace(html) { m ->
        val (level, attrs, inner) = m.destructured
        val id = "toc-${toc.size}"
        toc += TocItem(level.toInt(), unescapeHtml(inner.replace(Regex("<[^>]+>"), "").trim()), id)
        "<h$level id=\"$id\"${attrs.replace(Regex("\\sid=\"[^\"]*\""), "")}>$inner</h$level>"
    }
    return out to toc
}

private fun unescapeHtml(s: String) =
    s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").replace("&amp;", "&")

/** 验证码框里新输入的数字。wrong 是上次没对上的，打字快时输入框还来不及清掉它，会连着一起传来 */
fun freshCode(text: String, wrong: String, clearing: Boolean) =
    (if (clearing) text.drop(wrong.length) else if (text.length > DIGITS) text.removePrefix(wrong) else text).filter { it in '0'..'9' }.take(DIGITS)
