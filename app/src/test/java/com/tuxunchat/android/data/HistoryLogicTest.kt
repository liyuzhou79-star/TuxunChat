package com.tuxunchat.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

/**
 * Categorized chat-history classification (§29.2): only real
 * message kinds get categories, links are detected inside text,
 * and date buckets jump to a day's first message.
 */
class HistoryLogicTest {

    private fun text(
        id: String,
        ms: Long,
        body: String,
        kind: String? = null,
        isBurn: Boolean = false,
        isRecalled: Boolean = false
    ) =
        HistoryLogic.Entry(
            id = id, createdMs = ms, senderId = "u1", kind = kind, body = body,
            isBurn = isBurn, isRecalled = isRecalled
        )

    @Test
    fun media_includesImagesAndVideosButNotVoiceOrStickers() {
        val image = HistoryLogic.Entry("a", 1, "u1", isImage = true)
        val video = HistoryLogic.Entry("b", 2, "u1", isVideo = true)
        val voice = HistoryLogic.Entry("c", 3, "u1", isVoice = true)
        val sticker = HistoryLogic.Entry("d", 4, "u1", isSticker = true)
        assertTrue(HistoryLogic.inCategory(image, HistoryLogic.Category.MEDIA))
        assertTrue(HistoryLogic.inCategory(video, HistoryLogic.Category.MEDIA))
        assertFalse(HistoryLogic.inCategory(voice, HistoryLogic.Category.MEDIA))
        assertFalse(HistoryLogic.inCategory(sticker, HistoryLogic.Category.MEDIA))
        // Files is the attachment list: voice belongs there.
        assertTrue(HistoryLogic.inCategory(voice, HistoryLogic.Category.FILES))
        assertTrue(HistoryLogic.inCategory(image, HistoryLogic.Category.FILES))
        assertFalse(HistoryLogic.inCategory(sticker, HistoryLogic.Category.FILES))
        assertTrue(HistoryLogic.inCategory(sticker, HistoryLogic.Category.STICKER))
    }

    @Test
    fun link_detectsSchemeAndWwwOnly() {
        assertTrue(HistoryLogic.containsLink("看这个 https://example.com/x"))
        assertTrue(HistoryLogic.containsLink("http://a.b"))
        assertTrue(HistoryLogic.containsLink("去 www.example.com 看看"))
        assertFalse(HistoryLogic.containsLink("普通的一句话"))
        assertFalse(HistoryLogic.containsLink("example.com 没有前缀不算"))
        val linkRow = text("l", 5, "链接 https://x.y 在这")
        val plainRow = text("p", 6, "没有链接")
        assertTrue(HistoryLogic.inCategory(linkRow, HistoryLogic.Category.LINK))
        assertFalse(HistoryLogic.inCategory(plainRow, HistoryLogic.Category.LINK))
    }

    @Test
    fun cardAndLocation_followEnvelopeKinds() {
        val card = text("c", 1, "", kind = TextEnvelope.KIND_CARD)
        val loc = text("l", 2, "", kind = TextEnvelope.KIND_LOC)
        val plain = text("p", 3, "你好")
        assertTrue(HistoryLogic.inCategory(card, HistoryLogic.Category.CARD))
        assertFalse(HistoryLogic.inCategory(card, HistoryLogic.Category.LOCATION))
        assertTrue(HistoryLogic.inCategory(loc, HistoryLogic.Category.LOCATION))
        assertFalse(HistoryLogic.inCategory(plain, HistoryLogic.Category.CARD))
        assertFalse(HistoryLogic.inCategory(plain, HistoryLogic.Category.LOCATION))
    }

    @Test
    fun filter_newestFirst() {
        val rows = listOf(
            HistoryLogic.Entry("a", 100, "u1", isImage = true),
            HistoryLogic.Entry("b", 300, "u1", isImage = true),
            HistoryLogic.Entry("c", 200, "u1", isImage = true)
        )
        assertEquals(
            listOf("b", "c", "a"),
            HistoryLogic.filter(rows, HistoryLogic.Category.MEDIA).map { it.id }
        )
    }

    @Test
    fun search_matchesDecryptedBodiesCaseInsensitively() {
        val rows = listOf(
            text("a", 100, "周末去爬山"),
            text("b", 200, "Mountain trip"),
            HistoryLogic.Entry("c", 300, "u1", isImage = true)
        )
        assertEquals(
            listOf("a"),
            HistoryLogic.search(rows, "爬山").map { it.id }
        )
        assertEquals(
            listOf("b"),
            HistoryLogic.search(rows, "mountain").map { it.id }
        )
        assertTrue(HistoryLogic.search(rows, "  ").isEmpty())
        assertTrue(HistoryLogic.search(rows, "不存在").isEmpty())
    }

