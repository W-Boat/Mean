package io.github.mangi.eta.mean.time

import android.Manifest
import android.app.TimePickerDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.mangi.eta.mean.MeanVault
import io.github.mangi.eta.mean.Paper
import io.github.mangi.eta.mean.library.CollectionAdd
import io.github.mangi.eta.mean.library.CollectionConfirm
import io.github.mangi.eta.mean.library.CollectionDatePicker
import io.github.mangi.eta.mean.library.CollectionEmpty
import io.github.mangi.eta.mean.library.CollectionHeading
import io.github.mangi.eta.mean.library.CollectionIcon
import io.github.mangi.eta.mean.library.CollectionLink
import io.github.mangi.eta.mean.library.CollectionPage
import io.github.mangi.eta.mean.library.CollectionPanel
import io.github.mangi.eta.mean.library.CollectionSegment
import io.github.mangi.eta.mean.library.CollectionStatus
import io.github.mangi.eta.mean.library.LibraryAction
import io.github.mangi.eta.mean.library.LibraryRow
import io.github.mangi.eta.mean.library.PaperLibrary
import io.github.mangi.eta.mean.library.PaperExcerpt
import io.github.mangi.eta.mean.library.label
import io.github.mangi.eta.mean.library.rememberCollectionDraft
import io.github.mangi.eta.mean.shell.Ink
import io.github.mangi.eta.mean.shell.LeafButton
import io.github.mangi.eta.mean.shell.LeafGroup
import io.github.mangi.eta.mean.shell.LeafIcon
import io.github.mangi.eta.mean.shell.LeafMenu
import io.github.mangi.eta.mean.shell.PageFont
import io.github.mangi.eta.mean.shell.PaperChoice
import io.github.mangi.eta.ui.components.SettingsTextField
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassBottomSheet
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Alarm
import top.yukonga.miuix.kmp.icon.symbol.ChevronForward
import top.yukonga.miuix.kmp.icon.symbol.Close1
import top.yukonga.miuix.kmp.icon.symbol.Document
import top.yukonga.miuix.kmp.icon.symbol.Ok
import top.yukonga.miuix.kmp.symbol.VariableSymbol
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
private fun Line(text: String, quiet: Boolean = false) {
    val ink = Ink.current
    Text(text = text,
        style = if (quiet) MiuixTheme.textStyles.footnote1 else MiuixTheme.textStyles.body2,
        color = if (quiet) ink.muted else ink.ink,
        modifier = Modifier.padding(vertical = 4.dp))
}

@Composable
private fun Action(text: String, click: () -> Unit) {
    LibraryAction(text, action = click)
}

private fun TimeEntry.status(): String = when {
    cancelled -> "已取消，保留之前的记录"
    aborted -> "已改期，保留之前的记录"
    agent && !approved -> "尚未授权，不会自动运行"
    paused -> if (failures >= 3) "连续失败，已暂停" else "已暂停"
    running -> "正在处理"
    done -> "已结束"
    else -> due?.let { timing.display(it) }.orEmpty()
}

private val dayFormat = DateTimeFormatter.ofPattern("M 月 d 日")
private val longFormat = DateTimeFormatter.ofPattern("yyyy 年 M 月 d 日")
private val timeFormat = DateTimeFormatter.ofPattern("HH:mm")
private val reminderFormat = DateTimeFormatter.ofPattern("yyyy年M月d日 HH:mm")
private fun LocalDate.relative(today: LocalDate) = when (this) {
    today -> "今天"
    today.plusDays(1) -> "明天"
    today.minusDays(1) -> "昨天"
    else -> format(if (year == today.year) dayFormat else longFormat)
}

private fun TimeEntry.at() = due ?: next ?: history.firstOrNull()?.due ?: created
private fun TimeEntry.priority() = when {
    aborted -> 6
    running -> 0
    agent && !approved -> 2
    failures > 0 || done && history.firstOrNull()?.failed == true -> 3
    paused -> 4
    done -> 5
    else -> 1
}

private fun TimeEntry.section(today: LocalDate, zone: ZoneId): String = when {
    cancelled -> "已取消"
    aborted -> "已改期"
    running -> "进行中"
    agent && !approved -> "待授权"
    priority() == 3 -> "执行失败"
    paused -> "已暂停"
    done -> "历史"
    else -> Instant.ofEpochMilli(at()).atZone(zone).toLocalDate().relative(today)
}

internal fun taskGroups(entries: List<TimeEntry>, today: LocalDate, zone: ZoneId) = entries.sortedWith(
    compareBy<TimeEntry> { it.priority() }.thenBy { if (it.aborted || it.done) -it.at() else it.at() }
        .thenBy { it.id },
).groupBy { it.section(today, zone) }

