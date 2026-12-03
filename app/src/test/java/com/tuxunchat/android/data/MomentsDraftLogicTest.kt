package com.tuxunchat.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Moments-draft rules (§96.2) and the temp-room draft key (§96.3). */
class MomentsDraftLogicTest {

    @Test
    fun isEmpty_blankTextAndNoMedia() {
        assertTrue(MomentsDraftLogic.isEmpty(MomentsDraftLogic.Draft()))
        assertTrue(
            MomentsDraftLogic.isEmpty(
                MomentsDraftLogic.Draft(text = "   \n ")
            )
        )
    }

    @Test
    fun isEmpty_onlySettingsChangedIsStillEmpty() {
        // Changing only visibility / spoiler / remind-ids does not
        // create a draft — there is nothing to resume.
        assertTrue(
            MomentsDraftLogic.isEmpty(
                MomentsDraftLogic.Draft(visibility = Moment.VISIBILITY_PRIVATE)
            )
        )
        assertTrue(MomentsDraftLogic.isEmpty(MomentsDraftLogic.Draft(spoiler = true)))
        assertTrue(
            MomentsDraftLogic.isEmpty(
                MomentsDraftLogic.Draft(remindIds = listOf("u-1"))
            )
        )
    }

    @Test
    fun isEmpty_anyContentCounts() {
        assertFalse(
            MomentsDraftLogic.isEmpty(MomentsDraftLogic.Draft(text = "hi"))
        )
        assertFalse(
            MomentsDraftLogic.isEmpty(
                MomentsDraftLogic.Draft(imageNames = listOf("img_0.jpg"))
            )
        )
        assertFalse(
            MomentsDraftLogic.isEmpty(
                MomentsDraftLogic.Draft(
                    videoName = MomentsDraftLogic.VIDEO_NAME,
                    videoThumbName = MomentsDraftLogic.VIDEO_THUMB_NAME,
                    videoDurationSec = 5
                )
            )
        )
    }

    @Test
    fun normalizeText_trimsButNeverCuts() {
        assertEquals("hello", MomentsDraftLogic.normalizeText("  hello  "))
        val long = "a".repeat(2500)
        assertEquals(long, MomentsDraftLogic.normalizeText(long))
    }

    @Test
    fun normalizeVisibility_illegalFallsBackToPublic() {
        assertEquals(
            Moment.VISIBILITY_PUBLIC,
            MomentsDraftLogic.normalizeVisibility(Moment.VISIBILITY_PUBLIC)
        )
        assertEquals(
            Moment.VISIBILITY_PRIVATE,
            MomentsDraftLogic.normalizeVisibility(Moment.VISIBILITY_PRIVATE)
        )
        assertEquals(
            Moment.VISIBILITY_PUBLIC,
            MomentsDraftLogic.normalizeVisibility("friends-only")
        )
        assertEquals(
            Moment.VISIBILITY_PUBLIC,
            MomentsDraftLogic.normalizeVisibility("")
        )
    }

    @Test
    fun normalizeRemindIds_distinctAndCappedAtTen() {
        assertEquals(
            listOf("a", "b"),
            MomentsDraftLogic.normalizeRemindIds(listOf("a", "a", "b"))
        )
        val twelve = (1..12).map { "u-$it" }
        val capped = MomentsDraftLogic.normalizeRemindIds(twelve)
        assertEquals(10, capped.size)
        assertEquals(twelve.take(10), capped)
    }

    @Test
    fun hasVideo_needsBothNameAndThumb() {
        assertTrue(
            MomentsDraftLogic.hasVideo(
                MomentsDraftLogic.Draft(
                    videoName = MomentsDraftLogic.VIDEO_NAME,
                    videoThumbName = MomentsDraftLogic.VIDEO_THUMB_NAME
                )
            )
        )
        assertFalse(
            MomentsDraftLogic.hasVideo(
                MomentsDraftLogic.Draft(videoName = MomentsDraftLogic.VIDEO_NAME)
            )
        )
        assertFalse(MomentsDraftLogic.hasVideo(MomentsDraftLogic.Draft()))
    }

    @Test
    fun toDraft_halfVideoIsNoVideo() {
        val draft = MomentsDraftLogic.toDraft(
            MomentsDraftLogic.Input(
                text = "  hello  ",
                videoBytes = byteArrayOf(1, 2, 3),
                videoThumb = null,
                videoDurationSec = 9
            ),
            imageNames = emptyList(),
            videoName = MomentsDraftLogic.VIDEO_NAME
        )
        assertEquals("hello", draft.text)
        assertNull(draft.videoName)
        assertNull(draft.videoThumbName)
        assertEquals(0, draft.videoDurationSec)
    }

    @Test
    fun toDraft_completeVideoKeepsNames() {
        val draft = MomentsDraftLogic.toDraft(
            MomentsDraftLogic.Input(
                text = "hello",
                videoBytes = byteArrayOf(1, 2, 3),
                videoThumb = byteArrayOf(4, 5),
                videoDurationSec = 9,
                visibility = "nonsense",
                remindIds = listOf("a", "a", "b")
            ),
            imageNames = listOf("img_0.jpg"),
            videoName = MomentsDraftLogic.VIDEO_NAME
        )
        assertEquals(MomentsDraftLogic.VIDEO_NAME, draft.videoName)
        assertEquals(MomentsDraftLogic.VIDEO_THUMB_NAME, draft.videoThumbName)
        assertEquals(9, draft.videoDurationSec)
        assertEquals(Moment.VISIBILITY_PUBLIC, draft.visibility)
        assertEquals(listOf("a", "b"), draft.remindIds)
    }

    @Test
    fun imageName_isIndexedJpeg() {
        assertEquals("img_0.jpg", MomentsDraftLogic.imageName(0))
        assertEquals("img_8.jpg", MomentsDraftLogic.imageName(8))
    }
}
