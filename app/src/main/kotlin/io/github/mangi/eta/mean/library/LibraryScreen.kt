package io.github.mangi.eta.mean.library

import android.app.DatePickerDialog
import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import io.github.mangi.eta.mean.Paper
import io.github.mangi.eta.mean.files.Attachment
import io.github.mangi.eta.mean.shell.Ink
import io.github.mangi.eta.mean.shell.Chevron
import io.github.mangi.eta.mean.shell.PaperChoice
import io.github.mangi.eta.mean.shell.settingsBackground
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
import kotlinx.serialization.decodeFromString
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassBottomSheet
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Bookmark
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import top.yukonga.miuix.kmp.icon.symbol.Ok
import top.yukonga.miuix.kmp.icon.symbol.More
import top.yukonga.miuix.kmp.icon.symbol.Search
import top.yukonga.miuix.kmp.icon.symbol.SearchBoxClear
import top.yukonga.miuix.kmp.icon.symbol.Sort1
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.symbol.VariableSymbol
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun CollectionPage(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier,
    listState: LazyListState = rememberLazyListState(),
    compactTitle: Boolean = false,
    actions: @Composable RowScope.() -> Unit = {},
    content: LazyListScope.() -> Unit,
) {
    val surface = settingsBackground()
    val base = MiuixTheme.colorScheme
    val indication = LocalIndication.current
    val scheme = remember(base, surface) { base.copy(surface = surface, background = surface) }
    BoxWithConstraints(modifier.background(surface)) {
        val compact = compactTitle || maxHeight < 480.dp
        MiuixTheme(colors = scheme) {
            CompositionLocalProvider(LocalIndication provides indication) {
                ScaffoldPage(title, onBack, listState = listState, compactTitle = compact, actions = actions,
                    navigationIcon = { CollectionIcon(MiuixIcons.Symbol.ChevronBackward, "返回", onClick = onBack) },
                    content = content)
            }
        }
    }
}

@Composable
internal fun CollectionIcon(symbol: VariableSymbol, label: String, tint: Color = Ink.current.accent, onClick: () -> Unit) {
    Box(Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center) {
        Icon(painter = rememberSymbolPainter(symbol), contentDescription = label, modifier = Modifier.size(24.dp), tint = tint)
    }
}

@Composable
internal fun CollectionHeading(title: String) {
    Text(title, modifier = Modifier.padding(start = 28.dp, end = 28.dp, top = 10.dp, bottom = 8.dp).semantics { heading() },
        fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Ink.current.muted)
}

@Composable
internal fun CollectionLink(title: String, description: String = "", onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick)
        .heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, fontSize = 16.sp, fontWeight = FontWeight.Medium, color = Ink.current.accent)
            if (description.isNotBlank()) Text(description, fontSize = 14.sp, color = Ink.current.muted)
        }
        Chevron()
    }
}

@Composable
internal fun CollectionEmpty(title: String, detail: String, button: String, onClick: () -> Unit) {
    PreferenceGroupItem(true, true, Modifier.padding(top = 12.dp)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, modifier = Modifier.semantics { heading() }, color = Ink.current.accent,
                fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
            if (detail.isNotBlank()) Text(detail, color = Ink.current.muted, fontSize = 15.sp, style = TextStyle(lineHeight = 23.sp))
            LibraryAction(button, true, onClick)
        }
    }
}

@Composable
internal fun CollectionConfirm(title: String, message: String, confirm: String, dismiss: () -> Unit, proceed: () -> Unit) {
    Dialog(onDismissRequest = dismiss) {
        Column(Modifier.fillMaxWidth().background(Ink.current.sheet, RoundedCornerShape(24.dp))
            .verticalScroll(rememberScrollState()).padding(vertical = 16.dp)) {
            Text(title, modifier = Modifier.padding(horizontal = 20.dp).semantics { heading() },
                color = Ink.current.accent, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
            LibraryNote(message)
            LibraryRow {
                LibraryAction("取消", action = dismiss)
                LibraryAction(confirm, true, proceed)
            }
        }
    }
}

@Composable
private fun LibrarySearch(filter: LibraryFilter, trash: Boolean, toggle: () -> Unit, change: (String) -> Unit) {
    val colors = Ink.current
    val focus = LocalFocusManager.current
    val prompt = when {
        filter.approximate -> "查找相关想法"
        trash -> "搜索回收站"
        else -> "搜索文稿"
    }
    val filtered = filter.copy(query = "") != LibraryFilter()
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)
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
            CollectionIcon(MiuixIcons.Symbol.Sort1, if (filtered) "修改已选筛选条件" else "筛选文稿") { focus.clearFocus(); toggle() }
            if (filtered) Spacer(Modifier.align(Alignment.TopEnd).padding(top = 10.dp, end = 9.dp)
                .size(6.dp).background(colors.accent, CircleShape))
        }
    }
}

