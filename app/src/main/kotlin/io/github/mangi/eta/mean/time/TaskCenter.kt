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
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import io.github.mangi.eta.mean.library.CollectionConfirm
import io.github.mangi.eta.mean.library.CollectionDatePicker
import io.github.mangi.eta.mean.library.CollectionEmpty
import io.github.mangi.eta.mean.library.CollectionHeading
import io.github.mangi.eta.mean.library.CollectionIcon
import io.github.mangi.eta.mean.library.CollectionLink
import io.github.mangi.eta.mean.library.CollectionPage
import io.github.mangi.eta.mean.library.CollectionStatus
import io.github.mangi.eta.mean.library.LibraryAction
import io.github.mangi.eta.mean.library.LibraryRow
import io.github.mangi.eta.mean.library.PaperLibrary
import io.github.mangi.eta.mean.library.label
import io.github.mangi.eta.mean.shell.Ink
import io.github.mangi.eta.mean.shell.PaperChoice
import io.github.mangi.eta.ui.components.PreferenceGroupItem
import io.github.mangi.eta.ui.components.SettingsTextField
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassBottomSheet
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Add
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
private fun TimeEntry.section(today: LocalDate, zone: ZoneId): String = when {
    aborted -> "已改期"
    paused -> "已暂停"
    running -> "进行中"
    done && history.firstOrNull()?.dismissed == true -> "已完成"
    done -> "已结束"
    else -> Instant.ofEpochMilli(at()).atZone(zone).toLocalDate().relative(today)
}

