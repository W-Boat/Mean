package io.github.mangi.eta.mean.time

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.mean.Paper
import io.github.mangi.eta.ui.components.SettingsTextField
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
private fun Line(text: String, quiet: Boolean = false) {
    val ink = MiuixTheme.colorScheme
    Text(text = text,
        style = if (quiet) MiuixTheme.textStyles.footnote1 else MiuixTheme.textStyles.body2,
        color = if (quiet) ink.onSurfaceVariantSummary else ink.onSurface,
        modifier = Modifier.padding(vertical = 4.dp))
}

@Composable
private fun Action(text: String, click: () -> Unit) {
    Box(modifier = Modifier.heightIn(min = 48.dp).clickable(role = Role.Button, onClick = click)
        .padding(horizontal = 8.dp), contentAlignment = Alignment.CenterStart) {
        Text(text = text, style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.primary)
    }
}

private fun TimeEntry.status(): String = when {
    aborted -> "已改期，保留之前的记录"
    agent && !approved -> "尚未授权，不会自动运行"
    paused -> if (failures >= 3) "连续失败，已暂停" else "已暂停"
    running -> "正在处理"
    done -> "已结束"
    else -> due?.let { timing.display(it) }.orEmpty()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TaskCenter(
    paper: Paper,
    onOpenPaper: (String) -> Unit,
    focusId: String? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val entries by MeanTime.entries.collectAsState()
    val registration by MeanTime.registration.collectAsState()
    var detail by remember(focusId) { mutableStateOf(focusId?.substringBefore(':')) }
    var runId by remember(focusId) { mutableStateOf(focusId?.substringAfter(':', "")) }
    var editId by remember { mutableStateOf<String?>(null) }
    var draft by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var enabled by remember { mutableStateOf(MeanNotice.available(context)) }
    val list = rememberLazyListState()
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        enabled = MeanNotice.available(context)
    }
    fun action(block: suspend () -> String) {
        scope.launch {
            message = try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                "无法更新任务，请检查系统权限和可用空间。"
            }
            list.scrollToItem(0)
        }
    }
    fun refresh() = action {
        MeanTime.restore(context)
        enabled = MeanNotice.available(context)
        "已重新读取系统权限和任务。"
    }
    LaunchedEffect(focusId) {
        runCatching { MeanTime.restore(context) }.onFailure { message = "暂时无法读取任务。" }
        list.scrollToItem(0)
    }
    val ordered = entries.sortedWith(compareBy<TimeEntry> { it.id != detail }
        .thenBy { it.aborted || it.done }.thenBy { it.next ?: Long.MAX_VALUE })
    LazyColumn(modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp), state = list,
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item(key = "time-top") {
            Column {
                Line("时间与约定")
                if (message.isNotEmpty()) Line(message)
                if (!enabled) {
                    Line("通知尚未开启。提醒会保存在这里。", true)
                    FlowRow {
                        Action("允许通知") { permission.launch(Manifest.permission.POST_NOTIFICATIONS) }
                        Action("系统设置") {
                            runCatching { context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)) }
                                .onFailure { message = "请在系统设置中允许 Mean 通知。" }
                        }
                    }
                }
                if (registration == MeanNotice.Registration.APPROXIMATE || registration == MeanNotice.Registration.DENIED) {
                    Line(if (registration == MeanNotice.Registration.DENIED) "系统未接受闹钟，请检查权限后重试。" else "当前为非精确提醒，系统可能延后唤醒。", true)
                    Action("管理精确闹钟权限") {
                        runCatching { context.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                            Uri.parse("package:${context.packageName}"))) }.onFailure { message = "请在系统设置中调整闹钟权限。" }
                    }
                }
                if (focusId == null || editId != null || draft.isNotBlank()) {
                    Line(if (editId == null) "关联当前文稿，例「明天 08:30 提醒我取书」" else "修改原约定，保留原稿快照", true)
                    SettingsTextField(label = "写下时间和要做的事", value = draft, inputTransformation = null,
                        onChange = { draft = it.take(2048) })
                    FlowRow {
                        Action(if (editId == null) "安排" else "保存改动") {
                            val text = draft
                            val previous = editId
                            action {
                                val result = MeanTime.create(context, text, paper, previous)
                                val new = MeanTime.entries.value.firstOrNull { it.original == text.trim() && !it.aborted }
                                if (new != null) {
                                    detail = new.id
                                    runId = null
                                    editId = null
                                    draft = ""
                                }
                                result ?: "请写下明确的提醒或定时研究指令。"
                            }
                        }
                        if (editId != null) Action("取消修改") { draft = ""; editId = null }
                        Action("刷新调度") { refresh() }
                    }
                } else Action("新约定") { draft = "明天 08:30 提醒我" }
                if (detail != null && entries.none { it.id == detail }) Line("这份约定已不存在。", true)
                if (entries.isEmpty()) Line("暂无约定。普通提醒在本机完成，无需模型或网络。", true)
            }
        }
        items(ordered, key = { it.id }) { task ->
            var deleting by remember(task.id) { mutableStateOf(false) }
            Column(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) {
                    detail = if (detail == task.id) null else task.id
                    runId = null
                    deleting = false
                    scope.launch { list.scrollToItem(0) }
                }) {
                    Line(task.original)
                    Line(listOf(if (task.agent) "研究" else "本地", task.status(),
                        if (task.timing.repeated) "重复" else "单次").joinToString(" · "), true)
                }
                if (detail == task.id) {
                    if (task.agent && !task.approved && !task.aborted) {
                        Approve(task) { hash, query, source -> action { MeanTime.approve(context, task.id, hash, query, source) } }
                    } else if (task.agent && task.approved) {
                        Line("已授权定时模型 · ${task.source.label}。" +
                            task.query.takeIf { it.isNotEmpty() }?.let { "公开搜索「$it」" }.orEmpty(), true)
                        if (!task.aborted && !task.done) Action("撤销本任务授权") {
                            action { MeanTime.revoke(context, task.id); "已撤销。再次授权前不会执行。" }
                        }
                    }
                    if (!task.aborted && !task.done) {
                        Line(if (task.catchUp) "迟到 3 小时内最多补一次，超过则跳过。" else "迟到超过一分钟直接跳过。", true)
                        Action(if (task.catchUp) "改为过期跳过" else "允许三小时内补一次") {
                            action { MeanTime.changeCatchUp(context, task.id, !task.catchUp); "已更新过期处理。" }
                        }
                    }
                    FlowRow {
                        if (!task.aborted) {
                            if ((!task.agent || task.approved) && !task.done) {
                                Action(if (task.paused) "恢复" else "暂停") { action { MeanTime.pause(context, task.id, !task.paused) } }
                            }
                            Action("改期") {
                                draft = task.original
                                editId = task.id
                                scope.launch { list.scrollToItem(0) }
                            }
                        }
                        Action("打开原稿") { onOpenPaper(task.paperId) }
                        Action(if (deleting) "确认删除约定和快照" else "删除") {
                            if (!deleting) deleting = true else action {
                                MeanTime.remove(context, task.id)
                                detail = null
                                if (editId == task.id) { editId = null; draft = "" }
                                "已删除约定及其快照，原文稿保留。"
                            }
                        }
                        if (deleting) Action("取消") { deleting = false }
                    }
                    val record = task.history.find { it.id == runId } ?: task.history.firstOrNull()
                    if (record != null) {
                        Line("本次 · ${task.timing.display(record.due)}", true)
                        val status = when {
                            record.running -> "运行中"
                            record.dismissed -> "已处理"
                            record.posted -> "已向系统提交通知"
                            record.saved -> "结果已保存，未提交通知"
                            else -> "已记录"
                        }
                        Line(status, true)
                        var answer by remember(record.id, record.saved) { mutableStateOf(record.message) }
                        LaunchedEffect(record.id, record.saved) {
                            if (record.saved) answer = runCatching { MeanTime.readResult(context, record) }.getOrNull() ?: record.message
                        }
                        PagedText(answer)
                        if (!task.paused && !task.aborted && !record.dismissed && record.saved) {
                            FlowRow {
                                Action("十分钟后再提醒") { action {
                                    MeanTime.respond(context, task.id, record.id, true)
                                    "稍后将再次提醒，不会重复发起研究。"
                                } }
                                Action("完成") { action {
                                    MeanTime.respond(context, task.id, record.id, false)
                                    "已处理本次结果。"
                                } }
                            }
                        }
                        if (task.history.size > 1) {
                            var show by remember { mutableStateOf(false) }
                            Action(if (show) "收起记录" else "其他记录 · ${task.history.size - 1}") { show = !show }
                            if (show) task.history.filterNot { it.id == record.id }.forEach { old ->
                                Action(task.timing.display(old.due)) { runId = old.id; show = false }
                            }
                        }
                    }
                    var showSnapshot by remember { mutableStateOf(false) }
                    Action(if (showSnapshot) "收起快照" else "订约时的原文 · 版本 ${task.revision}") { showSnapshot = !showSnapshot }
                    if (showSnapshot) {
                        var source by remember(task.id) { mutableStateOf("正在读取…") }
                        LaunchedEffect(task.id) {
                            source = runCatching { MeanTime.readSnapshot(context, task) }.getOrNull()?.ifBlank { "当时是空白页。" } ?: "快照不可用。"
                        }
                        PagedText(source)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PagedText(text: String) {
    // Bound the height of a single selectable Compose paragraph even on a book-length snapshot.
    var page by remember(text) { mutableStateOf(0) }
    val pages = remember(text) {
        buildList {
            var start = 0
            do {
                var end = (start + 1200).coerceAtMost(text.length)
                if (end < text.length && text[end].isLowSurrogate()) end--
                add(text.substring(start, end))
                start = end
            } while (start < text.length)
        }
    }
    SelectionContainer { Line(pages[page]) }
    if (pages.size > 1) FlowRow {
        if (page > 0) Action("上一页") { page-- }
        Line("${page + 1} / ${pages.size}", true)
        if (page < pages.lastIndex) Action("下一页") { page++ }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Approve(task: TimeEntry, onApprove: (String, String, TimeSource) -> Unit) {
    val context = LocalContext.current
    var model by remember(task.id) { mutableStateOf<Pair<String, String>?>(null) }
    var query by remember(task.id) { mutableStateOf("") }
    var source by remember(task.id) { mutableStateOf(TimeSource.NONE) }
    LaunchedEffect(task.id) { model = runCatching { MeanTime.modelIdentity(context) }.getOrNull() }
    Line("${task.next?.let { task.timing.display(it) }.orEmpty()} · ${model?.first ?: "请先在模型页选择定时模型"}", true)
    Line("授权后，任务到期会发送上面的指令给模型，可能产生费用。离线时跳过。不会自动执行设备操作。", true)
    SettingsTextField(label = "可选 · 每次公开搜索这些关键词", value = query, inputTransformation = null,
        onChange = { query = it.take(256) })
    Line("允许每次读取的范围", true)
    FlowRow {
        TimeSource.entries.filterNot {
            (it == TimeSource.WEEK && task.book.isBlank()) || (it == TimeSource.SNAPSHOT && !task.snapshotAllowed)
        }.forEach { option ->
            Action((if (option == source) "✓ " else "") + option.label) { source = option }
        }
    }
    if (source != TimeSource.NONE) {
        Line("发送最多 12 篇最近修改的文稿节选，共约 12,000 字。排除独写、禁用学习和已删除文稿。", true)
        if (source == TimeSource.WEEK) Line("限定作品《${task.book}》", true)
    }
    if (task.onlyChanges) Line("仅重要变化时提醒，发送上次结果的摘要用于比较。", true)
    val key = model?.second
    if (key != null) Action(if (task.timing.repeated) "授权按此规则定期执行" else "授权这一次") {
        onApprove(key, query, source)
    }
}
