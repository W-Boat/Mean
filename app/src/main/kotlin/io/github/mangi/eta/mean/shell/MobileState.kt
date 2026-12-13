package io.github.mangi.eta.mean.shell

import androidx.lifecycle.viewModelScope
import io.github.mangi.eta.mean.Paper
import io.github.mangi.eta.mean.Reply
import io.github.mangi.eta.mean.library.PAPER_ID
import io.github.mangi.eta.mean.time.MeanTime
import io.github.mangi.eta.mean.time.TimeEntry
import io.github.mangi.eta.mean.time.taskGroups
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

internal data class MobileRow(val id: String, val title: String, val detail: String)
internal data class MobileCommand(val action: String, val value: String)

// Owned by Desk, cleared on paper switch and never written to the saved state bundle.
internal class MobileViewState {
    var search = ""
    private val offsets = mutableMapOf<String, Int>()
    private val reading = mutableMapOf<String, String>()

    fun rememberPosition(route: String, replyId: String?, position: Int) {
        if (route !in routes || position !in 0..33_554_432) return
        if (route in answerRoutes) reading[route] = replyId.orEmpty()
        offsets[route] = position
    }

    fun position(route: String, replyId: String?): Int = when {
        route !in answerRoutes -> offsets[route] ?: 0
        reading[route] == replyId.orEmpty() -> offsets[route] ?: 0
        else -> 0
    }
}

internal val answerRoutes = setOf("home", "chat")
internal fun Desk.mobileTarget() = questionTarget(null, active, !options.hide && questionOptions.contextHistory &&
    !options.quiet && !paper.privateEdits && !engine.offline.value)
internal fun mobileBack(route: String): String? = when (route) {
    "chat" -> null
    "library", "tasks", "settings" -> "home"
    else -> "chat"
}

private const val ROW_LIMIT = 100
private const val INPUT_LIMIT = 8_000
private val mobileDate = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT)

private fun String.clipped(limit: Int): String = when {
    length <= limit -> this
    this[limit - 1].isHighSurrogate() -> take(limit - 1)
    else -> take(limit)
}

internal fun Paper.mobileRow(): MobileRow {
    // Paper.label() can fall back to the body or to a question from another paper.
    val name = title.clipped(72).trim().ifBlank { if (chapter > 0) "第 $chapter 章" else "未命名文稿" }
    return MobileRow(id, name, Instant.ofEpochMilli(updatedAt).atZone(ZoneId.systemDefault()).format(mobileDate))
}

private fun TimeEntry.mobileRow(): MobileRow {
    val detail = when {
        cancelled -> "已取消"
        aborted -> "已改期"
        agent && !approved -> "待授权"
        paused -> "已暂停"
        running -> "正在处理"
        failures > 0 -> "执行失败，查看记录"
        done -> "已结束"
        else -> due?.let { timing.display(it) }.orEmpty()
    }
    return MobileRow(id, words.clipped(72).trim().ifBlank { if (agent) "定时任务" else "提醒" }, detail)
}

internal suspend fun Desk.mobileList(route: String): List<MobileRow> = withContext(Dispatchers.IO) {
    when (route) {
        "library" -> library.index(false).visible(false).take(ROW_LIMIT).map { it.mobileRow() }
        "tasks" -> taskGroups(MeanTime.entries.value, LocalDate.now(), ZoneId.systemDefault()).values
            .asSequence().flatten().take(ROW_LIMIT).map { it.mobileRow() }.toList()
        else -> emptyList()
    }
}

private fun Reply.visibleInMobile() = !chat && !waiting && PAPER_ID.matches(id)

private fun Paper.mobileHistory() = replies.asReversed().asSequence().filter { it.visibleInMobile() }.take(ROW_LIMIT)

internal fun Paper.mobileContent(route: String, hide: Boolean, active: Reply?, rows: List<MobileRow>): JSONObject {
    val visible = !hide && route in answerRoutes
    val current = active?.takeIf { visible && it.visibleInMobile() }?.let {
        JSONObject().put("id", it.id).put("question", it.question.clipped(INPUT_LIMIT))
            .put("text", presentAnswer(it.text, it.streaming).readable).put("error", it.error.clipped(512))
            .put("streaming", it.streaming).put("accepted", it.accepted).put("stale", it.stale)
            .put("selection", it.start >= 0).put("following", it.replyingTo.isNotBlank())
    }
    val history = JSONArray()
    if (visible) for (reply in mobileHistory()) {
        history.put(JSONObject().put("id", reply.id).put("title", reply.question.clipped(64).ifBlank { "片段" }))
    }
    val recent = JSONArray()
    val tasks = JSONArray()
    val list = when (route) {
        "library" -> recent
        "tasks" -> tasks
        else -> null
    }
    if (list != null) for (row in rows.take(ROW_LIMIT)) {
        list.put(JSONObject().put("id", row.id).put("title", row.title).put("detail", row.detail))
    }
    return JSONObject().put("paperId", id).put("reply", current ?: JSONObject.NULL)
        .put("replies", history).put("recent", recent).put("tasks", tasks)
}