private val clock = DateTimeFormatter.ofPattern("HH:mm")
private val monthDay = DateTimeFormatter.ofPattern("M 月 d 日")
private val fullDay = DateTimeFormatter.ofPattern("yyyy 年 M 月 d 日")
private val yearMonth = DateTimeFormatter.ofPattern("yyyy 年 M 月")
private val shortTimestamp = DateTimeFormatter.ofPattern("MM-dd HH:mm")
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
private fun PaperListItem(match: LibraryMatch, groupedByDay: Boolean, selection: () -> Boolean?, storage: LibraryStorage, cover: String?,
                          open: () -> Unit, details: () -> Unit) {
    val colors = Ink.current
    val checked = selection()
    val paper = match.paper
    val title = remember(match) { localImage.replace(paper.label()) { it.groupValues[1] }.ifBlank { "图片" } }
    val preview = remember(match) { localImage.replace(match.preview(paper.label()), "").trim() }
    var bitmap by remember(cover) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(cover) {
        if (cover != null) bitmap = withContext(Dispatchers.IO) { runCatching { storage.cover(cover) }.getOrNull() }
    }
    val meta = remember(match, groupedByDay) {
        listOfNotNull(if (groupedByDay) Instant.ofEpochMilli(paper.updatedAt).atZone(ZoneId.systemDefault()).format(clock)
            else paper.updatedAt.timestamp(), paper.book.takeIf { it.isNotBlank() },
            if (paper.chapter > 0) "第 ${paper.chapter} 章" else null, paper.branch.takeIf { it.isNotBlank() },
            if (paper.text.isBlank() && paper.replies.isNotEmpty()) "仅有讨论" else null).joinToString("    ")
    }
    Row(Modifier.fillMaxWidth().semantics { if (checked != null) toggleableState = ToggleableState(checked) }
            .combinedClickable(role = if (checked == null) Role.Button else Role.Checkbox, onClick = open, onLongClickLabel = "查看文稿详情",
                onLongClick = if (checked == null) details else null)
            .heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 15.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)) {
          Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(title, modifier = Modifier.weight(1f), fontSize = 17.sp, color = colors.accent,
                    fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (paper.favorite) Icon(painter = rememberSymbolPainter(MiuixIcons.Symbol.Bookmark), contentDescription = "已收藏",
                    modifier = Modifier.size(20.dp), tint = colors.accent)
            }
            if (preview.isNotBlank() && preview != title) Text(preview, fontSize = 15.sp, color = colors.muted,
                style = TextStyle(lineHeight = 24.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (meta.isNotBlank()) Text(meta, color = colors.muted, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
          }
          if (checked != null) {
              Text(if (checked) "已选" else "选择", color = if (checked) colors.accent else colors.muted,
                  fontSize = 14.sp, fontWeight = if (checked) FontWeight.SemiBold else FontWeight.Normal)
          } else bitmap?.let { image ->
              Image(image, contentDescription = "文稿图片", contentScale = ContentScale.Crop,
                  modifier = Modifier.size(68.dp, 70.dp).clip(RoundedCornerShape(9.dp)))
          }
    }
}

@Composable
internal fun LibraryAction(label: String, active: Boolean = false, action: () -> Unit) {
    val colors = Ink.current
    Box(Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).clip(RoundedCornerShape(14.dp))
        .clickable(role = Role.Button, onClick = action).padding(vertical = 4.dp)
        .background(if (active) colors.accent else Color.Transparent, RoundedCornerShape(12.dp))
        .padding(horizontal = 12.dp, vertical = 9.dp), contentAlignment = Alignment.Center) {
        Text(label, color = if (active) MiuixTheme.colorScheme.onPrimary else colors.accent,
            fontSize = 15.sp, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LibraryRow(content: @Composable () -> Unit) {
    FlowRow(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)) { content() }
}

@Composable
internal fun LibraryNote(label: String) {
    Text(label, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
        color = Ink.current.muted, fontSize = 14.sp, style = TextStyle(lineHeight = 21.sp))
}

@Composable
internal fun CollectionStatus(message: String) {
    Text(message, modifier = Modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 10.dp)
        .semantics { liveRegion = LiveRegionMode.Polite }, color = Ink.current.ink, fontSize = 14.sp)
}

@Composable
internal fun LibraryField(label: String, value: String, onChange: (String) -> Unit) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
        SettingsTextField(label = label, value = value, inputTransformation = null, onChange = onChange)
    }
}

