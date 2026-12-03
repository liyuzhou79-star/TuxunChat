package com.tuxunchat.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * §119: the recall line must name the fact exactly once. The old
 * call sites led with chat_recall_you ("你撤回了一条消息") and
 * then rendered the fact again, so the line read "你撤回了一条
 * 消息 撤回了一条消息，就当无事发生". [RecallNoteLogic.renderLine]
 * takes a bare name instead — the fact comes only from render().
 */
class RecallNoteLogicTest {

    private val fact = "撤回了一条消息"

    private fun occurrences(line: String, needle: String): Int =
        line.split(needle).size - 1

    @Test
    fun renderLine_mineWithSuffix_factAppearsOnce() {
        val line = RecallNoteLogic.renderLine("你", "", fact, "，就当无事发生")
        assertEquals("你 撤回了一条消息 ，就当无事发生", line)
        assertEquals(1, occurrences(line, fact))
    }

    @Test
    fun renderLine_peerWithPrefix_factAppearsOnce() {
        val line = RecallNoteLogic.renderLine("Tuxun", "嗖——", fact, "")
        assertEquals("Tuxun 嗖—— 撤回了一条消息", line)
        assertEquals(1, occurrences(line, fact))
    }

    @Test
    fun renderLine_noDecorations_nameThenFact() {
        assertEquals("你 撤回了一条消息", RecallNoteLogic.renderLine("你", "", fact, ""))
    }

    @Test
    fun renderLine_peerNoDecorations() {
        assertEquals("hhh 撤回了一条消息", RecallNoteLogic.renderLine("hhh", "", fact, ""))
    }
}