internal fun Desk.mobileJson(
    route: String, command: Int, dark: Boolean, motion: Boolean, draft: String,
    rows: List<MobileRow>, offline: Boolean, fileCount: Int, listStatus: String = "ready", allowFocus: Boolean = true,
): String {
    val prefs = options
    val scope = questionOptions
    val limited = prefs.quiet || paper.privateEdits
    val result = paper.mobileContent(route, prefs.hide, active, rows)
        .put("route", route).put("command", command).put("dark", dark).put("motion", motion)
        .put("quiet", prefs.quiet).put("offline", offline).put("font", prefs.font).put("spacing", prefs.spacing)
        .put("theme", prefs.theme).put("hide", prefs.hide)
        .put("position", mobileView.position(route, active?.id))
    if (route == "home") result.put("paperTitle", paper.title.clipped(72)).put("paperLength", paper.text.length)
    if (route in answerRoutes) {
        val target = mobileTarget()
        val parent = questionParent ?: target
        result.put("focusChat", allowFocus && focusChat).put("draft", draft.clipped(INPUT_LIMIT))
            .put("alias", mind.state.value.alias).put("files", fileCount)
            .put("contextHistory", !limited && scope.contextHistory)
            .put("canFollow", target.isNotEmpty()).put("follow", parent.isNotEmpty() && parent == target)
            .put("mismatch", parent.isNotEmpty() && parent != target)
    }
    if (route == "context") {
        val reply = active?.takeIf { !prefs.hide && it.visibleInMobile() }
        result.put("sourceCount", reply?.sources?.size ?: 0).put("hasReply", reply != null)
            .put("limited", limited).put("linked", paper.book.isNotBlank()).put("customScope", scope != prefs)
            .put("contextBook", !limited && paper.book.isNotBlank() && scope.contextBook)
            .put("contextHistory", !limited && scope.contextHistory).put("contextLocal", !limited && scope.contextLocal)
    }
    if (route == "settings") result.put("breathing", prefs.breathing)
        .put("autoPairs", prefs.autoPairs).put("markdown", prefs.markdown).put("shortcuts", prefs.shortcuts)
    if (route == "library") result.put("search", mobileView.search)
    if (route == "library" || route == "tasks") result.put("listStatus", listStatus)
    return result.toString()
}

// Android's JSONObject also accepts comments, unquoted strings and trailing input. Only
// admit three flat string fields before parsing, including on devices that overwrite duplicates.
private const val SPACE = """[ \t\r\n]*+"""
private const val STRING_BODY = """(?:[^"\\\x00-\x1f]++|\\(?:["\\/bfnrt]|u[0-9a-fA-F]{4}))*+"""
private const val FIELD = """$SPACE"(?:action|value|paperId)"$SPACE:$SPACE"$STRING_BODY"$SPACE"""
private val envelope = Regex("""$SPACE\{$FIELD,$FIELD,$FIELD\}$SPACE""")
private val routes = setOf("home", "chat", "library", "tasks", "settings", "context")
private val spacingValue = Regex("[12](?:\\.[0-9]{1,2})?")

private fun String.validInput(): Boolean {
    if (length > INPUT_LIMIT) return false
    var i = 0
    while (i < length) {
        val c = this[i++]
        if (c.isHighSurrogate()) {
            if (i == length || !this[i++].isLowSurrogate()) return false
        } else if (c.isLowSurrogate() || (c < ' ' && c != '\n' && c != '\r' && c != '\t')) return false
    }
    return true
}

private fun MobileCommand.valid(): Boolean = when (action) {
    "route" -> value in routes
    "ready", "focused", "new", "close", "model", "files", "advancedReply", "advancedLibrary", "advancedTasks",
    "advancedSettings", "setup", "desktop", "personality", "advancedContext", "link", "image", "classic",
    "resetScope", "reload" -> value.isEmpty()
    "search" -> value.length <= 100 && value.validInput()
    "position" -> value.length in 1..8 && value.all { it in '0'..'9' } && value.toInt() <= 33_554_432
    "ask", "draft" -> value.validInput() && (action == "draft" || value.isNotBlank())
    "target" -> value.isEmpty() || PAPER_ID.matches(value)
    "load", "task", "reply", "stop", "accept" -> PAPER_ID.matches(value)
    "quiet", "contextBook", "contextLocal", "contextHistory", "breathing", "autoPairs", "markdown", "shortcuts", "hide" ->
        value == "on" || value == "off"
    "offline" -> value == "on"
    "font" -> value.length == 2 && value.all { it in '0'..'9' } && value.toInt() in 14..28
    "spacing" -> spacingValue.matches(value) && value.toDouble() in 1.3..2.2
    "theme" -> value.length == 1 && value[0] in '0'..'7'
    else -> false
}