internal fun Long.timestamp(): String = Instant.ofEpochMilli(this).atZone(ZoneId.systemDefault())
    .format(shortTimestamp)

@Composable
internal fun CollectionDatePicker(initial: LocalDate, cancel: () -> Unit, choose: (LocalDate) -> Unit) {
    val context = LocalContext.current
    val onCancel by rememberUpdatedState(cancel)
    val onChoose by rememberUpdatedState(choose)
    DisposableEffect(context, initial) {
        var confirmed = false
        val picker = DatePickerDialog(context, { _, year, month, day ->
            confirmed = true
            onChoose(LocalDate.of(year, month + 1, day))
        }, initial.year, initial.monthValue - 1, initial.dayOfMonth)
        picker.setOnDismissListener { if (!confirmed) onCancel() }
        picker.show()
        onDispose { picker.setOnDismissListener(null); picker.dismiss() }
    }
}

private val LibraryFilter.dateLabel: String
    get() = day?.format(fullDay) ?: month?.format(yearMonth) ?: "不限日期"

private fun LibraryFilter.summary(): String = listOfNotNull(
    source.label.takeIf { source != Source.ALL },
    "相关想法".takeIf { approximate }, "收藏".takeIf { favorite },
    dateLabel.takeIf { day != null || month != null }, book?.ifEmpty { "未归书" }, tag,
).joinToString("、")

private enum class FilterList(val title: String) { BOOK("所属作品"), TAG("标签") }

