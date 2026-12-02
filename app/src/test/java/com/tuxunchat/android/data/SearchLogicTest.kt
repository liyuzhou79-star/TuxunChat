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
}
