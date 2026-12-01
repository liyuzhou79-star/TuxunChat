package com.tuxunchat.android.data

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row-model nullability regression (§21.5 audit): a database NULL
 * in a column the model declares non-null makes decoding throw —
 * that exact bug trapped a real account (tchat_id NULL) on the
 * profile-retry screen. Every nullable column must decode.
 */
class RowModelDecodeTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun profileWithNullTChatIdDecodes() {
        val profile = json.decodeFromString<Profile>(
            """
            {
              "id": "00000000-0000-0000-0000-000000000001",
              "username": "hhh",
              "display_name": "hhh",
              "avatar_path": null,
              "public_key": "AAAA",
              "activated": true,
              "created_at": "2026-12-01T14:21:30+00:00",
              "tchat_id": null,
              "tchat_id_changed_at": null
            }
            """.trimIndent()
        )
        assertNull(profile.tchatId)
        assertNull(profile.tchatIdChangedAt)
        // Unset means: display falls back to the username, and the
        // ID counts as not formally set (changeable any time).
        assertEquals("hhh", profile.shownTChatId)
        assertTrue(profile.tchatIdIsDefault)
        assertNull(profile.tchatIdNextChangeDate)
    }

    @Test
    fun profileWithTChatIdDecodes() {
        val profile = json.decodeFromString<Profile>(
            """
            {
              "id": "00000000-0000-0000-0000-000000000002",
              "username": "someuser",
              "tchat_id": "cool_id-2",
              "tchat_id_changed_at": "2026-11-20T08:00:00+00:00"
            }
            """.trimIndent()
        )
        assertEquals("cool_id-2", profile.tchatId)
        assertEquals("cool_id-2", profile.shownTChatId)
        assertEquals("2026-11-20T08:00:00+00:00", profile.tchatIdChangedAt)
    }

    @Test
    fun profileWithNullAndMissingBioDecodes() {
        // Explicit NULL (schema-v8 run, no description written).
        val withNull = json.decodeFromString<Profile>(
            """
            {
              "id": "00000000-0000-0000-0000-000000000004",
              "username": "someuser",
              "bio": null
            }
            """.trimIndent()
        )
        assertNull(withNull.bio)
        assertNull(withNull.shownBio)
        // Key absent entirely (server has not run schema-v8 yet):
        // reads must still work, the description is simply unset.
        val missing = json.decodeFromString<Profile>(
            """
            {
              "id": "00000000-0000-0000-0000-000000000005",
              "username": "someuser"
            }
            """.trimIndent()
        )
        assertNull(missing.bio)
        assertNull(missing.shownBio)
    }

    @Test
    fun profileWithBioDecodes() {
        val profile = json.decodeFromString<Profile>(
            """
            {
              "id": "00000000-0000-0000-0000-000000000006",
              "username": "someuser",
              "bio": "爱下棋"
            }
            """.trimIndent()
        )
        assertEquals("爱下棋", profile.bio)
        assertEquals("爱下棋", profile.shownBio)
    }

    @Test
    fun profilePatSuffixNullAndPresentDecode() {
        val withNull = json.decodeFromString<Profile>(
            """
            {
              "id": "00000000-0000-0000-0000-000000000007",
              "username": "someuser",
              "pat_suffix": null
            }
            """.trimIndent()
        )
        assertNull(withNull.patSuffix)
        assertNull(withNull.shownPatSuffix)
        val withValue = json.decodeFromString<Profile>(
            """
            {
              "id": "00000000-0000-0000-0000-000000000007",
              "username": "someuser",
              "pat_suffix": "的肩膀"
            }
            """.trimIndent()
        )
        assertEquals("的肩膀", withValue.patSuffix)
        assertEquals("的肩膀", withValue.shownPatSuffix)
    }

    @Test
    fun profileDeactivatedMissingAndPresentDecode() {
        // A server that has not run schema-v11 returns rows with
        // no deactivated key at all; it must default to false so
        // nobody is gated by a column that does not exist (§30.1).
        val missing = json.decodeFromString<Profile>(
            """
            {
              "id": "00000000-0000-0000-0000-000000000008",
              "username": "someuser"
            }
            """.trimIndent()
        )
        assertEquals(false, missing.deactivated)
        val flagged = json.decodeFromString<Profile>(
            """
            {
              "id": "00000000-0000-0000-0000-000000000008",
              "username": "someuser",
              "deactivated": true
            }
            """.trimIndent()
        )
        assertEquals(true, flagged.deactivated)
    }

    @Test
    fun friendshipWithoutPermissionColumnsDecodes() {
        // A server that has not run schema-v10 returns rows with
        // none of the four keys; all four must default to false.
        val row = json.decodeFromString<Friendship>(
            """
            {
              "requester_id": "00000000-0000-0000-0000-000000000001",
              "addressee_id": "00000000-0000-0000-0000-000000000002",
              "status": "accepted"
            }
            """.trimIndent()
        )
        assertEquals(false, row.momentsBlockByRequester)
        assertEquals(false, row.momentsBlockByAddressee)
        assertEquals(false, row.momentsHideByRequester)
        assertEquals(false, row.momentsHideByAddressee)
    }

    @Test
    fun momentWithNullVideoDurationDecodes() {
        val moment = json.decodeFromString<Moment>(
            """
            {
              "id": "00000000-0000-0000-0000-000000000003",
              "author_id": "00000000-0000-0000-0000-000000000001",
              "body": "hi",
              "image_paths": [],
              "video_path": "moments/x.mp4",
              "video_duration_sec": null,
              "remind_user_ids": []
            }
            """.trimIndent()
        )
        assertNull(moment.videoDurationSec)
        assertEquals("moments/x.mp4", moment.videoPath)
    }

    @Test
    fun groupRowWithoutNameDecodesToBlankAndFallsBackForDisplay() {
        // §35.1: the groups.name column is NOT NULL server-side, so
        // a payload without it is belt-and-braces only — decoding
        // must yield a blank name, and the display fallback (no
        // Android resources in unit tests, so the historic label)
        // must step in instead of a blank title.
        val group = json.decodeFromString<GroupRow>(
            """
            {
              "id": "00000000-0000-0000-0000-0000000000aa",
              "owner_id": "00000000-0000-0000-0000-000000000001"
            }
            """.trimIndent()
        )
        assertEquals("", group.name)
        assertEquals("群聊", group.displayName)
    }

    @Test
    fun groupRowWithNameKeepsItForDisplay() {
        val group = json.decodeFromString<GroupRow>(
            """
            {
              "id": "00000000-0000-0000-0000-0000000000ab",
              "name": "周末棋局",
              "owner_id": "00000000-0000-0000-0000-000000000001"
            }
            """.trimIndent()
        )
        assertEquals("周末棋局", group.name)
        assertEquals("周末棋局", group.displayName)
    }
}