    @Test
    fun dayBuckets_groupByLocalDayAndPointAtFirstMessage() {
        val zone = ZoneId.of("UTC")
        // 2026-12-01 10:00 / 12:00 UTC and 2026-11-30 09:00 UTC.
        val day1Morning = 1796119200000L // 2026-12-01T10:00:00Z
        val day1Noon = day1Morning + 2 * 3600_000L
        val day0 = day1Morning - 25 * 3600_000L
        val rows = listOf(
            text("noon", day1Noon, "x"),
            text("morning", day1Morning, "x"),
            text("prev", day0, "x")
        )
        val buckets = HistoryLogic.dayBuckets(rows, zone)
        assertEquals(2, buckets.size)
        // Newest day first; its jump target is the day's earliest message.
        assertEquals(2, buckets[0].count)
        assertEquals("morning", buckets[0].firstMessageId)
        assertEquals(1, buckets[1].count)
        assertEquals("prev", buckets[1].firstMessageId)
    }

    @Test
    fun gridOrder_coversEveryCategoryOnce() {
        assertEquals(
            HistoryLogic.Category.entries.toSet(),
            HistoryLogic.GRID_ORDER.toSet()
        )
        assertEquals(HistoryLogic.Category.entries.size, HistoryLogic.GRID_ORDER.size)
    }

    // ---- §114: calendar, day list, burn / recall rules ----

    @Test
    fun monthGrid_december2026_sundayFirst() {
        // 2026-12-01 is a Tuesday, so the first row is Sun/Mon
        // filler, then the 1st at index 2; 31 days, 42 cells.
        val grid = HistoryLogic.monthGrid(java.time.YearMonth.of(2026, 12))
        assertEquals(42, grid.size)
        assertEquals(null, grid[0])
        assertEquals(null, grid[1])
        assertEquals(java.time.LocalDate.of(2026, 12, 1), grid[2])
        assertEquals(java.time.LocalDate.of(2026, 12, 31), grid[32])
        assertEquals(null, grid[33])
        assertEquals(null, grid[41])
    }

    @Test
    fun monthGrid_february2027_28DaysMondayFirst() {
        // 2027-02-01 is a Monday: one filler, then 28 days.
        val grid = HistoryLogic.monthGrid(java.time.YearMonth.of(2027, 2))
        assertEquals(42, grid.size)
        assertEquals(null, grid[0])
        assertEquals(java.time.LocalDate.of(2027, 2, 1), grid[1])
        assertEquals(java.time.LocalDate.of(2027, 2, 28), grid[28])
        assertEquals(null, grid[29])
    }

    @Test
    fun entriesOnDay_oldestFirstAcrossDays() {
        val zone = ZoneId.of("UTC")
        val day1Morning = 1796119200000L // 2026-12-01T10:00:00Z
        val day1Noon = 1796126400000L // 2026-12-01T12:00:00Z
        val day0 = 1796029200000L // 2026-11-30T09:00:00Z
        val rows = listOf(
            text("noon", day1Noon, "x"),
            text("prev", day0, "x"),
            text("morning", day1Morning, "x")
        )
        assertEquals(
            listOf("morning", "noon"),
            HistoryLogic.entriesOnDay(rows, java.time.LocalDate.of(2026, 12, 1), zone)
                .map { it.id }
        )
        assertEquals(
            listOf("prev"),
            HistoryLogic.entriesOnDay(rows, java.time.LocalDate.of(2026, 11, 30), zone)
                .map { it.id }
        )
    }

    @Test
    fun entriesOnDay_excludesBurnIncludesRecalled() {
        val zone = ZoneId.of("UTC")
        val morning = 1796119200000L // 2026-12-01T10:00:00Z
        val noon = 1796126400000L // 2026-12-01T12:00:00Z
        val rows = listOf(
            text("burn", morning, "gone", isBurn = true),
            text("recalled", noon, "", isRecalled = true),
            text("plain", morning + 3600_000L, "hi")
        )
        assertEquals(
            listOf("plain", "recalled"),
            HistoryLogic.entriesOnDay(rows, java.time.LocalDate.of(2026, 12, 1), zone)
                .map { it.id }
        )
    }

