package com.tuxunchat.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Draft rules (§13.4) and the multi-select state machine (§13.5). */
class DraftAndMultiSelectTest {

    // ---- drafts ----

    @Test
    fun draftKeys_areNamespacedPerConversationKind() {
        assertEquals("peer:u-1", DraftLogic.peerKey("u-1"))
        assertEquals("group:g-1", DraftLogic.groupKey("g-1"))
        assertTrue(DraftLogic.peerKey("x") != DraftLogic.groupKey("x"))
    }

    @Test
    fun draftNormalize_keepsTextTrimsEdges() {
        assertEquals("你好", DraftLogic.normalize("  你好  "))
        assertEquals("写了一半的消息", DraftLogic.normalize("写了一半的消息"))
    }

    @Test
    fun draftNormalize_blankMeansClear() {
        assertNull(DraftLogic.normalize(""))
        assertNull(DraftLogic.normalize("   "))
        assertNull(DraftLogic.normalize(" \n "))
    }

    // ---- multi-select ----

    @Test
    fun toggle_addsThenRemoves() {
        var selected = MultiSelectLogic.toggle(emptySet(), "a")
        assertEquals(setOf("a"), selected)
        selected = MultiSelectLogic.toggle(selected, "b")
        assertEquals(setOf("a", "b"), selected)
        selected = MultiSelectLogic.toggle(selected, "a")
        assertEquals(setOf("b"), selected)
    }

    @Test
    fun canAct_onlyWithSelection() {
        assertTrue(!MultiSelectLogic.canAct(emptySet()))
        assertTrue(MultiSelectLogic.canAct(setOf("a")))
    }

    @Test
    fun countLabel_countsSelection() {
        assertEquals("已选 0 条", MultiSelectLogic.countLabel(emptySet()))
        assertEquals("已选 3 条", MultiSelectLogic.countLabel(setOf("a", "b", "c")))
    }
}
