package com.tuxunchat.android.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckTest {

    // ---- parseVersion ----

    @Test
    fun parseVersion_handlesPrefixAndPlain() {
        assertEquals(listOf(1, 9, 0), UpdateCheckLogic.parseVersion("v1.9.0"))
        assertEquals(listOf(1, 9, 0), UpdateCheckLogic.parseVersion("1.9.0"))
        assertEquals(listOf(2, 0), UpdateCheckLogic.parseVersion("V2.0"))
        assertEquals(listOf(1, 10, 3), UpdateCheckLogic.parseVersion("  v1.10.3 "))
    }

    @Test
    fun parseVersion_rejectsGarbage() {
        assertNull(UpdateCheckLogic.parseVersion(""))
        assertNull(UpdateCheckLogic.parseVersion("v"))
        assertNull(UpdateCheckLogic.parseVersion("1.9.x"))
        assertNull(UpdateCheckLogic.parseVersion("1..2"))
        assertNull(UpdateCheckLogic.parseVersion("beta"))
    }

    // ---- isNewer ----

    @Test
    fun isNewer_basicMatrix() {
        assertTrue(UpdateCheckLogic.isNewer("v1.9.0", "1.8.0"))
        assertTrue(UpdateCheckLogic.isNewer("v1.8.1", "1.8.0"))
        assertTrue(UpdateCheckLogic.isNewer("v2.0.0", "1.9.9"))
        assertFalse(UpdateCheckLogic.isNewer("v1.8.0", "1.8.0"))
        assertFalse(UpdateCheckLogic.isNewer("v1.7.9", "1.8.0"))
        assertFalse(UpdateCheckLogic.isNewer("v1.8.0", "1.9.0"))
    }

    @Test
    fun isNewer_missingSegmentsCountAsZero() {
        assertTrue(UpdateCheckLogic.isNewer("v1.9", "1.8.9"))
        assertFalse(UpdateCheckLogic.isNewer("v1.9", "1.9.0"))
        assertTrue(UpdateCheckLogic.isNewer("v1.9.1", "1.9"))
    }

    @Test
    fun isNewer_unparseableIsNeverNewer() {
        assertFalse(UpdateCheckLogic.isNewer("garbage", "1.8.0"))
        assertFalse(UpdateCheckLogic.isNewer("v1.9.0", "garbage"))
        assertFalse(UpdateCheckLogic.isNewer("", ""))
    }

    @Test
    fun isNewer_numericNotLexicographic() {
        // "10" > "9" numerically, even though "1.10" < "1.9" as text.
        assertTrue(UpdateCheckLogic.isNewer("v1.10.0", "1.9.0"))
    }

    // ---- parseLatestRelease ----

    @Test
    fun parseLatestRelease_readsGithubJson() {
        val json = """
            {
              "tag_name": "v1.9.0",
              "name": "v1.9.0",
              "body": "第一行\n第二行",
              "html_url": "https://github.com/liyuzhou79-star/TuxunChat/releases/tag/v1.9.0",
              "draft": false,
              "prerelease": false,
              "assets": []
            }
        """.trimIndent()
        val info = UpdateCheckLogic.parseLatestRelease(json)
        assertEquals("v1.9.0", info?.tag)
        assertEquals("第一行\n第二行", info?.body)
        assertTrue(info!!.url.endsWith("/tag/v1.9.0"))
    }

    @Test
    fun parseLatestRelease_rejectsGarbageAndIncomplete() {
        assertNull(UpdateCheckLogic.parseLatestRelease("not json"))
        assertNull(UpdateCheckLogic.parseLatestRelease("{}"))
        assertNull(
            UpdateCheckLogic.parseLatestRelease(
                """{"tag_name": "", "html_url": "https://example.com"}"""
            )
        )
        assertNull(
            UpdateCheckLogic.parseLatestRelease(
                """{"tag_name": "v1.0.0", "html_url": ""}"""
            )
        )
    }

    // ---- summaryLines ----

    @Test
    fun summaryLines_takesFirstNonBlankLines() {
        val body = "\n第一行\n\n第二行\n第三行\n第四行\n第五行\n第六行\n第七行"
        assertEquals(
            "第一行\n第二行\n第三行\n第四行\n第五行\n第六行",
            UpdateCheckLogic.summaryLines(body)
        )
        assertEquals("", UpdateCheckLogic.summaryLines(""))
        assertEquals("", UpdateCheckLogic.summaryLines("\n\n"))
    }

    // ---- classifyFailure (§166 F1) ----

    @Test
    fun classifyFailure_namesTheTrueCause() {
        assertEquals(
            UpdateFailure.NO_NETWORK,
            UpdateCheckLogic.classifyFailure(null, java.net.UnknownHostException())
        )
        assertEquals(
            UpdateFailure.NO_NETWORK,
            UpdateCheckLogic.classifyFailure(null, java.net.ConnectException())
        )
        assertEquals(
            UpdateFailure.TIMEOUT,
            UpdateCheckLogic.classifyFailure(null, java.net.SocketTimeoutException())
        )
        assertEquals(UpdateFailure.RATE_LIMITED, UpdateCheckLogic.classifyFailure(403, null))
        assertEquals(UpdateFailure.RATE_LIMITED, UpdateCheckLogic.classifyFailure(429, null))
        assertEquals(UpdateFailure.SERVER, UpdateCheckLogic.classifyFailure(500, null))
        assertEquals(UpdateFailure.SERVER, UpdateCheckLogic.classifyFailure(404, null))
        assertEquals(UpdateFailure.BAD_RESPONSE, UpdateCheckLogic.classifyFailure(null, null))
    }
}
