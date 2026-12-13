package io.github.mangi.eta.mean.library

import android.app.DatePickerDialog
import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.mangi.eta.mean.Paper
import io.github.mangi.eta.mean.files.Attachment
import io.github.mangi.eta.mean.shell.Ink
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
import kotlinx.serialization.decodeFromString
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassBottomSheet
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import top.yukonga.miuix.kmp.icon.symbol.Bookmark
import top.yukonga.miuix.kmp.icon.symbol.More
import top.yukonga.miuix.kmp.icon.symbol.Search
import top.yukonga.miuix.kmp.icon.symbol.SearchBoxClear
import top.yukonga.miuix.kmp.icon.symbol.Sort1
import top.yukonga.miuix.kmp.symbol.VariableSymbol
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun CollectionIcon(symbol: VariableSymbol, label: String, tint: Color = Ink.current.ink, onClick: () -> Unit) {
    Box(Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center) {
        Icon(painter = rememberSymbolPainter(symbol), contentDescription = label, modifier = Modifier.size(24.dp), tint = tint)
    }
}

@Composable
internal fun CollectionBar(title: String, back: () -> Unit, action: @Composable () -> Unit) {
    Box(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.align(Alignment.CenterStart)) { CollectionIcon(MiuixIcons.Symbol.ChevronBackward, "返回", onClick = back) }
        Text(title, modifier = Modifier.padding(horizontal = 66.dp).semantics { heading() },
            fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = Ink.current.ink,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        Box(Modifier.align(Alignment.CenterEnd)) { action() }
    }
}

@Composable
private fun LibrarySearch(filter: LibraryFilter, expanded: Boolean, toggle: () -> Unit, change: (String) -> Unit) {
    val colors = Ink.current
    val focus = LocalFocusManager.current
    val prompt = if (filter.approximate) "查找相关想法" else "搜索文稿"
    val filtered = filter.copy(query = "") != LibraryFilter()
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)
        .background(colors.field, RoundedCornerShape(16.dp)).padding(start = 14.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(painter = rememberSymbolPainter(MiuixIcons.Symbol.Search), contentDescription = null,
            modifier = Modifier.size(20.dp), tint = colors.muted)
        BasicTextField(value = filter.query, onValueChange = change,
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).semantics { contentDescription = prompt },
            singleLine = true, textStyle = TextStyle(fontSize = 16.sp, color = colors.ink),
            cursorBrush = SolidColor(colors.accent), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
            decorationBox = { inner ->
                Box(Modifier.padding(start = 9.dp), contentAlignment = Alignment.CenterStart) {
                    if (filter.query.isEmpty()) Text(prompt, fontSize = 15.sp, color = colors.muted,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    inner()
                }
            })
        if (filter.query.isNotEmpty()) CollectionIcon(MiuixIcons.Symbol.SearchBoxClear, "清空搜索", colors.muted) { change("") }
        Box {
            CollectionIcon(MiuixIcons.Symbol.Sort1, when {
                expanded -> "收起筛选"
                filtered -> "修改已选筛选条件"
                else -> "筛选文稿"
            }, if (expanded || filtered) colors.accent else colors.muted) { focus.clearFocus(); toggle() }
            if (filtered) Spacer(Modifier.align(Alignment.TopEnd).padding(top = 10.dp, end = 9.dp)
                .size(6.dp).background(colors.accent, CircleShape))
        }
    }
}

private val clock = DateTimeFormatter.ofPattern("HH:mm")
private val monthDay = DateTimeFormatter.ofPattern("M 月 d 日")
private val fullDay = DateTimeFormatter.ofPattern("yyyy 年 M 月 d 日")
private val localImage = Regex("!\\[([^\\]\\n]*)]\\(mean://[a-f0-9-]{36}\\)")

// Match only authenticated metadata belonging to this paper. Document URLs are never opened.
private fun LibraryStorage.covers(): Map<String, String> = buildMap {
    for (key in this@covers.keys("files/").sorted()) {
        if (!key.endsWith("/meta")) continue
        val file = runCatching { libraryJson.decodeFromString<Attachment>(read(key).orEmpty()) }.getOrNull() ?: continue
        if (file.vision && !file.busy && file.root + "meta" == key && file.paperId.matches(PAPER_ID) && file.id.matches(PAPER_ID)) {
            putIfAbsent(file.paperId, file.root + "raw")
        }
    }
}

private fun LibraryStorage.cover(key: String): ImageBitmap? {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true; inSampleSize = 1 }
    openStream(key).use { BitmapFactory.decodeStream(it, null, options) }
    val edge = maxOf(options.outHeight, options.outWidth)
    if (edge !in 1..65_535) return null
    while (edge / options.inSampleSize > 384) options.inSampleSize *= 2
    options.inJustDecodeBounds = false
    return openStream(key).use { BitmapFactory.decodeStream(it, null, options) }?.asImageBitmap()
}