@Composable
private fun FilterPage(initial: LibraryFilter, books: List<String>, tags: List<String>, modifier: Modifier,
                       cancel: () -> Unit, apply: (LibraryFilter) -> Unit) {
    var draft by rememberCollectionDraft("library-filter") { mutableStateOf(initial) }
    var choosing by rememberCollectionDraft("library-criteria") { mutableStateOf<FilterList?>(null) }
    var picking by remember { mutableStateOf<LocalDate?>(null) }
    val main = rememberLazyListState()
    val kind = choosing
    fun back() { if (kind != null) choosing = null else cancel() }
    BackHandler { back() }
    picking?.let { date ->
        CollectionDatePicker(date, { picking = null }) { day ->
            draft = draft.copy(day = day, month = YearMonth.from(day))
            picking = null
        }
    }
    if (kind != null) {
        val isBook = kind == FilterList.BOOK
        val current = if (isBook) draft.book else draft.tag
        val choices = remember(isBook, books, tags) {
            if (isBook) listOf<String?>(null, "") + books else listOf<String?>(null) + tags
        }
        CollectionPage(kind.title, ::back, modifier = modifier) {
            itemsIndexed(choices, key = { _, name -> name?.let { "name-$it" } ?: "any" },
                contentType = { _, _ -> "criterion" }) { index, name ->
                PreferenceGroupItem(index == 0, index == choices.lastIndex) {
                    Row(Modifier.fillMaxWidth().semantics { selected = current == name }
                        .clickable(role = Role.RadioButton) {
                            draft = if (isBook) draft.copy(book = name) else draft.copy(tag = name)
                            choosing = null
                        }.heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(name?.ifEmpty { "未归书" } ?: if (isBook) "所有作品" else "不限标签",
                            modifier = Modifier.weight(1f), fontSize = 16.sp, color = Ink.current.accent)
                        if (name == current) Icon(painter = rememberSymbolPainter(MiuixIcons.Symbol.Ok), contentDescription = null,
                            modifier = Modifier.size(20.dp), tint = Ink.current.accent)
                    }
                }
            }
        }
        return
    }
    CollectionPage("筛选文稿", ::back, modifier = modifier, listState = main,
        actions = { LibraryAction("完成", true) { apply(draft) } }) {
        item(key = "source", contentType = "criteria") {
            CollectionHeading("搜索范围")
            PreferenceGroupItem(true, true) {
                LibraryRow {
                    Source.entries.forEach { src ->
                        PaperChoice(src.label, draft.source == src) { draft = draft.copy(source = src) }
                    }
                }
                SwitchPreference(title = "相关想法", summary = "也查找与关键词意思相近的内容",
                    checked = draft.approximate, onCheckedChange = { draft = draft.copy(approximate = it) })
                SwitchPreference(title = "只看收藏", checked = draft.favorite,
                    onCheckedChange = { draft = draft.copy(favorite = it) })
            }
        }
        item(key = "date", contentType = "criteria") {
            CollectionHeading("修改日期")
            PreferenceGroupItem(true, true) {
                val month = draft.month ?: YearMonth.now()
                CollectionLink("选择日期", draft.dateLabel) {
                    picking = draft.day ?: draft.month?.atDay(1) ?: LocalDate.now()
                }
                LibraryRow {
                    LibraryAction("上月") { draft = draft.copy(month = month.minusMonths(1), day = null) }
                    LibraryAction(if (draft.day != null) "整月" else "本月") {
                        draft = draft.copy(month = if (draft.day != null) month else YearMonth.now(), day = null)
                    }
                    LibraryAction("下月") { draft = draft.copy(month = month.plusMonths(1), day = null) }
                    LibraryAction("不限日期") { draft = draft.copy(day = null, month = null) }
                }
            }
        }
        item(key = "shelves", contentType = "criteria") {
            CollectionHeading("文稿归类")
            PreferenceGroupItem(true, true) {
                CollectionLink("所属作品", draft.book?.ifEmpty { "未归书" } ?: "所有作品") { choosing = FilterList.BOOK }
                if (tags.isNotEmpty() || draft.tag != null) {
                    CollectionLink("标签", draft.tag ?: "不限标签") { choosing = FilterList.TAG }
                }
            }
            if (draft.summary().isNotBlank()) LibraryRow {
                LibraryAction("重置筛选") { draft = LibraryFilter(query = initial.query) }
            }
        }
    }
}

/** A preloaded snapshot uses the very same search, grouping and item UI as the encrypted library. */
internal val LocalLibraryPapers = staticCompositionLocalOf<List<Paper>?> { null }

private enum class Shelf { RECENT, ARCHIVE, TRASH }

internal class ShelfState(initial: List<Paper>?) {
    var filter by mutableStateOf(LibraryFilter())
    var index by mutableStateOf(initial?.let { LibraryIndex(it) })
    var matches by mutableStateOf(initial?.let { findPapers(it, filter) })
    var loaded by mutableStateOf(if (initial == null) -1 else 0)
    var searched by mutableStateOf(filter)
    var issue by mutableStateOf("")
    var anchor: Pair<Int, Int>? = null

    fun needsLookup(generation: Int) = loaded != generation || searched != filter || matches == null
}

private class LibraryBrowse(initial: List<Paper>?) {
    var shelf by mutableStateOf(Shelf.RECENT)
    val shelves = Shelf.entries.associateWith { ShelfState(if (it == Shelf.RECENT) initial else null) }
    var selected by mutableStateOf<Paper?>(null)
    var transfer by mutableStateOf(false)
    var export by mutableStateOf<Publication?>(null)
    var batch by mutableStateOf<Set<String>?>(null)
    var expanded by mutableStateOf(false)
    var lastCurrent by mutableStateOf<Paper?>(null)
    var generation by mutableStateOf(0)
}

