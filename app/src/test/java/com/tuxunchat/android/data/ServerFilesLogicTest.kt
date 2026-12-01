package com.tuxunchat.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The pure decisions of the manual server-file cleanup page
 * (design card §42): which group a file lands in, how groups and
 * rows are ordered, how totals treat unknown sizes, how the
 * selection math works, and the own-folder deletion boundary.
 */
class ServerFilesLogicTest {

    private val me = "uid-me"

    private fun chat(
        folder: String,
        name: String,
        size: Long = 100L,
        created: Long = 0L,
        tag: ServerFileTag? = null
    ) = ServerFileEntry(
        bucket = ChatRepository.BUCKET,
        path = "$me/$folder/$name",
        folder = folder,
        sizeBytes = size,
        createdMs = created,
        tag = tag
    )

    private fun moment(
        name: String,
        size: Long = 100L,
        created: Long = 0L,
        tag: ServerFileTag? = null
    ) = ServerFileEntry(
        bucket = MomentsRepository.BUCKET,
        path = "$me/$name",
        folder = "",
        sizeBytes = size,
        createdMs = created,
        tag = tag
    )

    @Test
    fun kindPrefersTheTagOverTheFileName() {
        assertEquals(
            ServerFileKind.VOICE,
            ServerFilesLogic.kindOf(ServerFileTag.CHAT_VOICE, "x.bin")
        )
        assertEquals(
            ServerFileKind.STICKER,
            ServerFilesLogic.kindOf(ServerFileTag.CHAT_STICKER, "x.bin")
        )
        assertEquals(
            ServerFileKind.IMAGE,
            ServerFilesLogic.kindOf(ServerFileTag.AVATAR, "avatar-1.jpg")
        )
    }

    @Test
    fun kindFallsBackToTheFileNameShape() {
        assertEquals(ServerFileKind.VIDEO, ServerFilesLogic.kindOf(null, "a.thumb.bin"))
        assertEquals(ServerFileKind.VIDEO, ServerFilesLogic.kindOf(null, "a.mp4.bin"))
        assertEquals(ServerFileKind.VIDEO, ServerFilesLogic.kindOf(null, "a.mp4"))
        assertEquals(ServerFileKind.IMAGE, ServerFilesLogic.kindOf(null, "a.jpg"))
        assertEquals(ServerFileKind.IMAGE, ServerFilesLogic.kindOf(null, "a.png"))
        assertEquals(ServerFileKind.VOICE, ServerFilesLogic.kindOf(null, "a.m4a"))
        assertEquals(ServerFileKind.FILE, ServerFilesLogic.kindOf(null, "a.bin"))
        assertEquals(ServerFileKind.FILE, ServerFilesLogic.kindOf(null, "a.zip"))
    }

    @Test
    fun groupsRouteByBucketAndFolder() {
        assertEquals(
            ServerFilesLogic.GROUP_MOMENTS,
            ServerFilesLogic.groupKeyOf(moment("m.jpg"), me)
        )
        assertEquals(
            "peer:uid-peer",
            ServerFilesLogic.groupKeyOf(chat("uid-peer", "a.bin"), me)
        )
        assertEquals(
            "group:g1",
            ServerFilesLogic.groupKeyOf(chat("group-g1", "a.bin"), me)
        )
        assertEquals(
            ServerFilesLogic.GROUP_SELF,
            ServerFilesLogic.groupKeyOf(chat(me, "a.bin"), me)
        )
        assertEquals(
            ServerFilesLogic.GROUP_OTHER,
            ServerFilesLogic.groupKeyOf(
                ServerFileEntry(
                    ChatRepository.BUCKET, "$me/a.bin", "", 1L, 0L, null
                ),
                me
            )
        )
    }

    @Test
    fun groupsSortNewestFirstWithMomentsLast() {
        val entries = listOf(
            moment("old.jpg", created = 10L),
            chat("uid-a", "a.bin", created = 100L),
            chat("uid-b", "b.bin", created = 300L),
            chat("uid-a", "a2.bin", created = 200L)
        )
        val groups = ServerFilesLogic.buildGroups(entries, me)
        assertEquals(
            listOf("peer:uid-b", "peer:uid-a", ServerFilesLogic.GROUP_MOMENTS),
            groups.map { it.key }
        )
        // Inside a group: newest first.
        assertEquals(
            listOf("a2.bin", "a.bin"),
            groups[1].entries.map { it.name }
        )
    }

    @Test
    fun totalsIgnoreUnknownSizes() {
        val entries = listOf(
            chat("uid-a", "a.bin", size = 100L),
            chat("uid-a", "b.bin", size = -1L),
            moment("m.jpg", size = 250L)
        )
        assertEquals(350L, ServerFilesLogic.knownSizeTotal(entries))
        assertEquals(1, ServerFilesLogic.unknownSizeCount(entries))
    }

    @Test
    fun orphanMeansNoLocalReference() {
        assertTrue(chat("uid-a", "a.bin").orphan)
        assertFalse(chat("uid-a", "a.bin", tag = ServerFileTag.CHAT_IMAGE).orphan)
        assertFalse(moment("m.jpg", tag = ServerFileTag.MOMENT_IMAGE).orphan)
    }

    @Test
    fun deletionBoundaryDropsForeignPaths() {
        val foreign = ServerFileEntry(
            ChatRepository.BUCKET, "uid-other/uid-me/a.bin", "uid-me", 1L, 0L, null
        )
        val mine = chat("uid-a", "a.bin")
        assertEquals(
            listOf(mine),
            ServerFilesLogic.ownPathsOnly(listOf(foreign, mine), me)
        )
    }

    @Test
    fun selectionToggleAndGroupToggle() {
        val a = chat("uid-a", "a.bin")
        val b = chat("uid-a", "b.bin")
        var selected = ServerFilesLogic.toggleSelection(emptySet(), a.key)
        assertEquals(setOf(a.key), selected)
        selected = ServerFilesLogic.toggleSelection(selected, a.key)
        assertTrue(selected.isEmpty())

        val group = ServerFileGroup("peer:uid-a", listOf(a, b))
        selected = ServerFilesLogic.toggleGroup(setOf(a.key), group)
        assertEquals(setOf(a.key, b.key), selected)
        selected = ServerFilesLogic.toggleGroup(selected, group)
        assertTrue(selected.isEmpty())
    }
}