@Composable
private fun TaskRow(task: TimeEntry, title: String, today: LocalDate, zone: ZoneId, open: () -> Unit) {
    val colors = Ink.current
    val stamp = Instant.ofEpochMilli(task.at()).atZone(zone)
    val completed = task.done && task.history.firstOrNull()?.dismissed == true && !task.aborted
    val secondary = when {
        task.aborted || task.paused || task.running || task.agent && !task.approved -> task.status()
        task.done && !completed -> task.history.firstOrNull()?.let { if (it.saved) "查看本次结果" else it.message } ?: task.status()
        task.snoozeAt != null && task.due == task.snoozeAt -> "稍后再提醒"
        else -> title.ifBlank { task.book.ifBlank { if (task.agent) "定时研究" else "本地提醒" } }
    }
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = open)
        .heightIn(min = 76.dp).padding(horizontal = 16.dp, vertical = 15.dp), verticalAlignment = Alignment.Top) {
        Box(Modifier.padding(top = 3.dp, start = 2.dp).size(18.dp).then(
            if (completed) Modifier.background(colors.accent, CircleShape)
            else Modifier.border(1.4.dp, colors.ink.copy(alpha = .44f), CircleShape)), contentAlignment = Alignment.Center) {
            if (completed) Icon(painter = rememberSymbolPainter(MiuixIcons.Symbol.Ok), contentDescription = "已完成",
                tint = colors.paper, modifier = Modifier.size(15.dp))
        }
        Spacer(Modifier.width(17.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(task.words.ifBlank { task.original }, color = if (task.done || task.aborted) colors.muted else colors.accent,
                fontSize = 16.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val day = if (task.done || task.aborted || task.paused) stamp.toLocalDate().relative(today) else null
            Text(listOfNotNull(day, secondary, if (task.timing.repeated && !task.aborted) "重复" else null).joinToString(" · "),
                color = colors.muted, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Text(stamp.format(timeFormat), color = if (task.done || task.paused || task.aborted) colors.muted else colors.accent,
            modifier = Modifier.padding(start = 12.dp, top = 1.dp), fontSize = 14.sp, fontWeight = FontWeight.Medium)
    }
}

// The dedicated reminder sheet is explicit intent. Complete only a leading, unambiguous
// wall-clock expression. Text typed in the actual paper still follows the original grammar.
private val plainTime = Regex("^((?:今天|明天|后天|明日|今日)(?:早上|上午|下午|晚上|中午|凌晨)?(?:[0-9]{1,2}[:：][0-9]{2}|[零一二两三四五六七八九十0-9]+点(?:半|一刻|三刻|[零一二三四五六七八九十0-9]+分)?))[，, ]*(.+)$")
private fun reminderText(input: String): String {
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
                      onLink: (Paper) -> Unit, onClose: () -> Unit, onSave: (String) -> Unit) {
    var choosing by remember(show, editId) { mutableStateOf(false) }
    var picking by remember(show, editId) { mutableStateOf<ZonedDateTime?>(null) }
    var focused by remember(show, editId) { mutableStateOf(false) }
    var restoreInput by remember(show, editId) { mutableStateOf<Boolean?>(null) }
    val draft = input.text
    val requester = remember { FocusRequester() }
    val colors = Ink.current
    val dismiss: () -> Unit = { if (choosing) choosing = false else if (!saving && picking == null) onClose() }
    GlassBottomSheet(show = show, backdrop = null, progressiveBlur = false,
        onDismissRequest = dismiss) { padding ->
        if (!show) return@GlassBottomSheet
        val focus = LocalFocusManager.current
        val keyboard = LocalSoftwareKeyboardController.current
        val imeVisible = WindowInsets.isImeVisible
        Column(Modifier.fillMaxWidth().padding(padding).navigationBarsPadding().imePadding()
            .verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 24.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(when { choosing -> "关联文稿"; editId != null -> "修改任务"; else -> "新建任务" },
                    modifier = Modifier.weight(1f).semantics { heading() }, fontSize = 21.sp,
                    fontWeight = FontWeight.SemiBold, color = colors.ink)
                CollectionIcon(MiuixIcons.Symbol.Close1, if (choosing) "返回任务" else "关闭", colors.muted, dismiss)
            }
            if (choosing) {
                LinkPicker(library, paper, linked) { onLink(it); choosing = false }
                return@Column
            }
            val text = remember(draft) { reminderText(draft) }
            val parsed = remember(text) { TimeLanguage.parse(text) }
            val plan = parsed as? TimeIntent.Plan
            val now = remember(text) { ZonedDateTime.now() }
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
            BasicTextField(value = input, onValueChange = { value ->
                    val cleaned = value.text.replace('\n', ' ').replace('\r', ' ').take(2048)
                    onChange(if (value.text == cleaned) value else value.copy(text = cleaned))
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = 65.dp).focusRequester(requester)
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
            Spacer(Modifier.fillMaxWidth().height(1.dp).background(colors.line))
            Spacer(Modifier.height(9.dp))
            TaskField(MiuixIcons.Symbol.Alarm, if (plan?.agent == true) "执行时间" else "提醒时间",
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
            else if (plan?.agent == true) Line("保存后还需授权模型和资料范围，确认前不会执行。", true)
            else if (plan?.timing?.repeated == true) Line("在上方文字里修改重复规则和时间。", true)
            val canSave = !saving && draft.isNotBlank() && !text.endsWith("提醒我")
            Box(Modifier.fillMaxWidth().padding(top = 18.dp).heightIn(min = 48.dp).clip(CircleShape)
                .background(if (canSave) colors.accent else colors.field)
                .clickable(enabled = canSave, role = Role.Button) { focus.clearFocus(); onSave(text) }
                .padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                Text(when { saving -> "正在保存…"; editId != null -> "保存改动"; plan?.agent == true -> "保存任务"; else -> "保存提醒" },
                    color = if (canSave) MiuixTheme.colorScheme.onPrimary else colors.muted, fontWeight = FontWeight.Medium, fontSize = 15.sp)
            }
        }
    }
}

@Composable
private fun TaskGroup(content: @Composable () -> Unit) {
    PreferenceGroupItem(true, true) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) { content() }
    }
}

@Composable
private fun ReminderSettings(enabled: Boolean, registration: MeanNotice.Registration, refresh: () -> Unit) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val permissionName = Manifest.permission.POST_NOTIFICATIONS
    var expanded by remember { mutableStateOf(false) }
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
    PreferenceGroupItem(true, true) {
        CollectionLink(if (expanded) "收起提醒设置" else "提醒设置", summary) { expanded = !expanded }
        if (expanded) {
            if (!enabled) {
                CollectionLink(if (denied) "前往系统通知设置" else "允许通知", "到时在通知栏显示提醒") {
                    if (activity?.shouldShowRequestPermissionRationale(permissionName) == true) explain = true else request()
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TaskCenter(
    paper: Paper,
    onOpenPaper: (String) -> Unit,
    focusId: String? = null,
    modifier: Modifier = Modifier,
    onBack: () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val entries by MeanTime.entries.collectAsState()
    val registration by MeanTime.registration.collectAsState()
    var detail by remember(focusId) { mutableStateOf(focusId?.substringBefore(':')) }
    var runId by remember(focusId) { mutableStateOf(focusId?.substringAfter(':', "")) }
    var editId by remember(paper.id, focusId) { mutableStateOf<String?>(null) }
    var editing by remember(paper.id, focusId) { mutableStateOf(false) }
    var draft by remember(paper.id, focusId) { mutableStateOf(TextFieldValue()) }
    var linked by remember(paper.id, focusId) { mutableStateOf(paper) }
    var saving by remember { mutableStateOf(false) }
    var changing by remember { mutableStateOf(false) }
    var loading by remember(focusId) { mutableStateOf(true) }
    var failed by remember(focusId) { mutableStateOf(false) }
    var issue by remember { mutableStateOf("") }
    var message by remember(focusId) { mutableStateOf("") }
    var enabled by remember { mutableStateOf(MeanNotice.available(context)) }
    val overview = rememberLazyListState()
    val focusList = rememberLazyListState()
    val list = if (detail == null) overview else focusList
    val colors = Ink.current
    var today by remember { mutableStateOf(LocalDate.now()) }
    var zone by remember { mutableStateOf(ZoneId.systemDefault()) }
    val library = remember(context) { PaperLibrary(MeanVault(context)) }
    var titles by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    val paperIds = remember(entries) { entries.map { it.paperId }.distinct() }
    LaunchedEffect(library, paperIds, paper.id, paper.revision) {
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
            editing -> editing = false
            detail != null -> { detail = null; runId = null; message = "" }
            else -> onBack()
        }
    }
    BackHandler(enabled = !editing, onBack = ::back)
    fun edit(task: TimeEntry?) {
        if (changing || saving) return
        if (editId != task?.id) {
            val original = task?.original.orEmpty()
            draft = TextFieldValue(original, TextRange(original.length))
        }
        if (task == null && editId != null) linked = paper
        editId = task?.id
        issue = ""
        editing = true
    }
    fun save(text: String) {
        if (saving || !editing) return
        saving = true
        val previous = editId
        val doc = linked
        scope.launch {
            try {
                val originalIds = MeanTime.entries.value.mapTo(mutableSetOf()) { it.id }
                val targetPaper = entries.firstOrNull { it.id == previous }?.paperId ?: doc.id
                val source = if (previous == null && doc.id != paper.id) {
                    withContext(Dispatchers.IO) { library.load(doc.id) } ?: run {
                        issue = "关联的文稿已不可用，请重新选择。"
                        return@launch
                    }
                } else doc
                val result = MeanTime.create(context, text, source, previous)
                    ?: "请写下明确的提醒或定时研究指令。"
                val created = MeanTime.entries.value.firstOrNull {
                    it.id !in originalIds && it.paperId == targetPaper && it.original == text.trim() && !it.aborted
                }
                if (created == null) issue = result else {
                    message = if (created.agent) "任务已保存，授权后才会执行。" else "提醒已保存。"
                    detail = created.id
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
            if (detail == null) overview.scrollToItem(0) else focusList.scrollToItem(0)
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
    LaunchedEffect(focusId) {
        try { MeanTime.restore(context) }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { failed = true }
        finally { loading = false }
    }
    LaunchedEffect(detail, runId) { if (detail != null) focusList.scrollToItem(0) }
    val selected = entries.firstOrNull { it.id == detail }
    val groups = remember(entries, today, zone) {
        entries.sortedWith(compareBy<TimeEntry> {
            when { it.aborted -> 4; it.done -> 3; it.paused -> 2; it.running -> 0; else -> 1 }
        }.thenBy { if (it.aborted || it.done) -it.at() else it.at() }).groupBy { it.section(today, zone) }
    }
    TaskSheet(editing, saving, issue, draft, editId, linked, paper, library,
        onChange = { if (draft.text != it.text) issue = ""; draft = it }, onLink = { linked = it }, onClose = ::back, onSave = ::save)
    CollectionPage(if (detail == null) "任务" else "任务详情", ::back, modifier = modifier,
        listState = list, compactTitle = detail != null,
        actions = { CollectionIcon(MiuixIcons.Symbol.Add, "新建任务") { edit(null) } }) {
        item(key = "time-top", contentType = "status") {
            if (message.isNotEmpty()) CollectionStatus(message)
            when {
                failed -> CollectionEmpty("暂时无法读取任务", "请重新检查已保存的任务。", "重试", ::refresh)
                loading && (detail != null && selected == null || entries.isEmpty()) -> CollectionStatus("正在读取任务…")
                detail != null && selected == null -> CollectionEmpty("未找到这项任务", "这项任务可能已被删除。", "返回任务", ::back)
                detail == null && entries.isEmpty() -> CollectionEmpty("还没有任务", "写下时间和要做的事，例如“明天早上八点半去取书”。", "新建任务") { edit(null) }
            }
        }
        if (detail == null) groups.forEach { (group, rows) ->
            item(key = "group-$group", contentType = "heading") {
                CollectionHeading(if (group == "今天") "今天  ${today.format(dayFormat)}" else group)
            }
            itemsIndexed(rows, key = { _, task -> task.id }, contentType = { _, _ -> "task" }) { index, task ->
                PreferenceGroupItem(index == 0, index == rows.lastIndex) {
                    TaskRow(task, titles[task.paperId].orEmpty(), today, zone) { detail = task.id; runId = null; message = "" }
                }
            }
        }
        if (selected != null) item(key = "detail-${selected.id}", contentType = "detail") {
            val task = selected
            var deleting by remember(task.id) { mutableStateOf(false) }
            TaskGroup {
                    Text(task.original, fontSize = 19.sp, fontWeight = FontWeight.Medium, color = colors.ink)
                    Line(listOf(if (task.agent) "研究" else "本地", task.status(),
                        if (task.timing.repeated) "重复" else "单次").joinToString(" · "), true)
                    titles[task.paperId]?.takeIf { it.isNotBlank() }?.let { Line("关联文稿 · $it", true) }
                    FlowRow {
                        if (!task.aborted) {
                            if ((!task.agent || task.approved) && !task.done) {
                                Action(if (task.paused) "恢复" else "暂停") { action { MeanTime.pause(context, task.id, !task.paused) } }
                            }
                            Action("改期") { edit(task) }
                        }
                        Action("打开原稿") { onOpenPaper(task.paperId) }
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
            val record = task.history.find { it.id == runId } ?: task.history.firstOrNull()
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
            }
            TaskGroup {
                    var showSnapshot by remember(task.id) { mutableStateOf(false) }
                    Action(if (showSnapshot) "收起快照" else "订约时的原文 · 版本 ${task.revision}") { showSnapshot = !showSnapshot }
                    if (showSnapshot) {
                        var source by remember(task.id) { mutableStateOf("正在读取…") }
                        LaunchedEffect(task.id) {
                            source = runCatching { MeanTime.readSnapshot(context, task) }.getOrNull()?.ifBlank { "当时是空白页。" } ?: "快照不可用。"
                        }
                        PagedText(source)
                    }
            }
            LibraryRow { Action("删除任务") { deleting = true } }
            if (deleting) CollectionConfirm("删除任务？", "将删除这项任务、执行记录和快照，原文稿会保留。",
                "确认删除", { deleting = false }) {
                deleting = false
                action {
                    MeanTime.remove(context, task.id)
                    detail = null
                    if (editId == task.id) { editId = null; draft = TextFieldValue() }
                    "已删除任务和快照。"
                }
            }
        }
        if (detail == null && entries.isNotEmpty()) item(key = "time-sync", contentType = "settings") {
            if (entries.any { it.due != null || it.running }) ReminderSettings(enabled, registration, ::refresh)
            else LibraryRow { Action("重新检查任务安排", ::refresh) }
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
            PaperChoice(option.label, option == source) { source = option }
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
