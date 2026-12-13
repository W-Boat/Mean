package io.github.mangi.eta.mean.mind

import org.junit.Assert.*
import org.junit.Test

class RhythmTest {
    @Test fun temporaryQuietDoesNotTurnNaturalTextIntoScheduledWork() {
        val state = available.copy(quietUntil = 10000L)
        val note = page("明天早上八点提醒我去拿快递。")
        assertEquals(MindAction.SILENT, inferMind(state, note, 8000L, now = 9999L).action)
        assertEquals(MindAction.CURSOR, inferMind(state, note, symbol = "@", now = 9999L).action)
        assertEquals(MindAction.ANSWER, inferMind(state, note, symbol = "@", instruction = note.text, allowCommands = true, now = 9999L).action)
        assertEquals(MindAction.SILENT, inferMind(state, note, 90_000L, now = 10000L).action)
    }
    @Test fun focusRhythmLeavesTimeForTypingAndReachesTheLearnedThreshold() {
        val state = available.copy(presence = Presence.PARTNER, rhythm = Rhythm.FOCUS)
        val note = page("他仍然站在窗前，因为")
        assertEquals(MindAction.SILENT, inferMind(state, note, 15000L).action)
        assertEquals(MindAction.CURSOR, inferMind(state, note, 25000L).action)
        assertEquals(MindAction.SUGGEST, inferMind(state, note, 45000L).action)
        for (rhythm in Rhythm.entries) {
            val times = rhythm.checkpoints()
            assertTrue(times.zipWithNext().all { it.first < it.second })
            assertTrue(times.last() >= 33500L)
        }
    }
}
