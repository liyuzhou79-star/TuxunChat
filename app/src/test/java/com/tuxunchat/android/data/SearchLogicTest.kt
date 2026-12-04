package com.tuxunchat.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchLogicTest {

    @Test
    fun matches_caseInsensitive() {
        assertTrue(SearchLogic.matches("Hello World", "hello"))
        assertTrue(SearchLogic.matches("你好世界", "世界"))
        assertFalse(SearchLogic.matches("Hello", "world"))
        assertFalse(SearchLogic.matches("Hello", ""))
        assertFalse(SearchLogic.matches("Hello", "   "))
    }

    @Test
    fun splitHighlight_singleMatch() {
        val segments = SearchLogic.splitHighlight("hello world", "world")
        assertEquals(
            listOf(
                SearchLogic.Segment("hello ", false),
                SearchLogic.Segment("world", true)
            ),
            segments
        )
    }

    @Test
    fun splitHighlight_multipleMatchesCaseInsensitive() {
        val segments = SearchLogic.splitHighlight("Go go GO", "go")
        assertEquals(
            listOf(
                SearchLogic.Segment("Go", true),
                SearchLogic.Segment(" ", false),
                SearchLogic.Segment("go", true),
                SearchLogic.Segment(" ", false),
                SearchLogic.Segment("GO", true)
            ),
            segments
        )
    }

    @Test
    fun splitHighlight_noMatchOrBlankQuery() {
        assertEquals(
            listOf(SearchLogic.Segment("abc", false)),
            SearchLogic.splitHighlight("abc", "xyz")
        )
        assertEquals(
            listOf(SearchLogic.Segment("abc", false)),
            SearchLogic.splitHighlight("abc", "")
        )
    }

    @Test
    fun splitHighlight_matchAtEdges() {
        val segments = SearchLogic.splitHighlight("世界你好世界", "世界")
        assertEquals(
            listOf(
                SearchLogic.Segment("世界", true),
                SearchLogic.Segment("你好", false),
                SearchLogic.Segment("世界", true)
            ),
            segments
        )
    }

    @Test
    fun snippet_shortTextReturnedWhole() {
        assertEquals("短文本", SearchLogic.makeSnippet("短文本", "文本"))
    }

    @Test
    fun snippet_centresOnMatchWithEllipses() {
        val text = "a".repeat(50) + "KEYWORD" + "b".repeat(50)
        val snippet = SearchLogic.makeSnippet(text, "keyword", radius = 5)
        assertEquals("…aaaaaKEYWORDbbbbb…", snippet)
    }

    @Test
    fun snippet_noMatchFallsBackToHead() {
        val text = "x".repeat(100)
        val snippet = SearchLogic.makeSnippet(text, "absent", radius = 10)
        assertEquals("x".repeat(20) + "…", snippet)
    }

    @Test
    fun snippet_flattensNewlines() {
        assertEquals("第一行 第二行", SearchLogic.makeSnippet("第一行\n第二行", "第二行"))
    }

    // §56 F4: full-width / half-width equivalence. Full-width
    // literals appear as real characters (this file is UTF-8, like
    // the Chinese literals above).

    @Test
    fun normalize_foldsFullWidthAndKeepsLength() {
        val full = "Ｔｕｘｕｎ"
        assertEquals("Tuxun", SearchLogic.normalizeForSearch(full))
        assertEquals(full.length, SearchLogic.normalizeForSearch(full).length)
        assertEquals("a b", SearchLogic.normalizeForSearch("a　b"))
        assertEquals("你好世界", SearchLogic.normalizeForSearch("你好世界"))
    }

    @Test
    fun matches_fullWidthQueryFindsHalfWidthText() {
        assertTrue(SearchLogic.matches("TuxunChat is nice", "Ｔｕｘｕｎ"))
        assertTrue(SearchLogic.matches("Ｔｕｘｕｎ is nice", "tuxun"))
        assertTrue(SearchLogic.matches("call 123 now", "１２３"))
    }

    @Test
    fun splitHighlight_fullWidthQueryHighlightsOriginalText() {
        val segments = SearchLogic.splitHighlight("my Tuxun app", "Ｔｕｘｕｎ")
        assertEquals(
            listOf(
                SearchLogic.Segment("my ", false),
                SearchLogic.Segment("Tuxun", true),
                SearchLogic.Segment(" app", false)
            ),
            segments
        )
        // The other way round: the highlighted run keeps the
        // original full-width characters for display.
        val segments2 = SearchLogic.splitHighlight("my Ｔｕｘｕｎ app", "tuxun")
        assertEquals(
            listOf(
                SearchLogic.Segment("my ", false),
                SearchLogic.Segment("Ｔｕｘｕｎ", true),
                SearchLogic.Segment(" app", false)
            ),
            segments2
        )
    }

    @Test
    fun snippet_fullWidthQueryCentresOnOriginalMatch() {
        val text = "a".repeat(50) + "KEYWORD" + "b".repeat(50)
        val snippet = SearchLogic.makeSnippet(text, "ＫＥＹＷＯＲＤ", radius = 5)
        assertEquals("…aaaaaKEYWORDbbbbb…", snippet)
    }

    // §102.1: URL detection for the LINKS type.

    @Test
    fun containsUrl_httpAndHttps() {
        assertTrue(SearchLogic.containsUrl("看这个 https://example.com/a 很棒"))
        assertTrue(SearchLogic.containsUrl("http://x.co"))
        assertTrue(SearchLogic.containsUrl("先去 https://a.b/c 再回"))
    }

    @Test
    fun containsUrl_noUrl() {
        assertFalse(SearchLogic.containsUrl("今天天气很好"))
        assertFalse(SearchLogic.containsUrl("ftp://x.co 不算"))
        assertFalse(SearchLogic.containsUrl("example.com 没协议不算"))
    }

    @Test
    fun containsUrl_empty() {
        assertFalse(SearchLogic.containsUrl(""))
        assertFalse(SearchLogic.containsUrl("   "))
    }

    // §149 F1: a bare www. host is a link too — the records page's
    // LINK category already listed it, while search's LINKS filter
    // did not. A www. inside another word, a lone "www." and a
    // bare domain without www. are still not links.
    @Test
    fun containsUrl_bareWwwHost() {
        assertTrue(SearchLogic.containsUrl("去 www.example.com 看看"))
        assertTrue(SearchLogic.containsUrl("www.example.com 在这"))
        assertFalse(SearchLogic.containsUrl("awww.example.com 不算"))
        assertFalse(SearchLogic.containsUrl("www."))
        assertFalse(SearchLogic.containsUrl("example.com 没协议不算"))
    }

    // §150 F2: the foreign-code card's open button needs the whole
    // content to be one URL — a URL inside a sentence must not
    // offer to open.
    @Test
    fun isSingleUrl_cases() {
        assertTrue(SearchLogic.isSingleUrl("www.example.com"))
        assertTrue(SearchLogic.isSingleUrl("https://example.com/path"))
        assertTrue(SearchLogic.isSingleUrl("http://a.b/c"))
        assertFalse(SearchLogic.isSingleUrl("www."))
        assertFalse(SearchLogic.isSingleUrl("awww.example.com"))
        assertFalse(SearchLogic.isSingleUrl("example.com"))
        assertFalse(SearchLogic.isSingleUrl("去 www.example.com 看看"))
        assertFalse(SearchLogic.isSingleUrl(""))
        assertFalse(SearchLogic.isSingleUrl("   "))
    }

    @Test
    fun extractUrls_truncatesAtChinesePunctuation() {
        assertEquals(
            listOf("https://example.com/x"),
            SearchLogic.extractUrls("看这个 https://example.com/x）好")
        )
        assertEquals(
            listOf("https://a.b/c", "http://d.e/f"),
            SearchLogic.extractUrls("https://a.b/c 和 http://d.e/f 两个")
        )
        assertEquals(emptyList<String>(), SearchLogic.extractUrls("没有链接"))
    }

    @Test
    fun attachmentKind_branches() {
        assertEquals(
            SearchLogic.AttachmentKind.IMAGE,
            SearchLogic.attachmentKind(true, false, false, false)
        )
        assertEquals(
            SearchLogic.AttachmentKind.VIDEO,
            SearchLogic.attachmentKind(false, false, true, false)
        )
        assertEquals(
            SearchLogic.AttachmentKind.VOICE,
            SearchLogic.attachmentKind(false, true, false, false)
        )
        assertEquals(null, SearchLogic.attachmentKind(false, false, false, true))
        assertEquals(null, SearchLogic.attachmentKind(false, false, false, false))
    }

    // §159 F1: system / data rows are never search hits — the 1:1
    // loop was missing the gate the group loop and the history
    // page already had.
    @Test
    fun isSearchableRow_patRow_false() {
        val decoded = TextEnvelope.decode(TextEnvelope.encodePat("A", "B", "id"))
        assertFalse(SearchLogic.isSearchableRow(decoded))
    }

    @Test
    fun isSearchableRow_callLogRow_false() {
        val decoded = TextEnvelope.decode(TextEnvelope.encodeCallLog("missed", 0))
        assertFalse(SearchLogic.isSearchableRow(decoded))
    }

    @Test
    fun isSearchableRow_shareRow_false() {
        val decoded = TextEnvelope.decode(TextEnvelope.encodeShareReq())
        assertFalse(SearchLogic.isSearchableRow(decoded))
    }

    @Test
    fun isSearchableRow_editRow_false() {
        val decoded = TextEnvelope.decode(TextEnvelope.encodeMsgEdit("target", "new"))
        assertFalse(SearchLogic.isSearchableRow(decoded))
    }

    @Test
    fun isSearchableRow_plainTextRow_true() {
        val decoded = TextEnvelope.decode("hello world")
        assertTrue(SearchLogic.isSearchableRow(decoded))
    }

    @Test
    fun isSearchableRow_plainRowWithLink_true() {
        val decoded = TextEnvelope.decode("see www.example.com")
        assertTrue(SearchLogic.isSearchableRow(decoded))
    }

    // §159 F2: the LINKS filter judges the row's REAL body — a
    // spoiler row's masked summary hides its link, so judging the
    // summary dropped the row while the records page listed it.
    @Test
    fun linkJudgedOnRealBody_spoilerMaskHidesLink() {
        val realBody = "看看这个 www.example.com"
        val spoiler = TextEnvelope.Decoded(
            body = realBody,
            spoilerRanges = listOf(0..realBody.length)
        )
        val maskedSummary = spoiler.previewSummary("剧透消息")
        assertFalse(SearchLogic.containsUrl(maskedSummary))
        assertTrue(SearchLogic.containsUrl(realBody))
    }

    @Test
    fun linkJudgedOnRealBody_plainRowUnchanged() {
        val realBody = "https://example.com/x"
        val decoded = TextEnvelope.decode(realBody)
        assertTrue(SearchLogic.containsUrl(decoded.body))
        assertTrue(SearchLogic.containsUrl(decoded.previewSummary("剧透消息")))
    }
}
