package com.tuxunchat.android.data

import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Status feed assembly (§84.3): grouping order and relative-day labels. */
class StatusFeedLogicTest {

    private fun profile(id: String) = Profile(id = id, username = id)

    private fun status(
        emoji: String,
        body: String,
        createdAt: String? = null
    ) = StatusRow(
        id = "s-$emoji-$body",
        authorId = "a",
        emoji = emoji,
        body = body,
        createdAt = createdAt
    )

    @Test
    fun groupKey_distinguishesEmojiAndText() {
        assertEquals(
            StatusFeedLogic.groupKey(status("😀", "hi")),
            StatusFeedLogic.groupKey(status("😀", "hi"))
        )
        assertTrue(
            StatusFeedLogic.groupKey(status("😀", "hi")) !=
                StatusFeedLogic.groupKey(status("😀", "bye"))
        )
        assertTrue(
            StatusFeedLogic.groupKey(status("😀", "hi")) !=
                StatusFeedLogic.groupKey(status("😎", "hi"))
        )
    }

    @Test
    fun groups_sameStatusTogether_newestGroupFirst() {
        val t1 = "2026-12-03T00:00:00Z"
        val t2 = "2026-12-03T01:00:00Z"
        val t3 = "2026-12-03T02:00:00Z"
        val entries = listOf(
            StatusFeedLogic.Entry(profile("u1"), status("☕", "morning", t1)),
            StatusFeedLogic.Entry(profile("u2"), status("☕", "morning", t2)),
            StatusFeedLogic.Entry(profile("u3"), status("🏃", "run", t3))
        )
        val groups = StatusFeedLogic.groups(entries)
        // The most recently refreshed status leads.
        assertEquals(2, groups.size)
        assertEquals("🏃", groups[0].emoji)
        assertEquals(listOf("u3"), groups[0].members.map { it.profile.id })
        assertEquals("☕", groups[1].emoji)
        // Members inside a group stay newest-first.
        assertEquals(listOf("u2", "u1"), groups[1].members.map { it.profile.id })
    }

    @Test
    fun groups_emptyAndUnparseableStamps() {
        assertTrue(StatusFeedLogic.groups(emptyList()).isEmpty())
        val entries = listOf(
            StatusFeedLogic.Entry(profile("u1"), status("☕", "x", "not-a-date")),
            StatusFeedLogic.Entry(profile("u2"), status("☕", "x", null))
        )
        val groups = StatusFeedLogic.groups(entries)
        assertEquals(1, groups.size)
        assertEquals(2, groups[0].members.size)
    }

    @Test
    fun createdMs_parsesIsoOrNull() {
        assertEquals(
            Instant.parse("2026-12-03T00:00:00Z").toEpochMilli(),
            StatusFeedLogic.createdMs(status("", "", "2026-12-03T00:00:00Z"))
        )
        assertNull(StatusFeedLogic.createdMs(status("", "", "garbage")))
        assertNull(StatusFeedLogic.createdMs(status("", "", null)))
    }

    @Test
    fun dayLabel_branches() {
        val zone = ZoneId.of("Asia/Shanghai")
        // 2026-12-03 is a Thursday (verified by the feed's own
        // weekday rendering, not assumed here).
        val now = Instant.parse("2026-12-03T12:00:00Z").toEpochMilli()
        assertEquals(
            StatusFeedLogic.DayLabel.Today,
            StatusFeedLogic.dayLabel(
                Instant.parse("2026-12-03T01:00:00Z").toEpochMilli(), now, zone
            )
        )
        assertEquals(
            StatusFeedLogic.DayLabel.Yesterday,
            StatusFeedLogic.dayLabel(
                Instant.parse("2026-12-02T10:00:00Z").toEpochMilli(), now, zone
            )
        )
        // 2026-11-29 is a Sunday, four days back.
        val weekday = StatusFeedLogic.dayLabel(
            Instant.parse("2026-11-29T10:00:00Z").toEpochMilli(), now, zone
        )
        assertEquals(
            StatusFeedLogic.DayLabel.Weekday(DayOfWeek.SUNDAY),
            weekday
        )
        // Eight days back is past the weekday window.
        assertEquals(
            StatusFeedLogic.DayLabel.Older,
            StatusFeedLogic.dayLabel(
                Instant.parse("2026-11-25T10:00:00Z").toEpochMilli(), now, zone
            )
        )
        assertEquals(
            StatusFeedLogic.DayLabel.Older,
            StatusFeedLogic.dayLabel(null, now, zone)
        )
    }

    @Test
    fun groupVerb_feelingWordsTakeFeeling() {
        // §109: every word in the feeling set reads 觉得
        // ("1 个朋友觉得不错"), not 在.
        for (word in StatusFeedLogic.FEELING_WORDS) {
            assertTrue(word, StatusFeedLogic.groupVerb(word))
        }
    }

    @Test
    fun groupVerb_activityWordsTakeAt() {
        // §109: activities keep 在 ("1 个朋友在听歌").
        assertFalse(StatusFeedLogic.groupVerb("听歌"))
        assertFalse(StatusFeedLogic.groupVerb("摸鱼"))
        assertFalse(StatusFeedLogic.groupVerb("加班"))
        assertFalse(StatusFeedLogic.groupVerb("跑步"))
        assertFalse(StatusFeedLogic.groupVerb("喜欢晴天"))
        assertFalse(StatusFeedLogic.groupVerb(""))
    }
}
