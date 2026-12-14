package io.github.mangi.eta.mean.shell

import io.github.mangi.eta.mean.Paper
import io.github.mangi.eta.mean.editor.Departure
import io.github.mangi.eta.mean.mind.Presence
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsReturnTest {
    @Test fun everyPrototypeGroupKeepsItsOwnEntryAndPosition() {
        assertEquals(listOf(
            listOf(Setting.TYPE, Setting.KEYS, Setting.MOTION),
            listOf(Setting.MIND, Setting.MODE, Setting.MEMOS, Setting.LEARNING),
            listOf(Setting.MODEL, Setting.TOOLS, Setting.DESKTOP),
            listOf(Setting.BACKUP, Setting.ADVANCED, Setting.GESTURES, Setting.EXAMPLES),
        ), settingGroups.map { group -> group.map { it.first } })
    }

    @Test fun everyCompanionLinkReturnsToItsActualParentAfterRecreation() {
        val paths = listOf(
            listOf(Setting.MIND, Setting.PERSONA, Setting.DESCRIPTION),
            listOf(Setting.MIND, Setting.PERSONA, Setting.REVIEW),
            listOf(Setting.MIND, Setting.PERSONA, Setting.MIND_BACKUP),
            listOf(Setting.MIND, Setting.SIGNALS, Setting.WHY),
            listOf(Setting.MIND, Setting.MODE, Setting.TOOLS),
            listOf(Setting.MEMOS, Setting.LEARNING, Setting.LEARNED),
            listOf(Setting.LEARNING, Setting.MEMOS, Setting.FEEDBACK),
            listOf(Setting.ADVANCED, Setting.VOICE),
            listOf(Setting.KEYS, Setting.SHORTCUTS, Setting.TEMPLATE),
        )
        for (path in paths) {
            val direct = SettingsRoute(path)
            val restored = SettingsRoute.restore(direct.saved())
            assertEquals(path.dropLast(1), restored.back()?.path)
            assertEquals(path, restored.visit(path.last()).path)
            assertNull(SettingsRoute(listOf(path.first())).back())
        }
    }

    @Test fun nestedReturnRestoresSearchBeforeDismissingIt() {
        val result = SettingsRoute(search = "快捷栏")
        val keyboard = result.visit(Setting.KEYS)
        val detail = keyboard.visit(Setting.SHORTCUTS)
        val restored = SettingsRoute.restore(detail.saved())
        assertEquals(detail, restored)
        assertEquals(keyboard, restored.back())
        assertEquals(result, restored.back()?.back())
        assertEquals(SettingsRoute(), result.back())
        assertNull(SettingsRoute().back())
    }

    @Test fun directEntryReturnsToItsSourceAndDuplicateTapsDoNotPushTwice() {
        for (entry in listOf(Setting.TYPE, Setting.MODEL, Setting.SHORTCUTS)) {
            val direct = SettingsRoute(listOf(entry))
            assertNull(SettingsRoute.restore(direct.visit(entry).saved()).back())
        }
        val tools = SettingsRoute().visit(Setting.TOOLS)
        assertEquals(tools, tools.visit(Setting.MODEL).back())
        assertEquals(tools, tools.visit(Setting.MIND).back())
        val privacy = SettingsRoute(search = "独处").visit(Setting.PRIVACY)
        assertEquals(privacy, privacy.visit(Setting.MIND).back())
    }

    @Test fun restorationHandlesEmptySearchAndObsoleteRoutes() {
        val searching = SettingsRoute(search = "")
        assertEquals(searching, SettingsRoute.restore(searching.saved()))
        assertEquals(SettingsRoute(), SettingsRoute.restore(emptyList()))
        assertEquals(SettingsRoute(), SettingsRoute.restore(listOf("search", "字体", "HOME", "OBSOLETE")))
        assertEquals(60, SettingsRoute.restore(SettingsRoute(search = "字".repeat(90)).saved()).search?.length)
    }

    @Test fun restoringSliderDraftCannotRestoreAnOldPermissionOrTheme() {
        val draft = PaperOptions(font = 24f, spacing = 2.1f, margins = 30f, gap = 16f, indent = 2,
            automaticSend = true, webPanel = true, paperHeader = true)
        val active = PaperOptions(theme = 7, quiet = true, automaticSend = false, family = "monospace")
        val merged = active.withMeasurements(draft.measurements())
        assertEquals(active.copy(font = 24f, spacing = 2.1f, margins = 30f, gap = 16f, indent = 2), merged)
        assertEquals(active, active.withMeasurements(listOf(18f)))
        assertEquals(active, active.withMeasurements(listOf(Float.NaN, 2f, 44f, 12f, 4f)))
        assertEquals(listOf(36f, 1.1f, 54f, 0f, 4f),
            active.withMeasurements(listOf(52f, .5f, 95f, -1f, 9f)).measurements())
    }

    @Test fun everyPaperAndGestureSpecificPreviewHasAnUnambiguousDestination() {
        assertEquals((0..7).toList(), paperSamples.sorted())
        assertEquals(8, paperSamples.map(::paperName).distinct().size)
        assertEquals("纯黑", paperName(4))
        assertEquals("跟随系统", paperName(0))
        assertEquals("白纸", paperName(-1))
        assertEquals(listOf("白纸", "雾白", "墨黑", "纯黑", "茶夜", "青灰"), paperSamples.take(6).map(::paperName))
        assertEquals("", appliedDeparture("unknown"))
        for (effect in Departure.entries) {
            assertEquals(if (effect == Departure.DISSOLVE) effect.name else "", appliedDeparture(effect.name))
        }
    }

    @Test fun solitudeWinsOverEveryPresenceWithoutChangingNetworkConsent() {
        val options = PaperOptions(quiet = true, automaticSend = false)
        for (presence in Presence.entries) assertEquals("独处", options.presenceName(presence))
        val resumed = options.copy(quiet = false)
        assertEquals("自动陪伴", resumed.presenceName(Presence.PARTNER))
        assertEquals("全时段陪伴", resumed.presenceName(Presence.ACTIVE))
        assertEquals("仅召唤", resumed.presenceName(Presence.MANUAL))
        assertFalse(resumed.automaticSend)
    }

    @Test fun desktopReviewFailsClosedForOfflineMissingAndUnselectedPapers() {
        val pages = listOf(Paper(id = "a", text = "甲"), Paper(id = "b", text = "乙"))
        assertNull(desktopScope(pages, setOf("a"), true, true, false, true))
        assertNull(desktopScope(pages, setOf("a", "removed"), true, true, false, false))
        assertNull(desktopScope(pages, emptySet(), true, false, false, false))
        assertNull(desktopScope(pages, emptySet(), true, true, true, false))
        val chat = requireNotNull(desktopScope(pages, emptySet(), true, true, false, false))
        assertTrue(chat.chat)
        assertFalse(chat.replies)
        assertTrue(chat.papers.isEmpty())
        val read = requireNotNull(desktopScope(pages, setOf("a"), false, false, false, false))
        assertEquals(setOf("a"), read.papers.keys)
        assertFalse(read.chat)
        assertFalse(read.confirmation().contains("乙"))
    }

    @Test fun desktopReviewReportsPrivateContentAndActualChatScope() {
        val pages = listOf(Paper(id = "a", title = "渡口"), Paper(id = "b", title = "回声", privateEdits = true))
        val quiet = requireNotNull(desktopScope(pages, setOf("a"), false, true, true, false))
        assertFalse(quiet.chat)
        val limited = requireNotNull(desktopScope(pages, setOf("a", "b"), true, true, false, false))
        assertTrue(limited.replies)
        assertFalse(limited.chat)
        assertTrue(limited.confirmation().contains("独处"))
        val chat = requireNotNull(desktopScope(pages, setOf("a"), false, true, false, false))
        assertTrue(chat.confirmation().contains("费用"))
        assertFalse(chat.confirmation().contains("回声"))
    }
}