@Composable
private fun TaskRow(task: TimeEntry, title: String, today: LocalDate, zone: ZoneId, open: () -> Unit) {
    val colors = Ink.current
    val stamp = Instant.ofEpochMilli(task.at()).atZone(zone)
    val secondary = when {
        task.priority() == 3 -> if (task.paused) "连续失败，已暂停" else if (task.done) "查看失败原因" else "下次执行"
        task.aborted || task.paused || task.running || task.agent && !task.approved -> task.status()
        task.done -> if (task.history.firstOrNull()?.dismissed == true) "已完成" else "已结束"
        task.snoozeAt != null && task.due == task.snoozeAt -> "稍后再提醒"
        task.idleDays > 0 || task.onlyChanges -> "条件"
        task.timing.weekdays.size == 1 -> "每周"
        task.timing.repeated -> "重复"
        else -> if (task.agent) "定时研究" else "单次"
    }
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = open)
        .heightIn(min = 72.dp).padding(vertical = 13.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            val day = stamp.toLocalDate().relative(today)
            Text("$day ${stamp.format(timeFormat)}　$secondary", color = colors.muted, fontSize = 13.sp)
            Text(task.words.ifBlank { task.original }, color = if (task.done || task.aborted) colors.muted else colors.ink,
                style = TextStyle(fontSize = 18.sp, lineHeight = 27.sp, fontWeight = FontWeight.Bold, fontFamily = PageFont),
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            val source = title.ifBlank { task.book.ifBlank { "关联文稿" } }
            Text("$source · 版本 ${task.revision}", color = colors.muted, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        LeafIcon("next", color = colors.muted, size = 18.dp)
    }
}

// The dedicated reminder sheet is explicit intent. Complete only a leading, unambiguous
// wall-clock expression. Text typed in the actual paper still follows the original grammar.
private val plainTime = Regex("^((?:今天|明天|后天|明日|今日)(?:早上|上午|下午|晚上|中午|凌晨)?(?:[0-9]{1,2}[:：][0-9]{2}|[零一二两三四五六七八九十0-9]+点(?:半|一刻|三刻|[零一二三四五六七八九十0-9]+分)?))[，, ]*(.+)$")
internal fun reminderText(input: String): String {
    val value = input.trim()
    if (TimeLanguage.parse(value) != TimeIntent.None) return value
    val match = plainTime.matchEntire(value) ?: return value
    val words = match.groupValues[2].trim()
    if (words.isBlank() || words.startsWith("不要") || words.startsWith("取消") || words.first() in "半一二三四五六七八九十0123456789") return value
    return "${match.groupValues[1]} 提醒我$words"
}

@Composable
private fun TaskField(icon: VariableSymbol, title: String, value: String, click: (() -> Unit)? = null) {
    val colors = Ink.current
    Row(Modifier.fillMaxWidth().heightIn(min = 58.dp).then(if (click != null)
        Modifier.clickable(role = Role.Button, onClick = click) else Modifier), verticalAlignment = Alignment.CenterVertically) {
        Icon(painter = rememberSymbolPainter(icon), contentDescription = null, modifier = Modifier.size(22.dp), tint = colors.ink)
        Column(Modifier.weight(1f).padding(start = 14.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, fontSize = 16.sp, color = colors.accent, fontWeight = FontWeight.Medium)
            Text(value, fontSize = 14.sp, color = colors.muted, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
        if (click != null) Icon(painter = rememberSymbolPainter(MiuixIcons.Symbol.ChevronForward), contentDescription = null,
            modifier = Modifier.padding(start = 6.dp).size(16.dp), tint = colors.muted)
    }
}

@Composable
private fun LinkPicker(library: PaperLibrary, paper: Paper, linked: Paper, choose: (Paper) -> Unit) {
    var choices by remember { mutableStateOf<List<Paper>?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(library, paper) {
        try {
            choices = withContext(Dispatchers.IO) { listOf(paper) + library.all().filterNot { it.id == paper.id } }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { failed = true; choices = listOf(paper) }
    }
    if (failed) Line("暂时无法读取其他文稿。", true)
    if (choices == null) Line("正在读取文稿…", true)
    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 320.dp)) {
        items(choices.orEmpty(), key = { it.id }, contentType = { "linked-paper" }) { doc ->
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button) { choose(doc) },
                verticalAlignment = Alignment.CenterVertically) {
                Text(doc.label(), modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis,
                    color = Ink.current.ink, fontSize = 16.sp)
                if (linked.id == doc.id) Icon(painter = rememberSymbolPainter(MiuixIcons.Symbol.Ok), contentDescription = "已选",
                    modifier = Modifier.size(20.dp), tint = Ink.current.accent)
            }
        }
    }
}

@Composable
private fun ReminderPicker(initial: ZonedDateTime, cancel: () -> Unit, change: (String) -> Unit) {
    var day by remember(initial) { mutableStateOf<LocalDate?>(null) }
    val chosen = day
    if (chosen == null) {
        CollectionDatePicker(initial.toLocalDate(), cancel) { day = it }
        return
    }
    val context = LocalContext.current
    val onCancel by rememberUpdatedState(cancel)
    val onChange by rememberUpdatedState(change)
    DisposableEffect(context, chosen, initial) {
        var confirmed = false
        val picker = TimePickerDialog(context, { _, hour, minute ->
            confirmed = true
            onChange(chosen.atTime(hour, minute).format(reminderFormat))
        }, initial.hour, initial.minute, android.text.format.DateFormat.is24HourFormat(context))
        picker.setOnDismissListener { if (!confirmed) onCancel() }
        picker.show()
        onDispose { picker.setOnDismissListener(null); picker.dismiss() }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TaskSheet(show: Boolean, saving: Boolean, issue: String, input: TextFieldValue, editId: String?,
                      linked: Paper, paper: Paper, library: PaperLibrary, onChange: (TextFieldValue) -> Unit,
                      onLink: (Paper) -> Unit, onClose: () -> Unit, onSave: (String, TimeIntent.Plan) -> Unit) {
    var choosing by remember(show, editId) { mutableStateOf(false) }
    var preview by remember(show, editId) { mutableStateOf(false) }
    var picking by remember(show, editId) { mutableStateOf<ZonedDateTime?>(null) }
    var focused by remember(show, editId) { mutableStateOf(false) }
    var restoreInput by remember(show, editId) { mutableStateOf<Boolean?>(null) }
    val draft = input.text
    val requester = remember { FocusRequester() }
    val colors = Ink.current
    val dismiss: () -> Unit = {
        if (choosing) choosing = false else if (preview && !saving) preview = false else if (!saving && picking == null) onClose()
    }
    GlassBottomSheet(show = show, backdrop = null, progressiveBlur = false,
        onDismissRequest = dismiss) { padding ->
        if (!show) return@GlassBottomSheet
        val focus = LocalFocusManager.current
        val keyboard = LocalSoftwareKeyboardController.current
        val imeVisible = WindowInsets.isImeVisible
        Column(Modifier.fillMaxWidth().padding(padding).navigationBarsPadding().imePadding()
            .verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 24.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(when { choosing -> "关联文稿"; preview -> "预览约定"; editId != null -> "修改约定"; else -> "新建约定" },
                    modifier = Modifier.weight(1f).semantics { heading() }, fontSize = 21.sp,
                    fontWeight = FontWeight.SemiBold, color = colors.ink)
                CollectionIcon(MiuixIcons.Symbol.Close1, if (choosing || preview) "返回编辑" else "关闭", colors.muted, dismiss)
            }
            if (choosing) {
                LinkPicker(library, paper, linked) { onLink(it); choosing = false }
                return@Column
            }
            val text = remember(draft) { reminderText(draft) }
            val now = remember(text) { ZonedDateTime.now() }
            val parsed = remember(text, input.composition) { if (input.composition == null) TimeLanguage.parse(text, now) else null }
            val plan = parsed as? TimeIntent.Plan
            val moment = plan?.timing?.let { timing ->
                timing.next(now.toInstant().toEpochMilli())?.let { Instant.ofEpochMilli(it).atZone(timing.zone(now.zone)) }
            }
            val whenLabel = if (moment == null) "选择日期与时间" else buildString {
                append(moment.toLocalDate().relative(now.withZoneSameInstant(moment.zone).toLocalDate()))
                append(' '); append(moment.format(timeFormat))
                if (moment.zone != now.zone) append(" ${moment.zone.id}")
                if (plan?.timing?.repeated == true) append(" · 重复")
            }
            val manual = plan != null && (plan.agent || plan.timing.repeated || moment?.zone != now.zone || "提醒我" !in text)
            if (preview && plan != null && moment != null) {
                PaperExcerpt(plan.words)
                Line("${moment.format(reminderFormat)} · ${moment.zone.id}")
                Line(when {
                    plan.idleDays > 0 -> "连续 ${plan.idleDays} 天未写作时提醒"
                    plan.onlyChanges -> "仅有变化时提醒"
                    plan.timing.repeated -> "重复 · $text"
                    else -> "单次"
                }, true)
                Line(if (editId == null) "${linked.label()} · 订约时版本 ${linked.revision}" else "保留原约定的文稿快照。", true)
                Line(if (plan.agent) "保存后还需确认模型、费用和可用资料。" else "保存后在本机安排提醒。", true)
                if (issue.isNotEmpty()) Line(issue)
                LeafButton(if (saving) "正在保存…" else if (editId != null) "保存改动" else "确认约定",
                    Modifier.fillMaxWidth().padding(top = 12.dp), enabled = !saving) { onSave(text, plan) }
                if (!saving) Action("继续修改") { preview = false }
                return@Column
            }
            picking?.let { initial ->
                // Until both choices are confirmed the draft, linked paper and text selection stay intact.
                ReminderPicker(initial, cancel = { picking = null }) { prefix ->
                    val words = text.substringAfter("提醒我", text).trim()
                    val updated = "$prefix 提醒我$words"
                    onChange(TextFieldValue(updated, TextRange(updated.length)))
                    if (words.isEmpty()) restoreInput = true
                    picking = null
                }
            }
            Line("到时提醒我", true)
            BasicTextField(value = input, onValueChange = { value ->
                    val cleaned = value.text.replace('\n', ' ').replace('\r', ' ').take(2048)
                    onChange(if (value.text == cleaned) value else value.copy(text = cleaned))
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = 65.dp).background(colors.mist, RoundedCornerShape(15.dp))
                    .padding(horizontal = 14.dp).focusRequester(requester)
                    .onFocusChanged { focused = it.isFocused }
                    .semantics { contentDescription = "时间和要做的事" }, enabled = !saving,
                textStyle = TextStyle(color = colors.ink, fontSize = 18.sp, lineHeight = 30.sp),
                cursorBrush = SolidColor(colors.ink), maxLines = 4, decorationBox = { inner ->
                    Box(Modifier.padding(vertical = 12.dp), contentAlignment = Alignment.CenterStart) {
                        if (draft.isEmpty()) Text("明天早上八点半去取书", color = colors.muted,
                            style = TextStyle(fontSize = 18.sp))
                        inner()
                    }
                })
            LaunchedEffect(picking) {
                if (picking == null && !saving) {
                    androidx.compose.runtime.withFrameNanos { }
                    if (restoreInput != false) requester.requestFocus()
                    if (restoreInput == true) keyboard?.show()
                    restoreInput = false
                }
            }
            Spacer(Modifier.height(9.dp))
            TaskField(MiuixIcons.Symbol.Alarm, if (plan?.agent == true) "执行时间" else "当地时间",
                if (manual) "$whenLabel，点按编辑文字" else whenLabel) {
                if (saving) return@TaskField
                if (manual) {
                    requester.requestFocus()
                    keyboard?.show()
                } else {
                    restoreInput = focused && imeVisible
                    focus.clearFocus()
                    picking = moment ?: ZonedDateTime.now().plusDays(1).withHour(8).withMinute(30)
                }
            }
            Line((moment?.zone ?: now.zone).id, true)
            if (plan?.agent != true && input.composition == null && !saving) {
                val mode = when {
                    plan == null -> -1
                    plan.idleDays > 0 || plan.onlyChanges -> 2
                    plan.timing.weekdays.size == 1 -> 1
                    plan.timing.repeated -> -1
                    else -> 0
                }
                CollectionSegment(listOf("单次", "每周", "条件"), mode) { index ->
                    if (mode != index) {
                        val at = moment?.withZoneSameInstant(now.zone) ?: now.plusDays(1).withHour(8).withMinute(30)
                        val time = at.format(timeFormat)
                        val day = "一二三四五六日"[at.dayOfWeek.value - 1]
                        val subject = text.substringAfter("提醒我", text).trim()
                        val prefix = when (index) {
                            0 -> at.format(reminderFormat)
                            1 -> "每周$day $time"
                            else -> "如果连续三天没有写作，每天 $time"
                        }
                        val updated = "$prefix 提醒我$subject"
                        if (updated.length <= 2048) onChange(TextFieldValue(updated, TextRange(updated.length)))
                        requester.requestFocus()
                        keyboard?.show()
                    }
                }
                if (mode == 2) Line("在上方修改未写作天数和检查时间。到期提醒会显示未写作天数。", true)
            }
            if (editId == null) TaskField(MiuixIcons.Symbol.Document, "关联文稿", linked.label()) {
                if (!saving) {
                    restoreInput = focused && imeVisible
                    focus.clearFocus()
                    choosing = true
                }
            } else TaskField(MiuixIcons.Symbol.Document, "关联文稿", "保留订约时的快照")
            if (issue.isNotBlank()) Line(issue, true)
            else if (text.endsWith("提醒我")) Line("接着写下要提醒的事。", true)
            else if (parsed is TimeIntent.Clarify) Line(parsed.message, true)
            else if (parsed == TimeIntent.None && draft.isNotBlank()) Line("请写明日期、时间和要做的事，或点按上方选择时间。", true)
            else if (plan?.agent == true) Line("仅保存研究计划。还需单独确认模型、费用和资料范围。", true)
            else if (plan?.timing?.repeated == true) Line("在上方文字里修改重复规则和时间。", true)
            if (plan != null && editId == null) Line("固定快照 · 本机加密保留第 ${linked.revision} 版。", true)
            if (plan?.agent == true) Line("需要最新授权稿时，请保存后在约定详情中选择「本篇最新」并确认授权。", true)
            val canSave = !saving && plan != null && moment != null
            LeafButton("预览约定", Modifier.fillMaxWidth().padding(top = 18.dp), enabled = canSave) {
                focus.clearFocus()
                preview = true
            }
        }
    }
}

@Composable
private fun TaskGroup(content: @Composable () -> Unit) {
    CollectionPanel(true, true) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) { content() }
    }
}

