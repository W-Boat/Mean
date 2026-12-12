package io.github.mangi.eta.mean.library

import android.app.DatePickerDialog
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.mangi.eta.mean.Paper
import io.github.mangi.eta.ui.components.PreferenceGroupItem
import io.github.mangi.eta.ui.components.ScaffoldPage
import io.github.mangi.eta.ui.components.SettingsTextField
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun LibraryAction(label: String, active: Boolean = false, action: () -> Unit) {
    val colors = MiuixTheme.colorScheme
    Row(
        Modifier.heightIn(min = 48.dp).semantics { selected = active }
            .clickable(role = Role.Button, onClick = action).padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = if (active) colors.primary else colors.onSurface,
            fontSize = 15.sp, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal)
    }
}

@Composable
internal fun LibraryRow(content: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically, content = content)
}

@Composable
internal fun LibraryNote(label: String) {
    Text(label, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
        color = MiuixTheme.colorScheme.onSurface.copy(alpha = .75f), fontSize = 14.sp)
}

@Composable
internal fun LibraryField(label: String, value: String, onChange: (String) -> Unit) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
        SettingsTextField(label = label, value = value, inputTransformation = null, onChange = onChange)
    }
}

internal fun Long.timestamp(): String = Instant.ofEpochMilli(this).atZone(ZoneId.systemDefault())
    .format(DateTimeFormatter.ofPattern("MM-dd HH:mm"))