/** Inactive pages cannot act through an otherwise well-formed message. */
internal fun MobileCommand.availableOn(route: String): Boolean = route in routes && when (action) {
    "ready", "close", "position" -> true
    "route" -> when (route) {
        "chat" -> value == "home" || value == "context"
        "home" -> value in routes && value != "home"
        else -> value == mobileBack(route)
    }
    "ask", "draft", "focused", "reply", "stop", "accept", "advancedReply", "target" -> route in answerRoutes
    "model" -> route in answerRoutes || route == "settings"
    "files" -> route in answerRoutes || route == "context"
    "image", "link" -> route == "home"
    "advancedLibrary", "new", "load", "search" -> route == "library"
    "advancedTasks", "task" -> route == "tasks"
    "reload" -> route == "library" || route == "tasks"
    "personality" -> route == "context" || route == "settings"
    "contextBook", "contextHistory", "contextLocal", "resetScope", "advancedContext" -> route == "context"
    "advancedSettings", "classic", "desktop", "setup", "theme", "spacing", "font", "breathing", "offline",
    "markdown", "autoPairs", "shortcuts", "quiet", "hide" -> route == "settings"
    else -> false
}

internal fun mobileCommand(raw: String, paperId: String): MobileCommand? {
    if (raw.length > INPUT_LIMIT * 6 + 512 || !PAPER_ID.matches(paperId) || !envelope.matches(raw)) return null
    val json = try { JSONObject(raw) } catch (_: JSONException) { return null }
    if (json.opt("paperId") != paperId) return null
    val action = json.opt("action") as? String ?: return null
    val value = json.opt("value") as? String ?: return null
    return MobileCommand(action, value).takeIf { it.valid() }
}

internal fun Reply.allowsMobile(cmd: MobileCommand): Boolean {
    if (cmd.value != id || !visibleInMobile()) return false
    return when (cmd.action) {
        "stop" -> streaming
        "accept" -> start < 0 && !stale && !accepted && !streaming && error.isEmpty() && text.isNotBlank()
        else -> false
    }
}

private fun Desk.loadMobile(id: String) {
    val command = sheetCommand
    leave {
        val saved = paper
        viewModelScope.launch {
            val target = withContext(Dispatchers.IO) { runCatching { library.load(id) }.getOrNull() }
            // Editing can resume while the destination decrypts, even after leave has saved.
            if (page != Page.WRITE || sheetCommand != command) return@launch
            when {
                paper !== saved -> notice("文稿已变化，请再次操作")
                target == null -> notice("未找到这份文稿")
                else -> switch(target)
            }
        }
    }
}

internal fun Desk.applyMobile(cmd: MobileCommand, rows: List<MobileRow>): Boolean {
    if (!ready || page != Page.WRITE || !cmd.valid() || !cmd.availableOn(mobileRoute)) return false
    val value = cmd.value
    val on = value == "on"
    val prefs = options
    when (cmd.action) {
        "load" -> {
            if (rows.take(ROW_LIMIT).none { it.id == value }) return false
            loadMobile(value)
        }
        "task" -> {
            if (rows.take(ROW_LIMIT).none { it.id == value } || MeanTime.entries.value.none { it.id == value }) return false
            editor.hideKeyboard()
            taskId = value
            openPage(Page.TASKS)
        }
        "reply" -> {
            if (prefs.hide || paper.mobileHistory().none { it.id == value }) return false
            focused = value
        }
        "stop", "accept" -> {
            val reply = active ?: return false
            if (prefs.hide || !reply.allowsMobile(cmd)) return false
            if (cmd.action == "stop") cancel(value) else accept(reply)
        }
        "offline" -> offline(true)
        "quiet" -> configure(prefs.copy(quiet = on))
        "font" -> configure(prefs.copy(font = value.toFloat()))
        "spacing" -> configure(prefs.copy(spacing = value.toFloat()))
        "theme" -> configure(prefs.copy(theme = value.toInt()))
        "resetScope" -> resetScope()
        "contextBook", "contextLocal", "contextHistory" -> {
            if (prefs.quiet || paper.privateEdits || cmd.action == "contextBook" && paper.book.isBlank()) return false
            updateQuestionOptions(when (cmd.action) {
                "contextBook" -> questionOptions.copy(contextBook = on)
                "contextLocal" -> questionOptions.copy(contextLocal = on)
                else -> questionOptions.copy(contextHistory = on)
            })
        }
        "breathing" -> configure(prefs.copy(breathing = on))
        "autoPairs" -> configure(prefs.copy(autoPairs = on))
        "markdown" -> configure(prefs.copy(markdown = on))
        "shortcuts" -> configure(prefs.copy(shortcuts = on))
        "hide" -> configure(prefs.copy(hide = on))
        else -> return false
    }
    return true
}