@Composable
private fun ReminderSettings(enabled: Boolean, registration: MeanNotice.Registration, refresh: () -> Unit, showAll: Boolean = false) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val permissionName = Manifest.permission.POST_NOTIFICATIONS
    var expanded by remember { mutableStateOf(showAll) }
    var explain by remember { mutableStateOf(false) }
    var denied by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        denied = !granted && activity?.shouldShowRequestPermissionRationale(permissionName) != true
        if (granted) refresh()
    }
    val settings = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { refresh() }
    fun open(intent: Intent) {
        error = ""
        runCatching { settings.launch(intent) }.onFailure { error = "请到系统设置中检查 Mean 的通知和闹钟权限。" }
    }
    fun request() {
        if (context.checkSelfPermission(permissionName) == PackageManager.PERMISSION_GRANTED || denied) {
            open(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
        } else permission.launch(permissionName)
    }
    if (explain) CollectionConfirm("允许到时通知", "开启后，Mean 可以在任务到期时发送通知。关闭时仍可在任务详情查看记录。",
        "继续", { explain = false }) { explain = false; request() }
    val alarmIssue = registration == MeanNotice.Registration.DENIED || registration == MeanNotice.Registration.APPROXIMATE
    val summary = when {
        registration == MeanNotice.Registration.DENIED -> "系统未接受闹钟，请检查权限并重试。"
        !enabled -> "通知未开启，提醒保存在任务详情中。"
        alarmIssue -> "系统可能延后提醒。"
        else -> "已开启通知"
    }
    CollectionPanel(true, true) {
        CollectionLink(if (expanded) "收起提醒设置" else "提醒设置", summary) { expanded = !expanded }
        if (expanded) {
            if (enabled) CollectionLink("系统通知设置", "管理通知和锁屏显示") {
                open(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
            } else {
                CollectionLink(if (denied) "前往系统通知设置" else "允许通知", "到时在通知栏显示提醒") {
                    if (denied) request() else explain = true
                }
                if (!denied) LibraryRow {
                    Action("系统设置") { open(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)) }
                }
            }
            if (alarmIssue) CollectionLink("管理精确闹钟权限", "允许系统在指定时间唤醒 Mean") {
                open(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}")))
            }
            if (error.isNotEmpty()) CollectionStatus(error)
            LibraryRow { Action("重新检查提醒权限与安排", refresh) }
        }
    }
}