@Composable
internal fun LibraryScreen(
    library: PaperLibrary,
    current: Paper,
    onOpen: (Paper) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onPurge: (String) -> Unit = {},
    onImported: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var selected by remember { mutableStateOf<Paper?>(null) }
    var transfer by remember { mutableStateOf(false) }
    var export by remember { mutableStateOf<Publication?>(null) }
    var filter by remember { mutableStateOf(LibraryFilter()) }
    var expanded by remember { mutableStateOf(false) }
    var trash by remember { mutableStateOf(false) }
    var all by remember { mutableStateOf<List<Paper>>(emptyList()) }
    var results by remember { mutableStateOf<List<LibraryMatch>>(emptyList()) }
    var querying by remember { mutableStateOf(false) }
    var generation by remember { mutableStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var message by remember { mutableStateOf("") }
    var batch by remember { mutableStateOf<Set<String>?>(null) }
    var lastCurrent by remember { mutableStateOf<Paper?>(null) }
    fun publish(papers: List<Paper>, name: String = "") {
        if (papers.isEmpty()) {
            Toast.makeText(context, "还没有可以导出的章节", Toast.LENGTH_SHORT).show()
            return
        }
        export = Publication(papers, name)
    }
    fun publishBatch() {
        val map = all.associateBy { it.id }
        val rows = batch.orEmpty().mapNotNull { map[it] }
        val title = if (rows.size > 1) rows.map { it.book }.distinct().singleOrNull().orEmpty() else ""
        publish(rows, title)
    }
    fun update(action: () -> Paper?) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                val latest = withContext(Dispatchers.IO) { action() }
                generation++
                if (latest?.id == current.id) lastCurrent = latest
                selected = latest
                batch = null
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                Toast.makeText(context, "未能保存。请检查可用空间或重新打开文稿。", Toast.LENGTH_LONG).show()
            } finally { busy = false }
        }
    }
    fun back() {
        if (busy) return
        when {
            export != null -> export = null
            transfer -> transfer = false
            selected != null -> selected = null
            batch != null -> batch = null
            lastCurrent != null -> onOpen(requireNotNull(lastCurrent))
            else -> onBack()
        }
    }
    BackHandler { back() }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { runCatching { cleanPublicationCache(context) } }
    }
    LaunchedEffect(library, trash, generation) {
        loading = true
        results = emptyList()
        message = ""
        try {
            all = withContext(Dispatchers.IO) { library.list(trash) }
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) {
            all = emptyList()
            message = "无法读取文稿，已保留原始数据。"
        } finally { loading = false }
    }
    LaunchedEffect(all, filter, loading) {
        if (loading) return@LaunchedEffect
        val criteria = filter
        val local = all
        querying = true
        try {
            if (criteria.query.isNotEmpty()) delay(200)
            results = withContext(Dispatchers.IO) { library.lookup(local, criteria) }
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { message = "部分资料未能读取。请重试。" }
        finally { querying = false }
    }

    val subject = selected
    val publication = export
    if (publication != null) {
        PublicationScreen(publication, modifier) { export = null }
        return
    }
    if (transfer) {
        LibraryTransfer(library, modifier, { back() }, onExport = { publish(listOf(lastCurrent ?: current)) }) {
            generation++
            transfer = false
            selected = null
            trash = false
            filter = LibraryFilter()
            onImported()
        }
        return
    }
    if (subject != null) {
        PaperDetails(
            library = library, source = subject, rows = all, trash = trash, busy = busy,
            onBack = { back() }, onOpen = onOpen, onUpdate = ::update, modifier = modifier,
            onExport = { wholeBook ->
                if (wholeBook) publish(sameContinuity(subject, all).filter { it.lore == null }.sortedBy { it.chapter }, subject.book)
                else publish(listOf(subject))
            },
            onTrash = { purge ->
                if (!busy) {
                    busy = true
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) {
                                if (purge) library.purge(subject.id) else library.trash(subject.id, !trash)
                            }
                            if (purge) onPurge(subject.id)
                            selected = null
                            generation++
                            if (subject.id == current.id) onOpen(Paper())
                        } catch (cancel: CancellationException) { throw cancel }
                        catch (_: Exception) {
                            Toast.makeText(context, "文稿操作未完成", Toast.LENGTH_SHORT).show()
                        } finally { busy = false }
                    }
                }
            },
        )
        return
    }
    val books = remember(all) { all.map { it.book }.filter { it.isNotBlank() }.distinct() }
    val tags = remember(all) { all.flatMap { it.tags }.distinct() }
    val groups = remember(results, filter) {
        if (!filter.book.isNullOrBlank() && filter.query.isBlank()) {
            results.sortedWith(compareBy<LibraryMatch> { it.paper.chapter }.thenBy { it.paper.branch })
                .groupBy { it.paper.lore ?: it.paper.tags.firstOrNull { tag -> tag.startsWith("卷：") } ?: "章节" }
        } else if (filter.query.isNotBlank()) mapOf("匹配 ${results.size} 篇" to results)
        else results.groupBy { it.paper.localDay().format(DateTimeFormatter.ofPattern("yyyy 年 M 月 d 日")) }
    }
    ScaffoldPage(
        title = if (trash) "回收站" else filter.book?.takeIf { it.isNotBlank() } ?: "纸页",
        onBack = ::back, modifier = modifier.imePadding(), compactTitle = true,
        actions = {
            if (batch != null) {
                if (!batch.isNullOrEmpty()) LibraryAction("导出 ${batch.orEmpty().size}", true) { publishBatch() }
                LibraryAction("取消") { batch = null }
            } else {
                if (!trash) LibraryAction("多选") { batch = emptySet() }
                LibraryAction("存取") { transfer = true }
            }
        },
    ) {
        item {
            LibraryField(if (filter.approximate) "按关联词找回想法" else "查找文字、书名、标签或资料", filter.query) {
                filter = filter.copy(query = it)
            }
            LibraryRow {
                LibraryAction("筛选", expanded) { expanded = !expanded }
                LibraryAction("相关想法", filter.approximate) { filter = filter.copy(approximate = !filter.approximate) }
                LibraryAction("收藏", filter.favorite) { filter = filter.copy(favorite = !filter.favorite) }
                LibraryAction("回收站", trash) { trash = !trash; batch = null; filter = LibraryFilter() }
                if (filter != LibraryFilter()) LibraryAction("重置") { filter = LibraryFilter() }
            }
            if (expanded) {
                LibraryRow {
                    Source.entries.forEach { src ->
                        LibraryAction(src.label, filter.source == src) { filter = filter.copy(source = src) }
                    }
                }
                LibraryRow {
                    val month = filter.month ?: YearMonth.now()
                    LibraryAction("上月") { filter = filter.copy(month = month.minusMonths(1), day = null) }
                    LibraryAction(filter.day?.toString() ?: filter.month?.toString() ?: "选一天", filter.day != null) {
                        val initial = filter.day ?: filter.month?.atDay(1) ?: LocalDate.now()
                        DatePickerDialog(context, { _, y, m, d ->
                            val day = LocalDate.of(y, m + 1, d)
                            filter = filter.copy(day = day, month = YearMonth.from(day))
                        }, initial.year, initial.monthValue - 1, initial.dayOfMonth).show()
                    }
                    LibraryAction("下月") { filter = filter.copy(month = month.plusMonths(1), day = null) }
                    LibraryAction("当月") { filter = filter.copy(month = month, day = null) }
                    LibraryAction("不限日期") { filter = filter.copy(month = null, day = null) }
                }
            }
            if (expanded || books.isNotEmpty()) LibraryRow {
                LibraryAction("所有作品", filter.book == null) { filter = filter.copy(book = null) }
                LibraryAction("未归书", filter.book == "") { filter = filter.copy(book = "") }
                books.forEach { book -> LibraryAction(book, filter.book == book) { filter = filter.copy(book = book) } }
            }
            if (expanded && tags.isNotEmpty()) LibraryRow {
                tags.forEach { tag -> LibraryAction(tag, filter.tag == tag) {
                    filter = filter.copy(tag = if (tag == filter.tag) null else tag)
                } }
            }
            if (batch != null) {
                var destination by remember { mutableStateOf("") }
                val ids = batch.orEmpty()
                LibraryRow {
                    LibraryAction("全选结果") {
                        batch = ids + groups.values.flatten().map { it.paper.id }
                    }
                    if (ids.isNotEmpty()) {
                        LibraryAction("清空") { batch = emptySet() }
                        LibraryAction("排序与导出 · ${ids.size}", true) { publishBatch() }
                    }
                }
                if (ids.isNotEmpty()) LibraryField("目标书名或新增标签", destination) { destination = it.trimStart() }
                LibraryRow {
                    fun group(transform: (Paper) -> Paper) = update {
                        var changed: Paper? = null
                        ids.forEach { id -> library.load(id)?.let { original ->
                            val saved = library.save(transform(original))
                            if (saved.id == current.id) changed = saved
                        } }
                        changed
                    }
                    if (destination.isNotBlank() && ids.isNotEmpty()) {
                        val value = destination.trim()
                        LibraryAction("归到书中") { group { it.copy(book = value) } }
                        LibraryAction("加标签") { group { it.copy(tags = (it.tags + value).distinct()) } }
                    }
                    if (ids.isNotEmpty()) LibraryAction("收藏所选") { group { it.copy(favorite = true) } }
                }
            }
            when {
                message.isNotBlank() -> LibraryNote(message)
                busy || loading -> LibraryNote("正在整理纸页…")
                querying -> LibraryNote("正在查找…")
                results.isEmpty() -> LibraryNote(if (filter != LibraryFilter()) "没有匹配的纸页。" else if (trash) "回收站为空。" else "写下第一句话后，就能在这里找到它。")
            }
        }
        groups.forEach { (day, papers) ->
            item { LibraryNote(day) }
            items(papers, key = { it.paper.id }) { match ->
                val paper = match.paper
                PreferenceGroupItem(match == papers.first(), match == papers.last()) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).clickable {
                            val ids = batch
                            if (ids != null) batch = if (paper.id in ids) ids - paper.id else ids + paper.id
                            else if (trash) selected = paper else onOpen(paper)
                        }.padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(paper.label(), fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (match.snippet.isNotBlank() && match.snippet != paper.label()) Text(
                                match.snippet, fontSize = 14.sp, color = MiuixTheme.colorScheme.onSurface.copy(alpha = .75f),
                                maxLines = 2, overflow = TextOverflow.Ellipsis,
                            )
                            Text(listOfNotNull(if (paper.favorite) "★" else null, paper.updatedAt.timestamp(),
                                paper.book.takeIf { it.isNotBlank() }, paper.branch.takeIf { it.isNotBlank() },
                                "${paper.text.length} 字").joinToString(" · "), fontSize = 12.sp)
                        }
                        if (batch != null) {
                            val ids = batch.orEmpty()
                            LibraryAction(if (paper.id in ids) "已选" else "选择", paper.id in ids) {
                                batch = if (paper.id in ids) ids - paper.id else ids + paper.id
                            }
                        } else LibraryAction("详情") { selected = paper }
                    }
                }
            }
        }
    }
}
