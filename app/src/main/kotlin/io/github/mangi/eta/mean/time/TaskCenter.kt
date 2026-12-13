package io.github.mangi.eta.mean.time

import android.Manifest
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.mangi.eta.mean.MeanVault
import io.github.mangi.eta.mean.Paper
import io.github.mangi.eta.mean.library.CollectionBar
import io.github.mangi.eta.mean.library.CollectionIcon
import io.github.mangi.eta.mean.library.PaperLibrary
import io.github.mangi.eta.mean.library.label
import io.github.mangi.eta.mean.shell.Ink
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

private val dayFormat = DateTimeFormatter.ofPattern("M 月 d 日")
private val longFormat = DateTimeFormatter.ofPattern("yyyy 年 M 月 d 日")
private val timeFormat = DateTimeFormatter.ofPattern("HH:mm")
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
private fun DateHeading(group: String, today: LocalDate) {
    val colors = Ink.current
    val subdued = group in setOf("已完成", "已改期", "已结束", "已暂停")
    Row(Modifier.fillMaxWidth().padding(top = 22.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(group, modifier = Modifier.weight(1f).semantics { heading() },
            fontWeight = if (subdued) FontWeight.Medium else FontWeight.SemiBold,
            fontSize = when { subdued -> 13.sp; group == "今天" -> 24.sp; else -> 21.sp },
            color = if (subdued) colors.muted else colors.ink)
        if (group == "今天") Text(today.format(dayFormat), fontSize = 14.sp, color = colors.muted)
    }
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
        .heightIn(min = 90.dp).padding(vertical = 17.dp), verticalAlignment = Alignment.Top) {
        Box(Modifier.padding(top = 3.dp, start = 2.dp).size(18.dp).then(
            if (completed) Modifier.background(colors.accent, CircleShape)
            else Modifier.border(1.4.dp, colors.ink.copy(alpha = .44f), CircleShape)), contentAlignment = Alignment.Center) {
            if (completed) Icon(painter = rememberSymbolPainter(MiuixIcons.Symbol.Ok), contentDescription = "已完成",
                tint = colors.paper, modifier = Modifier.size(15.dp))
        }
        Spacer(Modifier.width(17.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(task.words.ifBlank { task.original }, color = if (task.done || task.aborted) colors.muted else colors.ink,
                fontSize = 16.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val day = if (task.done || task.aborted || task.paused) stamp.toLocalDate().relative(today) else null
            Text(listOfNotNull(day, secondary, if (task.timing.repeated && !task.aborted) "重复" else null).joinToString(" · "),
                color = colors.muted, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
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
        Text(title, modifier = Modifier.padding(start = 15.dp, end = 12.dp), fontSize = 16.sp,
            color = colors.ink, fontWeight = FontWeight.Medium)
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
            Text(value, fontSize = 14.sp, color = colors.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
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
        items(choices.orEmpty(), key = { it.id }) { doc ->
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
private fun TaskSheet(show: Boolean, saving: Boolean, issue: String, draft: String, editId: String?,
                      linked: Paper, paper: Paper, library: PaperLibrary, onChange: (String) -> Unit,
                      onLink: (Paper) -> Unit, onClose: () -> Unit, onSave: (String) -> Unit) {
    var choosing by remember(show, editId) { mutableStateOf(false) }
    val context = LocalContext.current
    val requester = remember { FocusRequester() }
    val colors = Ink.current
    val dismiss: () -> Unit = { if (choosing) choosing = false else if (!saving) onClose() }
    GlassBottomSheet(show = show, backdrop = null, progressiveBlur = false,
        onDismissRequest = dismiss) { padding ->
        if (!show) return@GlassBottomSheet
        val focus = LocalFocusManager.current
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
            BasicTextField(value = draft, onValueChange = { onChange(it.replace('\n', ' ').replace('\r', ' ').take(2048)) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 65.dp).focusRequester(requester)
                    .semantics { contentDescription = "时间和要做的事" }, enabled = !saving,
                textStyle = TextStyle(color = colors.ink, fontFamily = FontFamily.Serif, fontSize = 18.sp, lineHeight = 30.sp),
                cursorBrush = SolidColor(colors.ink), maxLines = 4, decorationBox = { inner ->
                    Box(Modifier.padding(vertical = 12.dp), contentAlignment = Alignment.CenterStart) {
                        if (draft.isEmpty()) Text("明天早上八点半去取书", color = colors.muted,
                            style = TextStyle(fontFamily = FontFamily.Serif, fontSize = 18.sp))
                        inner()
                    }
                })
            LaunchedEffect(Unit) { if (!saving) requester.requestFocus() }
            Spacer(Modifier.fillMaxWidth().height(1.dp).background(colors.line))
            Spacer(Modifier.height(9.dp))
            TaskField(MiuixIcons.Symbol.Alarm, if (plan?.agent == true) "执行时间" else "提醒时间", whenLabel) {
                if (saving) return@TaskField
                if (plan != null && (plan.agent || plan.timing.repeated || moment?.zone != now.zone || "提醒我" !in text)) {
                    requester.requestFocus()
                } else {
                    focus.clearFocus()
                    val initial = moment ?: ZonedDateTime.now().plusDays(1).withHour(8).withMinute(30)
                    DatePickerDialog(context, { _, year, month, day ->
                        TimePickerDialog(context, { _, hour, minute ->
                            val chosen = LocalDate.of(year, month + 1, day).atTime(hour, minute)
                            val prefix = chosen.format(DateTimeFormatter.ofPattern("yyyy年M月d日 HH:mm"))
                            val words = text.substringAfter("提醒我", text).trim()
                            onChange("$prefix 提醒我$words")
                        }, initial.hour, initial.minute, true).show()
                    }, initial.year, initial.monthValue - 1, initial.dayOfMonth).show()
                }
            }
            if (editId == null) TaskField(MiuixIcons.Symbol.Document, "关联文稿", linked.label()) {
                if (!saving) { focus.clearFocus(); choosing = true }
            } else TaskField(MiuixIcons.Symbol.Document, "关联文稿", "保留订约时的快照")
            if (issue.isNotBlank()) Line(issue, true)
            else if (parsed is TimeIntent.Clarify) Line(parsed.message, true)
            else if (plan?.agent == true) Line("保存后还需授权模型和资料范围，确认前不会执行。", true)
            else if (plan?.timing?.repeated == true) Line("在上方文字里修改重复规则和时间。", true)
            val canSave = !saving && draft.isNotBlank() && !text.endsWith("提醒我")
            Box(Modifier.fillMaxWidth().padding(top = 18.dp).heightIn(min = 48.dp).clip(CircleShape)
                .background(if (canSave) colors.ink else colors.field)
                .clickable(enabled = canSave, role = Role.Button) { focus.clearFocus(); onSave(text) }
                .padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                Text(when { saving -> "正在保存…"; editId != null -> "保存改动"; plan?.agent == true -> "保存任务"; else -> "保存提醒" },
                    color = if (canSave) colors.paper else colors.muted, fontWeight = FontWeight.Medium, fontSize = 15.sp)
            }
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
    var editId by remember(focusId) { mutableStateOf<String?>(null) }
    var editing by remember(focusId) { mutableStateOf(false) }
    var draft by remember(focusId) { mutableStateOf("") }
    var linked by remember(paper.id, focusId) { mutableStateOf(paper) }
    var saving by remember { mutableStateOf(false) }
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
            saving -> Unit
            editing -> editing = false
            detail != null -> { detail = null; runId = null; message = "" }
            else -> onBack()
        }
    }
    BackHandler(enabled = !editing, onBack = ::back)
    fun edit(task: TimeEntry?) {
        if (editId != task?.id) draft = task?.original.orEmpty()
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
                    message = result
                    detail = created.id
                    runId = null
                    draft = ""
                    linked = paper
                    editId = null
                    editing = false
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { issue = "暂时无法确认任务状态，请返回任务列表核对。" }
            finally { saving = false }
        }
    }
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
    LifecycleResumeEffect(context) {
        enabled = MeanNotice.available(context)
        today = LocalDate.now()
        zone = ZoneId.systemDefault()
        onPauseOrDispose { }
    }
    LaunchedEffect(focusId) {
        runCatching { MeanTime.restore(context) }.onFailure { message = "暂时无法读取任务。" }
        list.scrollToItem(0)
    }
    LaunchedEffect(detail, runId) { if (detail != null) focusList.scrollToItem(0) }
    val selected = entries.firstOrNull { it.id == detail }
    val groups = remember(entries, today, zone) {
        entries.sortedWith(compareBy<TimeEntry> {
            when { it.aborted -> 4; it.done -> 3; it.paused -> 2; it.running -> 0; else -> 1 }
        }.thenBy { if (it.aborted || it.done) -it.at() else it.at() }).groupBy { it.section(today, zone) }
    }
    TaskSheet(editing, saving, issue, draft, editId, linked, paper, library,
        onChange = { draft = it; issue = "" }, onLink = { linked = it }, onClose = ::back, onSave = ::save)
    Column(modifier.fillMaxSize().background(colors.paper)) {
      CollectionBar(if (detail == null) "任务" else "任务详情", ::back) {
          CollectionIcon(MiuixIcons.Symbol.Add, "新建任务") { edit(null) }
      }
      LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f).padding(horizontal = 24.dp), state = list,
        contentPadding = PaddingValues(bottom = 28.dp)) {
        item(key = "time-top") {
            Column {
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
                if (detail != null && selected == null) Line("未找到这项任务。", true)
                if (detail == null && entries.isEmpty()) {
                    DateHeading("今天", today)
                    Line("还没有任务。点右上角的加号，写下时间和要做的事。", true)
                }
            }
        }
        if (detail == null) groups.forEach { (group, rows) ->
            item(key = "group-$group") { DateHeading(group, today) }
            itemsIndexed(rows, key = { _, task -> task.id }) { index, task ->
                TaskRow(task, titles[task.paperId].orEmpty(), today, zone) { detail = task.id; runId = null; message = "" }
                if (index != rows.lastIndex) Spacer(Modifier.fillMaxWidth().padding(start = 37.dp).height(1.dp).background(colors.line))
            }
        }
        if (selected != null) item(key = selected.id) {
            val task = selected
            var deleting by remember(task.id) { mutableStateOf(false) }
            Column(modifier = Modifier.fillMaxWidth().padding(top = 18.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(task.original, fontSize = 19.sp, fontWeight = FontWeight.Medium, color = colors.ink)
                    Line(listOf(if (task.agent) "研究" else "本地", task.status(),
                        if (task.timing.repeated) "重复" else "单次").joinToString(" · "), true)
                    titles[task.paperId]?.takeIf { it.isNotBlank() }?.let { Line("关联文稿 · $it", true) }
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
                            Action("改期") { edit(task) }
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
        item(key = "time-sync") {
            Box(Modifier.fillMaxWidth().padding(top = 22.dp), contentAlignment = Alignment.Center) {
                Action("重新检查提醒权限与安排") { refresh() }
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