internal val LocalTaskEntries = staticCompositionLocalOf<List<TimeEntry>?> { null }

private enum class TaskPage(val title: String) {
    NOTICE("通知预览"), RUNS("执行记录"), PERMISSIONS("系统权限"),
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NoticeExample(task: TimeEntry?, open: (TimeEntry) -> Unit) {
    var unlocked by remember { mutableStateOf(false) }
    var result by remember(task?.id) { mutableStateOf("") }
    Line("只预览通知样式，不会发送或修改约定。", true)
    CollectionSegment(listOf("锁屏", "已解锁"), if (unlocked) 1 else 0) { unlocked = it == 1 }
    Column(Modifier.fillMaxWidth().padding(vertical = 12.dp).background(Ink.current.mist, RoundedCornerShape(18.dp)).padding(15.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Mean", fontSize = 17.sp, color = Ink.current.ink, fontWeight = FontWeight.SemiBold)
            Line("刚刚", true)
        }
        Line(when {
            !unlocked -> "一条约定已到，解锁后查看"
            task == null -> "你有一则约定"
            task.agent -> "一份结果已存入任务中心"
            else -> task.words.ifEmpty { task.original }
        })
        if (unlocked && task != null) {
            if (result.isEmpty()) FlowRow {
                Action("打开") { open(task) }
                Action("稍后提醒") { result = "预览中推迟了 10 分钟。" }
                Action("完成") { result = "预览中已处理本次提醒。" }
            } else {
                Line(result, true)
                Action("重新预览") { result = "" }
            }
        }
    }
    Line("锁屏时隐藏正文，系统也可能隐藏整条通知。到期后可在通知或执行记录中选择稍后提醒或完成。", true)
}

private class TaskDraft(paper: Paper, target: String?) {
    var page by mutableStateOf<TaskPage?>(null)
    var requestId = UUID.randomUUID()
    var detail by mutableStateOf(target?.substringBefore(':'))
    var runId by mutableStateOf(target?.substringAfter(':', ""))
    var editId by mutableStateOf<String?>(null)
    var editing by mutableStateOf(false)
    var text by mutableStateOf(TextFieldValue())
    var linked by mutableStateOf(paper)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TaskCenter(
    paper: Paper,
    onOpenPaper: (String) -> Unit,
    focusId: String? = null,
    modifier: Modifier = Modifier,
    onBack: () -> Unit = {},
    initialDraft: String = "",
    onDraftConsumed: () -> Unit = {},
    workbench: @Composable () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val initial = LocalTaskEntries.current
    val stored by MeanTime.entries.collectAsState()
    val entries = initial ?: stored
    val registration by MeanTime.registration.collectAsState()
    val editor = rememberCollectionDraft("task:${paper.id}:$focusId") { TaskDraft(paper, focusId) }
    var detail by editor::detail
    var page by editor::page
    var runId by editor::runId
    var editId by editor::editId
    var editing by editor::editing
    var draft by editor::text
    var linked by editor::linked
    var saving by remember { mutableStateOf(false) }
    var changing by remember { mutableStateOf(false) }
    var loading by remember(focusId, initial) { mutableStateOf(initial == null) }
    var failed by remember(focusId) { mutableStateOf(false) }
    var issue by remember { mutableStateOf("") }
    var message by remember(focusId) { mutableStateOf("") }
    var enabled by remember { mutableStateOf(MeanNotice.available(context)) }
    val overview = rememberLazyListState()
    val focusList = rememberLazyListState()
    val pageList = rememberLazyListState()
    val list = if (detail == null) overview else focusList
    val colors = Ink.current
    var today by remember { mutableStateOf(LocalDate.now()) }
    var zone by remember { mutableStateOf(ZoneId.systemDefault()) }
    val library = remember(context) { PaperLibrary(MeanVault(context)) }
    var titles by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    val paperIds = remember(entries) { entries.map { it.paperId }.distinct() }
    LaunchedEffect(library, paperIds, paper.id, paper.revision, initial) {
        if (initial != null) { titles = mapOf(paper.id to paper.label()); return@LaunchedEffect }
        titles = withContext(Dispatchers.IO) {
            paperIds.associateWith { id ->
                val doc = if (paper.id == id) paper else runCatching { library.load(id) }.getOrNull()
                doc?.takeIf { it.text.isNotBlank() || it.title.isNotBlank() || it.replies.isNotEmpty() }?.label().orEmpty()
            }
        }
    }
    fun back() {
        when {
            saving || changing -> Unit
            editing -> {
                editing = false
                editId = null
                draft = TextFieldValue()
                linked = paper
            }
            detail != null -> { detail = null; runId = null; message = "" }
            page != null -> { page = null; message = "" }
            else -> onBack()
        }
    }
    BackHandler(enabled = !editing, onBack = ::back)
    fun edit(task: TimeEntry?) {
        if (changing || saving) return
        editor.requestId = UUID.randomUUID()
        if (editId != task?.id) {
            val original = task?.original.orEmpty()
            draft = TextFieldValue(original, TextRange(original.length))
        }
        if (task == null && editId != null) linked = paper
        editId = task?.id
        message = ""
        issue = ""
        editing = true
    }
    LaunchedEffect(paper.id, focusId, initialDraft) {
        if (initialDraft.isNotBlank() && focusId == null) {
            editor.requestId = UUID.randomUUID()
            editId = null
            linked = paper
            draft = TextFieldValue(initialDraft, TextRange(initialDraft.length))
            editing = true
            onDraftConsumed()
        }
    }
    fun save(text: String, plan: TimeIntent.Plan) {
        if (saving || !editing) return
        saving = true
        val previous = editId
        val doc = linked
        val requestId = editor.requestId
        scope.launch {
            try {
                val source = if (previous == null && doc.id != paper.id) {
                    withContext(Dispatchers.IO) { library.load(doc.id) }?.takeIf { it == doc } ?: run {
                        issue = "关联的文稿已更改或移除，请重新选择。"
                        return@launch
                    }
                } else doc
                val result = MeanTime.savePlan(context, text, source, previous, plan, requestId)
                if (requestId != editor.requestId) return@launch
                if (result.id == null) issue = result.message else {
                    message = result.message
                    detail = result.id
                    runId = null
                    draft = TextFieldValue()
                    linked = paper
                    editId = null
                    editing = false
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { issue = "暂时无法确认任务状态，请返回任务列表核对。" }
            finally { saving = false }
        }
    }
    fun action(block: suspend () -> String) {
        if (changing || saving) return
        changing = true
        scope.launch {
            message = try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                "无法更新任务，请检查系统权限和可用空间。"
            } finally { changing = false }
            when {
                detail != null -> focusList.scrollToItem(0)
                page != null -> pageList.scrollToItem(0)
                else -> overview.scrollToItem(0)
            }
        }
    }
    fun refresh() = action {
        MeanTime.restore(context)
        failed = false
        enabled = MeanNotice.available(context)
        "已重新读取系统权限和任务。"
    }
    LifecycleResumeEffect(context) {
        enabled = MeanNotice.available(context)
        today = LocalDate.now()
        zone = ZoneId.systemDefault()
        onPauseOrDispose { }
    }
    LaunchedEffect(focusId, initial) {
        if (initial != null) return@LaunchedEffect
        try { MeanTime.restore(context) }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { failed = true }
        finally { loading = false }
    }
    LaunchedEffect(detail, runId) { if (detail != null) focusList.scrollToItem(0) }
    val selected = entries.firstOrNull { it.id == detail }
    val groups = remember(entries, today, zone) { taskGroups(entries, today, zone) }
    val subpage = page
    fun visit(target: TaskPage) {
        pageList.requestScrollToItem(0)
        page = target
        message = ""
    }
    if (detail == null && subpage != null && !editing) {
        val history = remember(entries, subpage) {
            if (subpage != TaskPage.RUNS) emptyList() else entries.flatMap { task -> task.history.map { task to it } }
                .sortedByDescending { it.second.started }
        }
        CollectionPage(subpage.title, ::back, modifier, pageList) {
            if (message.isNotBlank()) item(key = "message") { CollectionStatus(message) }
            when (subpage) {
                TaskPage.PERMISSIONS -> item(key = "permission") {
                    ReminderSettings(enabled, registration, ::refresh, showAll = true)
                    Line("拒绝通知不影响写作。已保存的约定和执行记录仍可在这里查看。", true)
                }
                TaskPage.NOTICE -> item(key = "preview") {
                    val example = entries.filter { it.due != null }.minByOrNull { it.at() } ?: entries.firstOrNull { !it.aborted }
                    NoticeExample(example) { detail = it.id; runId = null }
                }
                TaskPage.RUNS -> {
                    if (history.isEmpty()) item { CollectionEmpty("还没有执行记录", "到期后可查看执行结果和通知状态。", "返回约定", ::back) }
                    items(history, key = { (task, run) -> "${task.id}-${run.id}" }, contentType = { "receipt" }) { (task, run) ->
                        val status = when {
                            run.running -> "运行中"
                            run.failed -> "执行失败"
                            run.dismissed -> "已处理"
                            run.posted -> "已向系统提交通知"
                            run.saved -> "结果已保存，未提交通知"
                            else -> run.message.take(60)
                        }
                        LeafMenu(task.words.ifBlank { task.original }, "line", "${task.timing.display(run.due)}\n$status") {
                            runId = run.id
                            detail = task.id
                        }
                    }
                }
            }
        }
        return
    }
    TaskSheet(editing, saving, issue, draft, editId, linked, paper, library,
        onChange = { if (draft.text != it.text) issue = ""; draft = it }, onLink = { linked = it }, onClose = ::back, onSave = ::save)
    CollectionPage(if (detail == null) "约定" else "约定详情", ::back, modifier = modifier,
        listState = list, root = detail == null,
        actions = { if (!failed && detail == null) CollectionAdd("新建") { edit(null) } }) {
        item(key = "time-top", contentType = "status") {
            if (message.isNotEmpty()) CollectionStatus(message)
            when {
                failed -> CollectionEmpty("暂时无法读取约定", "请重新检查已保存的约定。", "重试", ::refresh)
                loading && (detail != null && selected == null || entries.isEmpty()) -> CollectionStatus("正在读取约定…")
                detail != null && selected == null -> CollectionEmpty("未找到这份约定", "这份约定可能已被删除。", "返回约定", ::back)
                detail == null && entries.isEmpty() -> CollectionStatus("还没有约定。")
            }
        }
        if (detail == null && !failed) groups.forEach { (group, rows) ->
            if (rows.first().priority() != 1) item(key = "group-$group", contentType = "heading") { CollectionHeading(group) }
            itemsIndexed(rows, key = { _, task -> task.id }, contentType = { _, _ -> "task" }) { index, task ->
                if (index != 0 || task.id != groups.values.first().first().id) Spacer(Modifier.fillMaxWidth().height(1.dp).background(colors.stroke))
                TaskRow(task, titles[task.paperId].orEmpty(), today, zone) { detail = task.id; runId = null; message = "" }
            }
        }
        if (selected != null && !failed) item(key = "detail-${selected.id}", contentType = "detail") {
            val task = selected
            var deleting by remember(task.id) { mutableStateOf(false) }
            var cancelling by remember(task.id) { mutableStateOf(false) }
            Text(task.original, style = TextStyle(fontSize = 19.sp, lineHeight = 29.sp, fontFamily = PageFont, fontWeight = FontWeight.Bold), color = colors.ink)
            Line(listOf(if (task.agent) "研究" else "本地", task.status(),
                if (task.timing.repeated) "重复" else "单次").joinToString(" · "), true)
            var snapshot by remember(task.id) { mutableStateOf<String?>(null) }
            LaunchedEffect(task.id) {
                snapshot = if (initial == null) runCatching { MeanTime.readSnapshot(context, task) }.getOrNull()
                    else paper.takeIf { it.id == task.paperId && it.revision == task.revision }?.text
            }
            snapshot?.let { PaperExcerpt(it.take(130).trimEnd { char -> char.isHighSurrogate() }.ifBlank { "新纸" }) }
            Line("订约时版本 ${task.revision}", true)
            LeafGroup {
                LeafMenu("打开关联文稿", detail = titles[task.paperId].orEmpty()) { onOpenPaper(task.paperId) }
                if (!task.aborted) {
                    LeafMenu("修改约定") { edit(task) }
                    if ((!task.agent || task.approved) && !task.done) {
                        LeafMenu(if (task.paused) "恢复" else "暂停") { action { MeanTime.pause(context, task.id, !task.paused) } }
                    }
                }
            }
            if (task.due != null || task.running) ReminderSettings(enabled, registration, ::refresh)
            if (task.agent && (!task.aborted || task.approved)) {
                CollectionHeading("定时研究")
                TaskGroup {
                    if (!task.approved) {
                        Approve(task) { hash, query, source -> action { MeanTime.approve(context, task.id, hash, query, source) } }
                    } else {
                        Line("已授权定时模型 · ${task.source.label}。" +
                            task.query.takeIf { it.isNotEmpty() }?.let { "公开搜索「$it」" }.orEmpty(), true)
                        if (!task.aborted && !task.done) Action("撤销本任务授权") {
                            action { MeanTime.revoke(context, task.id); "已撤销。再次授权前不会执行。" }
                        }
                    }
                }
            }
            if (!task.aborted && !task.done) {
                TaskGroup {
                        Line(if (task.catchUp) "迟到 3 小时内最多补一次，超过则跳过。" else "迟到超过一分钟直接跳过。", true)
                        Action(if (task.catchUp) "改为过期跳过" else "允许三小时内补一次") {
                            action { MeanTime.changeCatchUp(context, task.id, !task.catchUp); "已更新过期处理。" }
                        }
                }
            }
            val record = task.receipt(runId)
            if (record == null && !runId.isNullOrBlank()) {
                CollectionEmpty("这条记录已不在历史中", "每项任务保留最近 50 条记录。", "查看当前任务") { runId = null }
            }
            if (record != null) {
                CollectionHeading("执行记录")
                TaskGroup {
                        Line("本次 · ${task.timing.display(record.due)}", true)
                        val status = when {
                            record.running -> "运行中"
                            record.dismissed -> "已处理"
                            record.posted -> "已向系统提交通知"
                            record.saved -> "结果已保存，未提交通知"
                            else -> "已记录"
                        }
                        Line(status, true)
                        var answer by remember(record.id, record.saved, record.message) { mutableStateOf(record.message) }
                        LaunchedEffect(record.id, record.saved, record.message) {
                            if (record.saved) answer = runCatching { MeanTime.readResult(context, record) }.getOrNull() ?: record.message
                        }
                        PagedText(answer)
                        record.references.filterNot { it.frozen }.forEach { reference ->
                            RevisionLink(library, reference, onOpenPaper)
                        }
                        if (!task.paused && !task.aborted && (!task.agent || task.approved) && !record.dismissed && record.saved) {
                            FlowRow {
                                if (task.snoozeAt == null) Action("十分钟后再提醒") { action {
                                    MeanTime.respondToReceipt(context, task.id, record.id, true)
                                } }
                                Action("完成") { action {
                                    MeanTime.respondToReceipt(context, task.id, record.id, false)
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
            }
            TaskGroup {
                    var showSnapshot by rememberSaveable(task.id, runId) { mutableStateOf(!runId.isNullOrBlank() && record != null &&
                        (!task.agent || record.references.any { it.frozen })) }
                    Action(if (showSnapshot) "收起快照" else "订约时的原文 · 版本 ${task.revision}") { showSnapshot = !showSnapshot }
                    if (showSnapshot) {
                        PagedText(snapshot?.ifBlank { "当时是空白页。" } ?: "快照不可用。")
                    }
            }
            LibraryRow {
                if (!task.done && !task.aborted) Action("取消约定") { cancelling = true }
                Action("删除约定") { deleting = true }
            }
            if (cancelling) CollectionConfirm("取消这份约定？", "停止后续提醒和研究，撤销授权。已保存的记录和快照仍可查看。",
                "确认取消约定", { cancelling = false }) {
                cancelling = false
                action { MeanTime.cancel(context, task.id) }
            }
            if (deleting) CollectionConfirm("删除约定？", "将删除这份约定、执行记录和快照，原文稿会保留。",
                "确认删除", { deleting = false }) {
                deleting = false
                action {
                    MeanTime.remove(context, task.id)
                    detail = null
                    if (editId == task.id) { editId = null; draft = TextFieldValue() }
                    "已删除约定和快照。"
                }
            }
        }
        if (detail == null) item(key = "time-sync", contentType = "settings") {
            LeafGroup {
                LeafMenu("通知预览", "task", "查看锁屏和到期状态") { visit(TaskPage.NOTICE) }
                LeafMenu("执行记录", "line") { visit(TaskPage.RUNS) }
                workbench()
            }
            LeafMenu("系统权限", "shield", if (enabled) "通知已开启" else "通知未授权，仍可查看执行记录。") { visit(TaskPage.PERMISSIONS) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RevisionLink(library: PaperLibrary, reference: TimeReference, open: (String) -> Unit) {
    var expanded by rememberSaveable(reference.paperId, reference.revision) { mutableStateOf(false) }
    var source by remember(reference, expanded) { mutableStateOf<Paper?>(null) }
    var failed by remember(reference, expanded) { mutableStateOf(false) }
    Action(if (expanded) "收起原文" else "查看研究所用的第 ${reference.revision} 版") { expanded = !expanded }
    if (!expanded) return
    LaunchedEffect(reference) {
        try {
            source = withContext(Dispatchers.IO) { library.history(reference.paperId).atRevision(reference.revision) }
            failed = source == null
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { failed = true }
    }
    val revision = source
    when {
        failed -> Line("原稿已移除，或此版本已不在历史中。", true)
        revision == null -> Line("正在读取原文…", true)
        else -> {
            Line(revision.label())
            PagedText(revision.text)
            Action("打开这篇的最新稿") { open(reference.paperId) }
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
    var attempt by remember(task.id) { mutableStateOf(0) }
    var loading by remember(task.id, attempt) { mutableStateOf(true) }
    var failed by remember(task.id, attempt) { mutableStateOf(false) }
    var query by remember(task.id) { mutableStateOf("") }
    var source by remember(task.id) { mutableStateOf(TimeSource.NONE) }
    LaunchedEffect(task.id, attempt) {
        model = null
        try { model = MeanTime.modelIdentity(context) }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { failed = true }
        finally { loading = false }
    }
    Line(task.next?.let { task.timing.display(it) } ?: "请先改期", true)
    if (loading) { Line("正在核对模型与预算…", true); return }
    if (model == null) {
        Line(if (failed) "无法读取模型设置，请检查存储后重试。" else "请在模型与服务中选择定时模型。", true)
        Action("重新检查模型") { attempt++ }
        return
    }
    Line(requireNotNull(model).first, true)
    Action("重新检查模型与预算") { attempt++ }
    Line("授权后，任务到期会发送上面的指令给模型，可能产生费用。离线时跳过。不会自动执行设备操作。", true)
    SettingsTextField(label = "可选 · 每次公开搜索这些关键词", value = query, inputTransformation = null,
        onChange = { query = it.take(256) })
    Line("允许每次读取的范围", true)
    FlowRow {
        TimeSource.entries.filterNot {
            (it == TimeSource.WEEK && task.book.isBlank()) || (it == TimeSource.SNAPSHOT && !task.snapshotAllowed)
        }.forEach { option ->
            PaperChoice(option.label, option == source) { source = option }
        }
    }
    if (source != TimeSource.NONE) {
        Line("发送最多 12 篇最近修改的文稿节选，共约 12,000 字。排除独写、禁用学习和已删除文稿。", true)
        if (source == TimeSource.WEEK) Line("限定作品《${task.book}》 · ${task.branch.ifBlank { "主线" }}" +
            if (task.chapter > 0) " · 截至第 ${task.chapter} 章" else "", true)
    }
    if (task.onlyChanges) Line("仅在有变化时提醒。授权与引用版本未变时，会发送上次结果摘要作比较。", true)
    val key = model?.second
    if (key != null) Action(if (task.timing.repeated) "授权按此规则定期执行" else "授权这一次") {
        onApprove(key, query, source)
    }
}
