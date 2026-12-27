package com.knoils.resourcebox

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LogicTest {
    @Test fun counts() = assertEquals(listOf("999", "1.2k", "1.2w"), listOf(999L, 1234L, 12345L).map(::formatCount))

    @Test fun newBadgeLastsSevenDays() {
        val now = java.time.Instant.parse("2026-01-08T00:00:00Z").toEpochMilli()
        assertTrue(isNew("2026-01-01T00:00:00.000Z", now))
        assertFalse(isNew("2025-12-31T23:59:59.000Z", now))
        assertFalse(isNew("", now))
    }

    @Test fun highlightsEveryWordIgnoringCase() =
        assertEquals(listOf(0..4, 6..8), highlightRanges("Adobe CAD+", "cad  adobe"))

    @Test fun highlightTreatsKeywordAsPlainText() = assertEquals(listOf(1..2), highlightRanges("C++", "++"))

    @Test fun tocKeepsH2AndH3AndHandlesDuplicates() {
        val (html, toc) = parseToc("<h1>x</h1><h2 id=\"a\">安装</h2><h3><b>安装</b> &amp; 用</h3><h2>安装</h2>")
        assertEquals(listOf(TocItem(2, "安装", "toc-0"), TocItem(3, "安装 & 用", "toc-1"), TocItem(2, "安装", "toc-2")), toc)
        assertEquals("<h1>x</h1><h2 id=\"toc-0\">安装</h2><h3 id=\"toc-1\"><b>安装</b> &amp; 用</h3><h2 id=\"toc-2\">安装</h2>", html)
    }

    @Test fun 液体盖住的图标才变色() = kotlinx.coroutines.runBlocking {
        val blob = Blob()
        blob.flowTo(100f, 236f, 28f)
        assertEquals(1f, blob.cover(168f, 28f, 8f))
        assertEquals(0.5f, blob.cover(100f, 28f, 8f))
        assertEquals(0f, blob.cover(40f, 28f, 8f))
        // 停下后液滴必须完全藏在胶囊里，否则边上会鼓包
        assertTrue(blob.dropRadius(28f) + 16f < 28f)
    }

    @Test fun 页面按导航顺序和前进后退决定方向() {
        assertEquals(1, heading("home", "mine", false))
        assertEquals(-1, heading("mine", "search", false))
        assertEquals(-1, heading("search", "home", true))
        assertEquals(1, heading("home", "category", false))
        assertEquals(-1, heading("category", "home", true))
    }

    @Test fun 头像拉够了才停在展开() {
        assertFalse(staysOpen(false, 0.2f, 0f))
        assertTrue(staysOpen(false, 0.3f, 0f))
        assertTrue(staysOpen(false, 0.1f, 3000f))   // 拉得不多但甩得快
        assertTrue(staysOpen(true, 0.9f, 0f))
        assertFalse(staysOpen(true, 0.7f, 0f))
        assertFalse(staysOpen(true, 0.95f, -1000f))
    }

    @Test fun 头像收到一半松手() {
        assertTrue(foldsAway(0.6f, 0f))
        assertFalse(foldsAway(0.4f, 0f))
        assertTrue(foldsAway(0.1f, -900f))   // 往上甩就收
        assertFalse(foldsAway(0.9f, 900f))
    }

    @Test fun 验证码输错后重输() {
        assertEquals("7", freshCode("1111117", "111111", true))
        assertEquals("71", freshCode("11111171", "111111", false))   // 旧数字还没清掉
        assertEquals("71", freshCode("71", "111111", false))
        assertEquals("111111", freshCode("111111", "111111", false))   // 又输了一遍同样的
        assertEquals("", freshCode("11111", "111111", true))
        assertEquals("123456", freshCode("12 34 56", "", false))
    }

    @Test fun 邮箱格式和倒计时() {
        listOf("name@qq.com", "a.b+c@mail.example.co").forEach { assertTrue(it, isEmail(it)) }
        listOf("", "name", "name@qq", "na me@qq.com", "@qq.com", "name@.com", "name@qq.com\n").forEach { assertFalse(it, isEmail(it)) }
        assertEquals("00:09", countdown(9))
        assertEquals("01:00", countdown(60))
    }

    @Test fun 上下滑时才收起导航条() = kotlinx.coroutines.runBlocking {
        val s = Sliding(this)
        fun move(x: Float, y: Float) = s.link.onPostScroll(androidx.compose.ui.geometry.Offset(x, y), androidx.compose.ui.geometry.Offset.Zero, androidx.compose.ui.input.nestedscroll.NestedScrollSource.UserInput)
        move(-9f, 0f)
        assertFalse(s.on)
        s.touching = true
        move(0f, -9f)
        assertTrue(s.on)
        kotlinx.coroutines.delay(250)
        assertTrue(s.on)   // 手指按着稍作停顿
        s.touching = false
        kotlinx.coroutines.delay(100)
        assertFalse(s.on)
    }

    @Test fun 比较版本号和取更新内容() {
        listOf("v1.0.1" to "1.0.0", "v1.0.10" to "1.0.9", "v2" to "1.9.9").forEach { (a, b) -> assertTrue(a, isNewer(a, b)); assertFalse(b, isNewer(b, a)) }
        assertFalse(isNewer("v1.0", "1.0.0"))
        assertEquals("• 甲\n• 乙", releaseNotes("开头\r\n\r\n## 更新内容\r\n\r\n- 甲\r\n- 乙\r\n\r\n## 安装\r\n不要"))
        assertEquals("", releaseNotes("没有小标题"))
    }

    @Test fun 评论时间按远近写() {
        val zone = java.time.ZoneId.systemDefault()
        fun at(y: Int, m: Int, d: Int, h: Int) = java.time.ZonedDateTime.of(y, m, d, h, 5, 0, 0, zone).toInstant()
        val now = at(2027, 1, 2, 12).toEpochMilli()
        assertEquals(listOf("09:05", "昨天 23:05", "2026-12-31 08:05"), listOf(at(2027, 1, 2, 9), at(2027, 1, 1, 23), at(2026, 12, 31, 8)).map { clock(it.toString(), now) })
        assertEquals("1月2日 09:05", clock(at(2027, 1, 2, 9).toString(), at(2027, 3, 1, 9).toEpochMilli()))
        assertEquals("", clock("null", now))
    }

    @Test fun 换排序时留着旧列表且不翻页() {
        val calls = mutableListOf<Pair<Int, kotlinx.coroutines.CompletableDeferred<PageData<String>>>>()
        val paged = Paged(kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)) { page ->
            kotlinx.coroutines.CompletableDeferred<PageData<String>>().also { calls += page to it }.await()
        }
        paged.reset()
        assertTrue(paged.loading)
        calls[0].second.complete(PageData(listOf("a", "b"), true, 4))
        paged.reset(keep = true)
        assertFalse(paged.loading)
        assertTrue(paged.waiting)
        assertEquals(listOf("a", "b"), paged.items)
        // 新顺序还没到就翻页，会把两种顺序的内容拼在一起
        paged.next()
        assertEquals(listOf(1, 1), calls.map { it.first })
        calls[1].second.complete(PageData(listOf("b", "a"), true, 4))
        assertEquals(listOf("b", "a"), paged.items)
        paged.next()
        assertEquals(listOf(1, 1, 2), calls.map { it.first })
        // 失败后留下的是别的条件的内容，再换条件时不能露出来
        paged.reset(keep = true)
        calls[3].second.completeExceptionally(NetError())
        assertTrue(paged.error)
        assertFalse(paged.waiting)
        paged.reset(keep = true)
        assertTrue(paged.loading)
    }
}