    @Test
    fun entriesOnDay_tiesBreakOnId() {
        val zone = ZoneId.of("UTC")
        val ms = 1796119200000L // 2026-12-01T10:00:00Z
        val rows = listOf(text("b", ms, "x"), text("a", ms, "x"))
        assertEquals(
            listOf("a", "b"),
            HistoryLogic.entriesOnDay(rows, java.time.LocalDate.of(2026, 12, 1), zone)
                .map { it.id }
        )
    }

    @Test
    fun visibleMonthRange_minEarliestMaxCurrent() {
        val zone = ZoneId.of("UTC")
        val now = 1797336000000L // 2026-12-15T12:00:00Z
        val rows = listOf(
            text("nov", 1794736800000L, "x"), // 2026-11-15
            text("dec", 1796119200000L, "x") // 2026-12-01
        )
        assertEquals(
            java.time.YearMonth.of(2026, 11) to java.time.YearMonth.of(2026, 12),
            HistoryLogic.visibleMonthRange(rows, zone, now)
        )
    }

    @Test
    fun visibleMonthRange_allBurnOrEmptyIsNull() {
        val zone = ZoneId.of("UTC")
        val now = 1797336000000L // 2026-12-15T12:00:00Z
        assertEquals(
            null,
            HistoryLogic.visibleMonthRange(
                listOf(text("burn", 1796119200000L, "x", isBurn = true)),
                zone, now
            )
        )
        assertEquals(null, HistoryLogic.visibleMonthRange(emptyList(), zone, now))
    }

    @Test
    fun visibleMonthRange_futureEarliestClampsToCurrent() {
        val zone = ZoneId.of("UTC")
        val now = 1797336000000L // 2026-12-15T12:00:00Z
        val rows = listOf(text("future", 1804240800000L, "x")) // 2027-03-05
        assertEquals(
            java.time.YearMonth.of(2026, 12) to java.time.YearMonth.of(2026, 12),
            HistoryLogic.visibleMonthRange(rows, zone, now)
        )
    }

    @Test
    fun inCategory_dateExcludesBurnIncludesRecalled() {
        val burn = text("b", 1, "x", isBurn = true)
        val recalled = text("r", 2, "", isRecalled = true)
        val plain = text("p", 3, "x")
        assertFalse(HistoryLogic.inCategory(burn, HistoryLogic.Category.DATE))
        assertTrue(HistoryLogic.inCategory(recalled, HistoryLogic.Category.DATE))
        assertTrue(HistoryLogic.inCategory(plain, HistoryLogic.Category.DATE))
    }

    @Test
    fun inCategory_recalledExcludedFromOtherCategories() {
        // A recalled row must not surface anywhere but the date
        // view, even if it hypothetically carried media flags.
        val recalledImage = HistoryLogic.Entry(
            "r", 1, "u1", isImage = true, body = "x",
            kind = TextEnvelope.KIND_CARD, isRecalled = true
        )
        assertFalse(HistoryLogic.inCategory(recalledImage, HistoryLogic.Category.MEDIA))
        assertFalse(HistoryLogic.inCategory(recalledImage, HistoryLogic.Category.FILES))
        assertFalse(HistoryLogic.inCategory(recalledImage, HistoryLogic.Category.LINK))
        assertFalse(HistoryLogic.inCategory(recalledImage, HistoryLogic.Category.CARD))
        assertFalse(
            HistoryLogic.inCategory(recalledImage, HistoryLogic.Category.STICKER)
        )
    }

    @Test
    fun search_excludesRecalled() {
        val rows = listOf(
            text("a", 100, "周末去爬山"),
            text("r", 200, "周末去爬山", isRecalled = true)
        )
        assertEquals(listOf("a"), HistoryLogic.search(rows, "爬山").map { it.id })
    }

    @Test
    fun dayBuckets_excludesBurnRows() {
        val zone = ZoneId.of("UTC")
        val morning = 1796119200000L // 2026-12-01T10:00:00Z
        val rows = listOf(
            text("burn", morning, "gone", isBurn = true),
            text("plain", morning + 3600_000L, "hi")
        )
        val buckets = HistoryLogic.dayBuckets(rows, zone)
        assertEquals(1, buckets.size)
        assertEquals(1, buckets[0].count)
        assertEquals("plain", buckets[0].firstMessageId)
        // A day with only burn rows forms no bucket at all.
        assertTrue(
            HistoryLogic.dayBuckets(
                listOf(text("only-burn", morning, "gone", isBurn = true)), zone
            ).isEmpty()
        )
    }
}