private fun LibraryMatch.preview(title: String): String {
    val clean = snippet.trimStart('#', ' ')
    val normalized = if (clean.startsWith("$title ") || clean == title) clean.removePrefix(title).trim() else clean
    if (normalized.isNotBlank() && !title.startsWith(normalized)) return normalized
    if (paper.text.isNotBlank()) return ""
    return paper.replies.asReversed().firstNotNullOfOrNull { reply ->
        reply.question.takeIf { it.isNotBlank() && it != title } ?: reply.text.takeIf { it.isNotBlank() }
    }.orEmpty().take(106).trim()
}

@Composable
private fun PaperListItem(match: LibraryMatch, groupedByDay: Boolean, checked: Boolean?, storage: LibraryStorage, cover: String?,
                          open: () -> Unit, details: () -> Unit) {
    val colors = Ink.current
    val paper = match.paper
    val title = remember(match) { localImage.replace(paper.label()) { it.groupValues[1] }.ifBlank { "图片" } }
    val preview = remember(match) { localImage.replace(match.preview(paper.label()), "").trim() }
    var bitmap by remember(cover) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(cover) {
        if (cover != null) bitmap = withContext(Dispatchers.IO) { runCatching { storage.cover(cover) }.getOrNull() }
    }
    val meta = remember(match, groupedByDay) {
        listOfNotNull(if (groupedByDay) Instant.ofEpochMilli(paper.updatedAt).atZone(ZoneId.systemDefault()).format(clock)
            else paper.updatedAt.timestamp(), paper.book.takeIf { it.isNotBlank() }, paper.branch.takeIf { it.isNotBlank() },
            if (paper.text.isBlank() && paper.replies.isNotEmpty()) "仅有讨论" else null).joinToString("    ")
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).semantics { if (checked != null) selected = checked }
            .combinedClickable(role = Role.Button, onClick = open, onLongClickLabel = "查看文稿详情",
                onLongClick = if (checked == null) details else null)
            .heightIn(min = 56.dp).padding(vertical = 18.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
          Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(title, modifier = Modifier.weight(1f), fontSize = 19.sp, color = colors.ink,
                    style = TextStyle(fontFamily = FontFamily.Serif), fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (paper.favorite) Icon(painter = rememberSymbolPainter(MiuixIcons.Symbol.Bookmark), contentDescription = "已收藏",
                    modifier = Modifier.size(20.dp), tint = colors.accent)
            }
            if (preview.isNotBlank() && preview != title) Text(preview, fontSize = 15.sp, color = colors.muted,
                style = TextStyle(lineHeight = 24.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (meta.isNotBlank()) Text(meta, color = colors.muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
          }
          if (checked == null) bitmap?.let { image ->
              Image(image, contentDescription = "文稿图片", contentScale = ContentScale.Crop,
                  modifier = Modifier.size(68.dp, 70.dp).clip(RoundedCornerShape(9.dp)))
          }
        }
        if (checked != null) LibraryAction(if (checked) "已选" else "选择", checked, open)
    }
}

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
    var menu by remember { mutableStateOf(false) }
    var chooseDetails by remember { mutableStateOf(false) }
    val list = rememberLazyListState()
    var trash by remember { mutableStateOf(false) }
    var all by remember { mutableStateOf<List<Paper>>(emptyList()) }
    var covers by remember(library) { mutableStateOf<Map<String, String>>(emptyMap()) }
    var results by remember { mutableStateOf<List<LibraryMatch>>(emptyList()) }
    var querying by remember { mutableStateOf(false) }
    var generation by remember { mutableStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var message by remember { mutableStateOf("") }
    var batch by remember { mutableStateOf<Set<String>?>(null) }
    var destination by remember(batch != null) { mutableStateOf("") }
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
            menu -> menu = false
            expanded -> expanded = false
            batch != null -> batch = null
            chooseDetails -> chooseDetails = false
            trash -> { trash = false; filter = LibraryFilter() }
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
    LaunchedEffect(library, generation) {
        covers = withContext(Dispatchers.IO) { runCatching { library.vault.covers() }.getOrDefault(emptyMap()) }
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

    LaunchedEffect(filter, trash) { list.scrollToItem(0) }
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
    val today = LocalDate.now()
    val groups = remember(results, filter, today) {
        if (!filter.book.isNullOrBlank() && filter.query.isBlank()) {
            results.sortedWith(compareBy<LibraryMatch> { it.paper.chapter }.thenBy { it.paper.branch })
                .groupBy { it.paper.lore ?: it.paper.tags.firstOrNull { tag -> tag.startsWith("卷：") } ?: "章节" }
        } else if (filter.query.isNotBlank()) mapOf("匹配 ${results.size} 篇" to results)
        else results.groupBy {
            val day = it.paper.localDay()
            when (day) {
                today -> "今天"
                today.minusDays(1) -> "昨天"
                else -> day.format(if (day.year == today.year) monthDay else fullDay)
            }
        }
    }
    val colors = Ink.current
    val focus = LocalFocusManager.current
    GlassBottomSheet(show = menu, backdrop = null, progressiveBlur = false, title = "文稿管理",
        onDismissRequest = { menu = false }) { padding ->
        if (menu) Column(Modifier.fillMaxWidth().padding(padding).navigationBarsPadding().verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 12.dp)) {
            if (!trash) {
                LibraryAction("多选与导出") { menu = false; batch = emptySet(); scope.launch { list.scrollToItem(0) } }
                LibraryAction("查看文稿详情") { menu = false; chooseDetails = true }
            }
            LibraryAction("导入与备份") { menu = false; transfer = true }
            LibraryAction(if (trash) "返回文稿" else "回收站") {
                menu = false; trash = !trash; batch = null; expanded = false; filter = LibraryFilter()
            }
        }
    }
    Box(modifier.fillMaxSize().background(colors.paper), contentAlignment = Alignment.TopCenter) {
      Column(Modifier.widthIn(max = 760.dp).fillMaxSize()) {
        CollectionBar(when {
            batch != null -> "已选 ${batch.orEmpty().size} 篇"
            chooseDetails -> "选择文稿查看详情"
            trash -> "回收站"
            else -> filter.book?.takeIf { it.isNotBlank() } ?: "文稿"
        }, ::back) {
            if (!batch.isNullOrEmpty()) LibraryAction("导出", true) { publishBatch() }
            else if (batch != null || chooseDetails) LibraryAction("取消") { batch = null; chooseDetails = false }
            else CollectionIcon(MiuixIcons.Symbol.More, "文稿管理") { focus.clearFocus(); menu = true }
        }
        LibrarySearch(filter, expanded, { expanded = !expanded; scope.launch { list.scrollToItem(0) } }) {
            filter = filter.copy(query = it)
        }
        LazyColumn(Modifier.fillMaxWidth().weight(1f), state = list, contentPadding = PaddingValues(bottom = 32.dp)) {
          item(key = "library-controls") {
            androidx.compose.animation.AnimatedVisibility(visible = expanded) {
              Column {
              LibraryRow {
                LibraryAction("相关想法", filter.approximate) { filter = filter.copy(approximate = !filter.approximate) }
                LibraryAction("收藏", filter.favorite) { filter = filter.copy(favorite = !filter.favorite) }
                if (filter != LibraryFilter()) LibraryAction("重置") { filter = LibraryFilter() }
              }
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
              LibraryRow {
                LibraryAction("所有作品", filter.book == null) { filter = filter.copy(book = null) }
                LibraryAction("未归书", filter.book == "") { filter = filter.copy(book = "") }
                books.forEach { book -> LibraryAction(book, filter.book == book) { filter = filter.copy(book = book) } }
            }
              if (tags.isNotEmpty()) LibraryRow {
                tags.forEach { tag -> LibraryAction(tag, filter.tag == tag) {
                    filter = filter.copy(tag = if (tag == filter.tag) null else tag)
                } }
              }
              }
            }
            if (batch != null) {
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
                busy || loading -> LibraryNote("正在整理文稿…")
                querying -> LibraryNote("正在查找…")
                results.isEmpty() -> LibraryNote(if (filter != LibraryFilter()) "没有匹配的文稿。" else if (trash) "回收站为空。" else "写下第一句话后，就能在这里找到它。")
            }
        }
        groups.forEach { (day, papers) ->
            item(key = "day-$day") {
                Text(day, modifier = Modifier.padding(start = 24.dp, top = 20.dp).semantics { heading() },
                    fontWeight = FontWeight.Medium, color = colors.muted, fontSize = 13.sp)
            }
            items(papers, key = { "paper-${it.paper.id}" }) { match ->
                val paper = match.paper
                PaperListItem(match, filter.query.isBlank() && filter.book.isNullOrBlank(), batch?.contains(paper.id),
                    storage = library.vault, cover = covers[paper.id],
                    open = {
                        val ids = batch
                        if (ids != null) batch = if (paper.id in ids) ids - paper.id else ids + paper.id
                        else if (trash || chooseDetails) { chooseDetails = false; selected = paper } else onOpen(paper)
                    }, details = { chooseDetails = false; selected = paper })
                if (paper.id != papers.last().paper.id) {
                    Spacer(Modifier.fillMaxWidth().padding(horizontal = 24.dp).height(1.dp).background(colors.line))
                }
            }
        }
        }
      }
    }
}
