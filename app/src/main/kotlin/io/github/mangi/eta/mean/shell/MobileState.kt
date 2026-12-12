package io.github.mangi.eta.mean.shell

import androidx.lifecycle.viewModelScope
import io.github.mangi.eta.mean.Paper
import io.github.mangi.eta.mean.Reply
import io.github.mangi.eta.mean.library.PAPER_ID
import io.github.mangi.eta.mean.time.MeanTime
import io.github.mangi.eta.mean.time.TimeEntry
import java.time.Instant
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
        aborted -> "已改期"
        agent && !approved -> "待授权"
        paused -> "已暂停"
        running -> "正在处理"
        done -> "已结束"
        else -> due?.let { timing.display(it) }.orEmpty()
    }
    return MobileRow(id, words.clipped(72).trim().ifBlank { if (agent) "定时任务" else "提醒" }, detail)
}

internal suspend fun Desk.mobileList(route: String): List<MobileRow> = withContext(Dispatchers.IO) {
    when (route) {
        "library" -> library.all().take(ROW_LIMIT).map { it.mobileRow() }
        "tasks" -> MeanTime.entries.value.sortedByDescending { it.created }.take(ROW_LIMIT).map { it.mobileRow() }
        else -> emptyList()
    }
}

private fun Reply.visibleInMobile() = !chat && !waiting && PAPER_ID.matches(id)

private fun Paper.mobileHistory() = replies.asReversed().asSequence().filter { it.visibleInMobile() }.take(ROW_LIMIT)

internal fun Paper.mobileContent(route: String, hide: Boolean, active: Reply?, rows: List<MobileRow>): JSONObject {
    val visible = !hide && (route == "home" || route == "chat")
    val current = active?.takeIf { visible && it.visibleInMobile() }?.let {
        JSONObject().put("id", it.id).put("question", it.question.clipped(INPUT_LIMIT))
            .put("text", presentAnswer(it.text, it.streaming).readable).put("error", it.error.clipped(512))
            .put("streaming", it.streaming).put("accepted", it.accepted).put("stale", it.stale)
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
    rows: List<MobileRow>, offline: Boolean, fileCount: Int,
): String {
    val prefs = options
    return paper.mobileContent(route, prefs.hide, active, rows)
        .put("paperTitle", if (route == "home") paper.title.clipped(72) else "")
        .put("paperLength", if (route == "home") paper.text.length else 0)
        .put("route", route).put("command", command).put("dark", dark).put("motion", motion)
        .put("quiet", prefs.quiet).put("offline", offline).put("font", prefs.font).put("spacing", prefs.spacing)
        .put("theme", prefs.theme).put("focusChat", focusChat).put("draft", draft.clipped(INPUT_LIMIT))
        .put("alias", mind.state.value.alias).put("files", fileCount)
        .put("contextBook", prefs.contextBook).put("contextHistory", prefs.contextHistory)
        .put("contextLocal", prefs.contextLocal).put("breathing", prefs.breathing)
        .put("autoPairs", prefs.autoPairs).put("markdown", prefs.markdown)
        .put("shortcuts", prefs.shortcuts).put("hide", prefs.hide).toString()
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
    "advancedSettings", "setup", "desktop", "personality", "advancedContext", "link", "image", "classic" -> value.isEmpty()
    "ask", "draft" -> value.validInput() && (action == "draft" || value.isNotBlank())
    "load", "task", "reply", "stop", "accept" -> PAPER_ID.matches(value)
    "quiet", "contextBook", "contextLocal", "contextHistory", "breathing", "autoPairs", "markdown", "shortcuts", "hide" ->
        value == "on" || value == "off"
    "offline" -> value == "on"
    "font" -> value.length == 2 && value.all { it in '0'..'9' } && value.toInt() in 14..28
    "spacing" -> spacingValue.matches(value) && value.toDouble() in 1.3..2.2
    "theme" -> value.length == 1 && value[0] in '0'..'6'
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
        "accept" -> !stale && !accepted && !streaming && error.isEmpty() && text.isNotBlank()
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
    if (!ready || page != Page.WRITE || !cmd.valid()) return false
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
            page = Page.TASKS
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
        "contextBook" -> configure(prefs.copy(contextBook = on))
        "contextLocal" -> configure(prefs.copy(contextLocal = on))
        "contextHistory" -> configure(prefs.copy(contextHistory = on))
        "breathing" -> configure(prefs.copy(breathing = on))
        "autoPairs" -> configure(prefs.copy(autoPairs = on))
        "markdown" -> configure(prefs.copy(markdown = on))
        "shortcuts" -> configure(prefs.copy(shortcuts = on))
        "hide" -> configure(prefs.copy(hide = on))
        else -> return false
    }
    return true
}
