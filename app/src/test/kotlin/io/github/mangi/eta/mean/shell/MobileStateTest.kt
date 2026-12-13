package io.github.mangi.eta.mean.shell

import io.github.mangi.eta.mean.Paper
import io.github.mangi.eta.mean.Reply
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MobileStateTest {
    @Test fun onlyThreePackagedFilesBelongToThePanel() {
        val origin = "https://mean.invalid/mobile/"
        for (name in listOf("index.html", "mobile.css", "mobile.js")) {
            assertEquals("mobile/$name", mobileAsset(origin + name))
        }
        for (url in listOf("file:///android_asset/mobile/index.html", "content://mean/mobile/index.html",
            "https://mean.invalid.evil/mobile/index.html", "https://mean.invalid/desk/index.html",
            origin + "index.html?next=other", origin + "../index.html", origin + "mobile.js#x")) {
            assertNull(mobileAsset(url))
        }
    }

    private fun command(action: String, value: String = "", paperId: String = "p") = mobileCommand(
        JSONObject().put("action", action).put("value", value).put("paperId", paperId).toString(), "p",
    )

    @Test fun requiresThreeStringFieldsAndCurrentPaper() {
        val good = """{"paperId":"p", "value":"on", "action":"quiet"}"""
        assertEquals(MobileCommand("quiet", "on"), mobileCommand(good, "p"))
        assertNull(mobileCommand(good, "other"))
        assertNull(command("new", paperId = ""))
        for (invalid in listOf(
            "", "[]", good + good, "$good trailing", " ".repeat(50_000) + good,
            """{"action":"new","paperId":"p"}""",
            """{"action":"new","value":""}""",
            """{"action":"new","value":"","paperId":"p","extra":true}""",
            """{"action":"ask","action":"new","value":"","paperId":"p"}""",
            """{"action":"new","value":null,"paperId":"p"}""",
            """{"action":"font","value":18,"paperId":"p"}""",
            """{"action":"draft","value":{},"paperId":"p"}""",
            """{"action":"ask","value":true,"paperId":"p"}""",
            """{action:'quiet',value:'on',paperId:'p'}""",
        )) assertNull(mobileCommand(invalid, "p"))
    }

    @Test fun onlyExplicitNavigationAndBoundedTextAreAllowed() {
        for (route in listOf("home", "chat", "library", "tasks", "settings", "context")) {
            assertEquals(MobileCommand("route", route), command("route", route))
        }
        assertNull(command("route", "permission"))
        for (action in listOf("ready", "focused", "new", "close", "model", "files", "advancedReply",
            "advancedLibrary", "advancedTasks", "advancedSettings", "setup", "desktop", "personality",
            "advancedContext", "link", "image", "classic")) {
            assertEquals(MobileCommand(action, ""), command(action))
            assertNull(command(action, "unexpected"))
        }
        val text = "引号\"、反斜杠\\、换行\n\t🌿"
        assertEquals(MobileCommand("ask", text), command("ask", text))
        assertEquals(MobileCommand("draft", ""), command("draft"))
        assertNull(command("ask", " \n\t"))
        assertNull(command("draft", "a\u0000b"))
        assertNull(mobileCommand("""{"action":"ask","value":"\ud800","paperId":"p"}""", "p"))
        assertEquals(8_000, command("ask", "\"".repeat(8_000))?.value?.length)
        for (action in listOf("ask", "draft")) assertNull(command(action, "a".repeat(8_001)))
    }

    @Test fun disallowsPrivilegeChangesInvalidIdsAndOutOfRangeSettings() {
        for (action in listOf("approve", "automaticSend", "apiKey", "tools", "permission", "network")) {
            assertNull(command(action, "on"))
        }
        assertEquals(MobileCommand("offline", "on"), command("offline", "on"))
        assertNull(command("offline", "off"))
        for (action in listOf("load", "task", "stop", "accept", "reply")) {
            assertEquals(MobileCommand(action, "id_1-x"), command(action, "id_1-x"))
            for (id in listOf("", "../p", "id:run", "x".repeat(129))) assertNull(command(action, id))
        }
        for (action in listOf("contextBook", "contextLocal", "contextHistory", "breathing", "autoPairs",
            "markdown", "shortcuts", "quiet", "hide")) {
            for (value in listOf("on", "off")) assertEquals(MobileCommand(action, value), command(action, value))
            assertNull(command(action, "true"))
        }
        for ((action, values) in mapOf("font" to listOf("14", "28"), "theme" to listOf("0", "6", "7"),
            "spacing" to listOf("1.3", "1.75", "2", "2.2"))) {
            for (value in values) assertEquals(MobileCommand(action, value), command(action, value))
        }
        for ((action, values) in mapOf("font" to listOf("13", "29", "18.5", "１８"), "theme" to listOf("-1", "8"),
            "spacing" to listOf("1.29", "2.21", "NaN", "Infinity", "1.4f", "2e0"))) {
            for (value in values) assertNull(command(action, value))
        }
    }

    @Test fun onlyVisibleRoutesReceiveCurrentAnswerAndHistoryTitles() {
        val current = Reply(question = "当前问题", text = "当前回答", details = "内部信息", sources = listOf("资料来源"))
        val previous = Reply(question = "上次问题", text = "上次回答")
        val chat = Reply(question = "附件问题", text = "附件回答", chat = true)
        val paper = Paper(text = "私密正文", replies = listOf(previous, chat, current))
        val rows = List(105) { MobileRow("p$it", "行标题", "日期") }
        for (route in listOf("home", "chat", "library", "tasks", "settings", "context", "unknown")) {
            for (hide in listOf(true, false)) {
                val state = paper.mobileContent(route, hide, current, rows)
                val visible = !hide && route in setOf("home", "chat")
                assertEquals(!visible, state.isNull("reply"))
                assertEquals(if (visible) 2 else 0, state.getJSONArray("replies").length())
                assertEquals(if (route == "library") 100 else 0, state.getJSONArray("recent").length())
                assertEquals(if (route == "tasks") 100 else 0, state.getJSONArray("tasks").length())
                if (visible) {
                    assertEquals("当前回答", state.getJSONObject("reply").getString("text"))
                    assertEquals("上次问题", state.getJSONArray("replies").getJSONObject(1).getString("title"))
                }
                val json = state.toString()
                for (secret in listOf("私密正文", "上次回答", "资料来源", "内部信息", "附件问题", "附件回答")) {
                    assertFalse(secret in json)
                }
            }
        }
        assertEquals("未命名文稿", paper.mobileRow().title)
        assertEquals("未命名文稿", paper.copy(text = "").mobileRow().title)
    }

    @Test fun stopAndAcceptMustTargetTheDisplayedAnswerInTheRightState() {
        val reply = Reply(text = "回答")
        val accept = MobileCommand("accept", reply.id)
        val stop = MobileCommand("stop", reply.id)
        assertTrue(reply.allowsMobile(accept))
        assertFalse(reply.allowsMobile(accept.copy(value = "other")))
        assertFalse(reply.allowsMobile(stop))
        assertTrue(reply.copy(streaming = true).allowsMobile(stop))
        assertFalse(reply.copy(streaming = true).allowsMobile(stop.copy(value = "other")))
        for (unsafe in listOf(reply.copy(stale = true), reply.copy(accepted = true), reply.copy(streaming = true),
            reply.copy(start = 0, end = 1, question = "字"),
            reply.copy(error = "已停止"), reply.copy(waiting = true), reply.copy(chat = true), reply.copy(text = " "))) {
            assertFalse(unsafe.allowsMobile(accept))
        }
    }

    @Test fun pagesOwnOnlyTheirActionsAndBackExitsThroughTheAnswerCard() {
        val pages = listOf("home", "chat", "library", "tasks", "settings", "context")
        val owned = mapOf(
            MobileCommand("ask", "问题") to setOf("chat", "home"),
            MobileCommand("image", "") to setOf("home"),
            MobileCommand("load", "p") to setOf("library"),
            MobileCommand("task", "t") to setOf("tasks"),
            MobileCommand("contextLocal", "off") to setOf("context"),
            MobileCommand("offline", "on") to setOf("settings"),
            MobileCommand("permission", "on") to emptySet(),
        )
        for ((cmd, allowed) in owned) assertEquals(allowed, pages.filter { cmd.availableOn(it) }.toSet())
        assertNull(mobileBack("chat"))
        for (route in pages - "chat") {
            var current = route
            repeat(2) {
                mobileBack(current)?.let { parent ->
                    assertTrue(MobileCommand("route", parent).availableOn(current))
                    current = parent
                }
            }
            assertEquals("chat", current)
        }
        assertFalse(MobileCommand("route", "library").availableOn("chat"))
        assertFalse(MobileCommand("close", "").availableOn("permission"))
    }

    @Test fun viewStateIsBoundedAndCannotRestoreAnotherAnswerPosition() {
        val page = MobileViewState()
        page.rememberPosition("chat", "a", 365)
        page.rememberPosition("home", "b", 22)
        assertEquals(0, page.position("home", "a"))
        assertEquals(22, page.position("home", "b"))
        page.rememberPosition("library", null, 86)
        page.rememberPosition("chat", "a", -1)
        assertEquals(365, page.position("chat", "a"))
        assertEquals(0, page.position("chat", "b"))
        assertEquals(86, page.position("library", null))
        assertEquals(0, MobileViewState().position("chat", "a"))
        assertNull(command("position", "-1"))
        assertNull(command("position", "33554433"))
        assertNull(command("position", "999999999999999"))
        assertNull(command("search", "字".repeat(101)))
        assertNull(command("target", "../a"))
        assertEquals("", command("target")?.value)
        assertEquals("上次", command("search", "上次")?.value)
    }
}