@Composable
internal fun LibraryScreen(
    library: PaperLibrary,
    current: Paper,
    onOpen: (Paper) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onPurge: (String) -> Unit = {},
    onImported: () -> Unit = {},
    initialPapers: List<Paper>? = LocalLibraryPapers.current,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val browse = rememberCollectionDraft("library:${current.id}") { LibraryBrowse(initialPapers) }
    val subpages = rememberSaveableStateHolder()
    var selected by browse::selected
    var transfer by browse::transfer
    var export by browse::export
    var shelf by browse::shelf
    val archive = shelf == Shelf.ARCHIVE
    val trash = shelf == Shelf.TRASH
    val state = browse.shelves.getValue(shelf)
    val filter = state.filter
    val mainList = rememberLazyListState()
    val trashList = rememberLazyListState()
    val archiveList = rememberLazyListState()
    val list = when (shelf) { Shelf.RECENT -> mainList; Shelf.TRASH -> trashList; Shelf.ARCHIVE -> archiveList }
    fun setCriteria(next: LibraryFilter) {
        if (filter == next) return
        state.filter = next
        state.anchor = null
        list.requestScrollToItem(0)
    }
    var expanded by browse::expanded
    var menu by remember { mutableStateOf(false) }
    var chooseDetails by remember { mutableStateOf(false) }
    val all = state.index?.papers.orEmpty()
    var covers by remember(library) { mutableStateOf<Map<String, String>>(emptyMap()) }
    var generation by browse::generation
    val loading = state.loaded != generation
    val querying = state.searched != filter || state.matches == null
    val results = if (querying) emptyList() else state.matches.orEmpty()
    var busy by remember { mutableStateOf(false) }
    val message = state.issue
    var batch by browse::batch
    var destination by remember(batch != null) { mutableStateOf("") }
    var organize by remember(batch != null) { mutableStateOf(false) }
    var lastCurrent by browse::lastCurrent
    fun rememberPosition() {
        if (!loading && !querying && list.firstVisibleItemIndex > 0) {
            state.anchor = list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset
        }
    }
    fun changeShelf(target: Shelf) {
        rememberPosition()
        shelf = target
    }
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
        rememberPosition()
        busy = true
        scope.launch {
            try {
                val latest = withContext(Dispatchers.IO) { action() }
                generation++
                if (latest?.id == current.id) lastCurrent = latest
                if (batch == null) selected = latest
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
            shelf != Shelf.RECENT -> changeShelf(Shelf.RECENT)
            lastCurrent != null -> onOpen(requireNotNull(lastCurrent))
            else -> onBack()
        }
    }
    BackHandler(enabled = !menu && !expanded && selected == null && export == null && !transfer) { back() }

    LaunchedEffect(Unit) {
        if (initialPapers != null) return@LaunchedEffect
        withContext(Dispatchers.IO) { runCatching { cleanPublicationCache(context) } }
    }
    val requested = generation
    LaunchedEffect(library, shelf, filter, requested) {
        state.issue = ""
        if (!state.needsLookup(requested)) return@LaunchedEffect
        try {
            val source = if (!loading) requireNotNull(state.index) else withContext(Dispatchers.IO) { library.index(trash) }
            if (filter.query.isNotEmpty()) delay(180)
            val found = withContext(Dispatchers.IO) {
                if (initialPapers != null && requested == 0 && shelf == Shelf.RECENT) findPapers(source.papers, filter)
                else library.lookup(source.visible(archive), filter)
            }
            state.index = source
            state.matches = found
            state.searched = filter
            state.loaded = requested
            state.anchor?.let { (index, offset) -> list.requestScrollToItem(index, offset) }
            state.anchor = null
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { state.issue = "暂时无法读取文稿。请检查存储后重试，原稿已保留。" }
    }
    LaunchedEffect(library, generation) {
        if (initialPapers != null) return@LaunchedEffect
        covers = withContext(Dispatchers.IO) { runCatching { library.vault.covers() }.getOrDefault(emptyMap()) }
    }

    val subject = selected
    val publication = export
    if (publication != null) {
        PublicationScreen(publication, modifier) { export = null }
        return
    }
    if (transfer) {
        subpages.SaveableStateProvider("transfer") {
        LibraryTransfer(library, modifier, { back() }, onExport = { publish(listOf(lastCurrent ?: current)) }) {
            generation++
            transfer = false
            selected = null
            shelf = Shelf.RECENT
            browse.shelves.getValue(Shelf.RECENT).filter = LibraryFilter()
            browse.shelves.getValue(Shelf.RECENT).anchor = null
            mainList.requestScrollToItem(0)
            onImported()
        }
        }
        return
    }
    if (subject != null) {
        subpages.SaveableStateProvider("details-${subject.id}") {
        PaperDetails(
            library = library, source = subject, rows = all, trash = trash, busy = busy,
            onBack = { back() }, onOpen = onOpen, onUpdate = ::update, modifier = modifier,
            archived = state.index?.archived?.contains(subject.id) == true,
            onArchive = { archived -> update { library.archive(subject.id, archived); null } },
            onExport = { wholeBook ->
                if (wholeBook) publish(sameContinuity(subject, all).filter { it.lore == null }.sortedBy { it.chapter }, subject.book)
                else publish(listOf(subject))
            },
            onTrash = { purge ->
                if (!busy) {
                    rememberPosition()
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
        }
        return
    }
    if (expanded) {
        val visible = remember(state.index, archive) { state.index?.visible(archive).orEmpty() }
        val books = remember(visible) { visible.map { it.book }.filter { it.isNotBlank() }.distinct() }
        val tags = remember(visible) { visible.flatMap { it.tags }.distinct() }
        FilterPage(filter, books, tags, modifier, { expanded = false }) {
            setCriteria(it)
            expanded = false
        }
        return
    }
    val today = LocalDate.now()
    val groups = remember(results, filter, today) {
        if (results.isEmpty()) emptyMap()
        else if (!filter.book.isNullOrBlank() && filter.query.isBlank()) {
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
    val summary = remember(filter) { filter.summary() }
    val focus = LocalFocusManager.current
    GlassBottomSheet(show = menu, backdrop = null, progressiveBlur = false, title = "文稿管理",
        onDismissRequest = { menu = false }) { padding ->
        if (menu) Column(Modifier.fillMaxWidth().padding(padding).navigationBarsPadding().verticalScroll(rememberScrollState())
            .padding(vertical = 12.dp)) {
            if (!trash) PreferenceGroupItem(true, true) {
                CollectionLink("多选与导出", "归书、加标签或按顺序导出") {
                    menu = false
                    batch = emptySet()
                    list.requestScrollToItem(0)
                }
                CollectionLink("查看文稿详情", "也可以长按文稿查看") { menu = false; chooseDetails = true }
            }
            PreferenceGroupItem(true, true) {
                CollectionLink("导入与备份") { menu = false; transfer = true }
                if (shelf != Shelf.RECENT) CollectionLink("返回文稿") { menu = false; changeShelf(Shelf.RECENT) }
                if (!archive) CollectionLink("已归档") { menu = false; changeShelf(Shelf.ARCHIVE) }
                if (!trash) CollectionLink("回收站") { menu = false; changeShelf(Shelf.TRASH) }
            }
        }
    }
    val title = when {
        batch != null -> "已选 ${batch.orEmpty().size} 篇"
        chooseDetails -> "查看详情"
        trash -> "回收站"
        archive -> "已归档"
        else -> "文稿"
    }
    CollectionPage(title, ::back, modifier = modifier, listState = list, compactTitle = batch != null || chooseDetails,
        actions = {
            if (busy || loading && !batch.isNullOrEmpty()) Unit
            else if (!batch.isNullOrEmpty()) LibraryAction("导出", true) { publishBatch() }
            else if (batch != null || chooseDetails) LibraryAction("取消") { batch = null; chooseDetails = false }
            else CollectionIcon(MiuixIcons.Symbol.More, "文稿管理") { focus.clearFocus(); menu = true }
        }) {
        item(key = "library-controls", contentType = "search") {
            LibrarySearch(filter, trash, { expanded = true }) { setCriteria(filter.copy(query = it)) }
            if (summary.isNotBlank()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f).clickable(role = Role.Button) { focus.clearFocus(); expanded = true }
                        .heightIn(min = 48.dp).padding(horizontal = 12.dp), contentAlignment = Alignment.CenterStart) {
                        Text(summary, fontSize = 14.sp, color = Ink.current.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    LibraryAction("清除筛选") { setCriteria(LibraryFilter(query = filter.query)) }
                }
            }
            if (batch != null && !busy && !loading && (results.isNotEmpty() || !batch.isNullOrEmpty())) PreferenceGroupItem(true, true) {
                val ids = batch.orEmpty()
                LibraryRow {
                    if (results.isNotEmpty() && !querying) LibraryAction("全选结果") {
                        batch = ids + groups.values.flatMap { rows -> rows.map { it.paper.id } }
                    }
                    if (ids.isNotEmpty()) {
                        LibraryAction("取消全选") { batch = emptySet(); organize = false }
                        LibraryAction(if (organize) "收起整理" else "批量整理") { organize = !organize }
                    }
                }
                val hidden = ids.size - results.count { it.paper.id in ids }
                if (hidden > 0 && !querying) LibraryNote("所选文稿中有 $hidden 篇不在当前结果中，也会一起整理或导出。")
                if (organize && ids.isNotEmpty()) {
                    LibraryField("书名或新标签", destination) { destination = it }
                    fun group(transform: (Paper) -> Paper) = update {
                        var changed: Paper? = null
                        ids.forEach { id -> library.load(id)?.let { original ->
                            val saved = library.saveIfCurrent(original, transform(original))
                            if (saved.id == current.id) changed = saved
                        } }
                        changed
                    }
                    LibraryRow {
                        if (destination.isNotBlank()) {
                            val value = destination.trim()
                            LibraryAction("归到书中") { group { it.copy(book = value) } }
                            LibraryAction("加标签") { group { it.copy(tags = (it.tags + value).distinct()) } }
                        }
                        LibraryAction("收藏所选") { group { it.copy(favorite = true) } }
                    }
                }
            }
            when {
                message.isNotBlank() -> CollectionEmpty("暂时无法读取", message, "重试") { generation++ }
                busy || loading -> CollectionStatus("正在整理文稿…")
                querying -> CollectionStatus("正在查找…")
                results.isEmpty() && filter != LibraryFilter() -> CollectionEmpty("没有匹配的文稿",
                    "试试其他关键词，或放宽筛选条件。", "清除全部条件") { setCriteria(LibraryFilter()) }
                results.isEmpty() && trash -> CollectionEmpty("回收站为空", "移入这里的文稿可以恢复，也可以永久删除。", "返回文稿", ::back)
                results.isEmpty() && archive -> CollectionEmpty("还没有归档的文稿", "长按文稿，在详情中选择归档。", "返回文稿", ::back)
                results.isEmpty() -> CollectionEmpty("还没有文稿", "写下第一句话后，文稿就会出现在这里。", "返回写作") {
                    batch = null
                    chooseDetails = false
                    back()
                }
            }
        }
        if (!loading && !querying && message.isBlank()) groups.forEach { (day, papers) ->
            item(key = "day-$day", contentType = "date") { CollectionHeading(day) }
            itemsIndexed(papers, key = { _, row -> "paper-${row.paper.id}" }, contentType = { _, _ -> "paper" }) { index, match ->
                val paper = match.paper
                PreferenceGroupItem(index == 0, index == papers.lastIndex) {
                    PaperListItem(match, filter.query.isBlank() && filter.book.isNullOrBlank(), { batch?.contains(paper.id) },
                        storage = library.vault, cover = covers[paper.id],
                        open = {
                            if (!busy) {
                                val ids = batch
                                if (ids != null) batch = if (paper.id in ids) ids - paper.id else ids + paper.id
                                else if (trash || chooseDetails) { chooseDetails = false; selected = paper } else onOpen(paper)
                            }
                        }, details = { if (!busy) { chooseDetails = false; selected = paper } })
                }
            }
        }
    }
}
