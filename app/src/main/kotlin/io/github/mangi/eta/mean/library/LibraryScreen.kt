package io.github.mangi.eta.mean.library

import android.app.DatePickerDialog
import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.ui.platform.testTag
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
import io.github.mangi.eta.mean.shell.LeafButton
import io.github.mangi.eta.mean.shell.LeafGroup
import io.github.mangi.eta.mean.shell.LeafIcon
import io.github.mangi.eta.mean.shell.LeafMenu
import io.github.mangi.eta.mean.shell.PageFont
import io.github.mangi.eta.mean.shell.PaperChoice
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
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Bookmark
import top.yukonga.miuix.kmp.icon.symbol.Ok
import top.yukonga.miuix.kmp.icon.symbol.Search
import top.yukonga.miuix.kmp.icon.symbol.SearchBoxClear
import top.yukonga.miuix.kmp.icon.symbol.Sort1
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.symbol.VariableSymbol
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter

@Composable
internal fun CollectionPage(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier,
    listState: LazyListState = rememberLazyListState(),
    compactTitle: Boolean = false,
    root: Boolean = false,
    actions: @Composable RowScope.() -> Unit = {},
    content: LazyListScope.() -> Unit,
) {
    val ink = Ink.current
    Column(modifier) {
        Row(Modifier.fillMaxWidth().heightIn(min = 54.dp).padding(start = if (root) 19.dp else 4.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            if (!root) Box(Modifier.size(48.dp).testTag("mean_page_back").semantics { contentDescription = "返回" }
                .clickable(role = Role.Button, onClick = onBack), contentAlignment = Alignment.Center) { LeafIcon("back") }
            Text(title, modifier = Modifier.weight(1f).semantics { heading() }, color = ink.ink,
                fontSize = if (root && !compactTitle) 22.sp else 19.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            actions()
        }
        LazyColumn(Modifier.fillMaxWidth().weight(1f), state = listState,
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp), content = content)
    }
}

@Composable
internal fun CollectionAdd(label: String, click: () -> Unit) {
    Row(Modifier.clickable(role = Role.Button, onClick = click).heightIn(min = 48.dp).padding(horizontal = 7.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        LeafIcon("add", color = Ink.current.blue, size = 18.dp)
        Text(label, fontSize = 15.sp, color = Ink.current.blue)
    }
}

@Composable
internal fun CollectionRail(labels: List<String>, selectedIndex: Int, select: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(17.dp)) {
        labels.forEachIndexed { index, label ->
            val active = index == selectedIndex
            Box(Modifier.semantics { selected = active }.clickable(role = Role.Tab) { select(index) }
                .heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
                Text(label, fontSize = 15.sp, color = if (active) Ink.current.blue else Ink.current.muted,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal)
            }
        }
    }
}

@Composable
internal fun CollectionSegment(labels: List<String>, selectedIndex: Int, select: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().background(Ink.current.field, RoundedCornerShape(17.dp)).padding(4.dp)) {
        labels.forEachIndexed { index, label ->
            val active = index == selectedIndex
            Box(Modifier.weight(1f).clip(RoundedCornerShape(13.dp))
                .background(if (active) Ink.current.paper else Color.Transparent).semantics { selected = active }
                .clickable(role = Role.RadioButton) { select(index) }.heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
                Text(label, fontSize = 14.sp, color = if (active) Ink.current.ink else Ink.current.muted,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal)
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
    Text(title, modifier = Modifier.padding(top = 14.dp, bottom = 7.dp).semantics { heading() },
        fontSize = 14.sp, color = Ink.current.muted)
}

@Composable
internal fun CollectionPanel(first: Boolean, last: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val top = if (first) 20.dp else 0.dp
    val bottom = if (last) 20.dp else 0.dp
    Column(modifier.fillMaxWidth().padding(bottom = if (last) 14.dp else 0.dp)
        .clip(RoundedCornerShape(top, top, bottom, bottom)).background(Ink.current.mist)
        .padding(top = if (first) 4.dp else 0.dp, bottom = if (last) 4.dp else 0.dp)) {
        if (!first) Spacer(Modifier.fillMaxWidth().padding(horizontal = 16.dp).heightIn(min = 1.dp).background(Ink.current.stroke))
        content()
    }
}

@Composable
internal fun CollectionLink(title: String, description: String = "", onClick: () -> Unit) {
    LeafMenu(title, detail = description, modifier = Modifier.padding(horizontal = 12.dp), click = onClick)
}

@Composable
internal fun CollectionEmpty(title: String, detail: String, button: String, onClick: () -> Unit) {
    CollectionPanel(true, true, Modifier.padding(top = 12.dp)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, modifier = Modifier.semantics { heading() }, color = Ink.current.ink,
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
        else -> "找正文、提问、附件"
    }
    val filtered = filter.copy(query = "") != LibraryFilter()
    Row(Modifier.fillMaxWidth().padding(top = 6.dp)
        .background(colors.field, RoundedCornerShape(15.dp)).padding(start = 14.dp),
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
                          current: Boolean, open: () -> Unit, write: (() -> Unit)?) {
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
            .combinedClickable(role = if (checked == null) Role.Button else Role.Checkbox, onClick = open, onLongClickLabel = "继续写",
                onLongClick = if (checked == null) write else null)
            .heightIn(min = 72.dp).padding(vertical = 13.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
          val image = bitmap
          if (image != null) {
              Image(image, contentDescription = "文稿图片", contentScale = ContentScale.Crop,
                  modifier = Modifier.size(60.dp, 70.dp).clip(RoundedCornerShape(8.dp)))
          } else if (paper.book.isNotBlank() && cover == null && paper.lore == null) BookThumbnail()
          Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(title, modifier = Modifier.weight(1f), style = TextStyle(fontSize = 18.sp, lineHeight = 27.sp,
                    fontFamily = PageFont, fontWeight = FontWeight.Bold), color = colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (paper.favorite) Icon(painter = rememberSymbolPainter(MiuixIcons.Symbol.Bookmark), contentDescription = "已收藏",
                    modifier = Modifier.size(20.dp), tint = colors.accent)
            }
            val caption = listOfNotNull(paper.tags.firstOrNull { !it.startsWith("知情") },
                preview.takeIf { it.isNotBlank() && it != title } ?: meta).joinToString("　")
            Text(caption, fontSize = 14.sp, color = colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
          }
          if (checked != null) {
              Text(if (checked) "已选" else "选择", color = if (checked) colors.accent else colors.muted,
                  fontSize = 14.sp, fontWeight = if (checked) FontWeight.SemiBold else FontWeight.Normal)
          } else if (current) Text("当前", color = colors.blue, fontSize = 13.sp,
              modifier = Modifier.background(colors.blue.copy(alpha = .09f), RoundedCornerShape(9.dp)).padding(horizontal = 9.dp, vertical = 4.dp))
          else LeafIcon("next", color = colors.muted, size = 18.dp)
    }
}

@Composable
internal fun LibraryAction(label: String, active: Boolean = false, action: () -> Unit) {
    val colors = Ink.current
    if (active) {
        LeafButton(label, click = action)
        return
    }
    Box(Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).clip(RoundedCornerShape(14.dp))
        .clickable(role = Role.Button, onClick = action).padding(horizontal = 8.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center) {
        Text(label, color = colors.blue, fontSize = 15.sp)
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
    Text(label, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        color = Ink.current.muted, fontSize = 14.sp, style = TextStyle(lineHeight = 21.sp))
}

@Composable
internal fun CollectionStatus(message: String) {
    Text(message, modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp)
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
    dateLabel.takeIf { day != null || month != null }, book?.ifEmpty { "未归书" }, "作品".takeIf { inBook }, tag,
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
                CollectionPanel(index == 0, index == choices.lastIndex) {
                    Row(Modifier.fillMaxWidth().semantics { selected = current == name }
                        .clickable(role = Role.RadioButton) {
                            draft = if (isBook) draft.copy(book = name, inBook = false) else draft.copy(tag = name)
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
            CollectionPanel(true, true) {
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
            CollectionPanel(true, true) {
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
            CollectionPanel(true, true) {
                CollectionLink("所属作品", draft.book?.ifEmpty { "未归书" } ?: if (draft.inBook) "已归书" else "所有作品") { choosing = FilterList.BOOK }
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
private enum class Directory(val title: String) { MONTH("按月浏览"), BOOK("我的作品") }

private fun LibraryFilter.quickChoices(): List<LibraryFilter> {
    val base = LibraryFilter(query = query, approximate = approximate, day = day, month = month)
    return listOf(base, base.copy(favorite = true), base.copy(inBook = true), base.copy(tag = "灵感"),
        base.copy(source = Source.AI), base.copy(source = Source.FILE), base.copy(source = Source.TASK))
}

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
    var directory by mutableStateOf<Directory?>(null)
    var showBook by mutableStateOf(false)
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
    onCurrentUpdated: (Paper) -> Unit = {},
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
    val directoryList = rememberLazyListState()
    val archiveList = rememberLazyListState()
    val list = when (shelf) { Shelf.RECENT -> mainList; Shelf.TRASH -> trashList; Shelf.ARCHIVE -> archiveList }
    fun setCriteria(next: LibraryFilter) {
        if (filter == next) return
        state.filter = next
        state.anchor = null
        list.requestScrollToItem(0)
    }
    var expanded by browse::expanded
    var directory by browse::directory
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
    fun leaveDetails() {
        selected?.let { subpages.removeState("details-${it.id}") }
        selected = null
        browse.showBook = false
    }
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
                if (latest != null && latest.id == current.id) {
                    lastCurrent = latest
                    onCurrentUpdated(latest)
                }
                if (batch == null) {
                    if (latest == null) leaveDetails() else {
                        if (selected?.id != latest.id) selected?.let { subpages.removeState("details-${it.id}") }
                        selected = latest
                    }
                }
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
            selected != null -> leaveDetails()
            directory != null -> directory = null
            expanded -> expanded = false
            batch != null -> batch = null
            shelf != Shelf.RECENT -> changeShelf(Shelf.RECENT)
            lastCurrent != null -> onOpen(requireNotNull(lastCurrent))
            else -> onBack()
        }
    }
    BackHandler(enabled = !expanded && selected == null && export == null && !transfer) { back() }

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
        LibraryTransfer(library, modifier, { back() }, onExport = { publish(listOf(lastCurrent ?: current)) },
            onBatch = { transfer = false; batch = emptySet(); mainList.requestScrollToItem(0) }) {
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
            startInBook = browse.showBook, stored = all.any { it.id == subject.id },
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
                            leaveDetails()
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
    val visiblePapers = remember(state.index, archive) { state.index?.visible(archive).orEmpty() }
    val currentPaper = lastCurrent ?: all.firstOrNull { it.id == current.id } ?: current
    val page = directory
    if (page != null) {
        val byMonth = page == Directory.MONTH
        val sections = remember(visiblePapers, page) {
            if (byMonth) visiblePapers.groupBy { it.localDay().format(yearMonth) }
            else visiblePapers.filter { it.book.isNotBlank() }.groupBy { it.book }
        }
        CollectionPage(page.title, ::back, modifier, directoryList) {
            when {
                loading -> item { CollectionStatus("正在整理文稿…") }
                sections.isEmpty() -> item {
                    if (byMonth) CollectionEmpty("还没有文稿", "", "返回文稿", ::back)
                    else CollectionEmpty("还没有作品", "在「整理」里填入书名，把文稿归入作品。", "本篇详情") { selected = currentPaper }
                }
                byMonth -> sections.forEach { (month, children) ->
                    item(key = "month-$month") { CollectionHeading(month) }
                    itemsIndexed(children, key = { _, child -> child.id }, contentType = { _, _ -> "chapter" }) { _, child ->
                        LeafMenu(child.label(), detail = "${child.updatedAt.timestamp()} · ${child.text.length} 字") { selected = child }
                    }
                }
                else -> itemsIndexed(sections.keys.toList(), key = { _, name -> "book-$name" }) { _, name ->
                    val children = sections.getValue(name)
                    val chapters = children.filter { it.lore == null }
                    LeafMenu(name, "book", "${chapters.size} 章 · ${children.size - chapters.size} 张创作卡") {
                        browse.showBook = true
                        selected = children.firstOrNull { it.id == current.id } ?: chapters.firstOrNull() ?: children.first()
                    }
                }
            }
        }
        return
    }
    if (expanded) {
        val books = remember(visiblePapers) { visiblePapers.map { it.book }.filter { it.isNotBlank() }.distinct() }
        val tags = remember(visiblePapers) { visiblePapers.flatMap { it.tags }.distinct() }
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
    fun showDirectory(target: Directory) {
        focus.clearFocus()
        directoryList.requestScrollToItem(0)
        directory = target
    }
    val title = when {
        batch != null -> "已选 ${batch.orEmpty().size} 篇"
        trash -> "回收站"
        archive -> "已归档"
        else -> "文稿"
    }
    CollectionPage(title, ::back, modifier = modifier, listState = list, root = shelf == Shelf.RECENT && batch == null,
        actions = {
            if (busy || loading && !batch.isNullOrEmpty()) Unit
            else if (!batch.isNullOrEmpty()) LibraryAction("导出", true) { publishBatch() }
            else if (batch != null) LibraryAction("取消") { batch = null }
            else if (shelf == Shelf.RECENT) CollectionAdd("新纸") { focus.clearFocus(); onOpen(Paper()) }
            else if (archive) LibraryAction("多选") { batch = emptySet() }
        }) {
        item(key = "library-controls", contentType = "search") {
            LibrarySearch(filter, trash, { expanded = true }) { setCriteria(filter.copy(query = it)) }
            val choices = remember(filter) { filter.quickChoices() }
            CollectionRail(listOf("全部", "收藏", "作品", "灵感", "AI 回答", "附件", "任务"), choices.indexOf(filter)) {
                setCriteria(choices[it])
            }
            if (summary.isNotBlank() && (filter !in choices || filter.day != null || filter.month != null)) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f).clickable(role = Role.Button) { focus.clearFocus(); expanded = true }
                        .heightIn(min = 48.dp).padding(horizontal = 12.dp), contentAlignment = Alignment.CenterStart) {
                        Text(summary, fontSize = 14.sp, color = Ink.current.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    LibraryAction("清除筛选") { setCriteria(LibraryFilter(query = filter.query)) }
                }
            }
            if (batch != null && !busy && !loading && (results.isNotEmpty() || !batch.isNullOrEmpty())) CollectionPanel(true, true) {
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
                results.isEmpty() && archive -> CollectionEmpty("还没有归档的文稿", "点按文稿，在详情中选择归档。", "返回文稿", ::back)
                results.isEmpty() -> CollectionEmpty("还没有文稿", "写下第一句话后，文稿就会出现在这里。", "返回写作") {
                    batch = null
                    back()
                }
            }
        }
        if (!loading && !querying && message.isBlank()) groups.forEach { (day, papers) ->
            item(key = "day-$day", contentType = "date") { CollectionHeading(day) }
            itemsIndexed(papers, key = { _, row -> "paper-${row.paper.id}" }, contentType = { _, _ -> "paper" }) { index, match ->
                val paper = match.paper
                if (index != 0) Spacer(Modifier.fillMaxWidth().heightIn(min = 1.dp).background(Ink.current.line))
                PaperListItem(match, filter.query.isBlank() && filter.book.isNullOrBlank(), { batch?.contains(paper.id) },
                    storage = library.vault, cover = covers[paper.id], current = paper.id == current.id,
                    open = {
                        if (!busy) {
                            val ids = batch
                            if (ids != null) batch = if (paper.id in ids) ids - paper.id else ids + paper.id
                            else { focus.clearFocus(); selected = paper }
                        }
                    }, write = if (trash) null else ({ if (!busy) onOpen(paper) }))
            }
        }
        if (shelf == Shelf.RECENT && !busy) item(key = "library-actions", contentType = "actions") {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                if (batch == null) LibraryAction("按月浏览") { showDirectory(Directory.MONTH) }
                LibraryAction(if (batch == null) "多选" else "退出多选") {
                    batch = if (batch == null) emptySet() else null
                    if (batch != null) list.requestScrollToItem(0)
                }
            }
            if (batch != null) LeafButton("排序与导出 · ${batch.orEmpty().size}", Modifier.fillMaxWidth(),
                enabled = !batch.isNullOrEmpty() && !loading, click = ::publishBatch)
            else {
                LeafMenu("我的作品", "book", visiblePapers.firstOrNull { it.book.isNotBlank() }?.book.orEmpty()) { showDirectory(Directory.BOOK) }
                CollectionSegment(listOf("全文检索", "相似内容"), if (filter.approximate) 1 else 0) {
                    setCriteria(filter.copy(approximate = it == 1))
                }
                LeafGroup {
                    if (!loading && message.isBlank()) LeafMenu("本篇详情", "paper", currentPaper.label()) { selected = currentPaper }
                    LeafMenu("存取", "archive", "导入、导出与迁移") { transfer = true }
                    LeafMenu("已归档", "archive") { changeShelf(Shelf.ARCHIVE) }
                    LeafMenu("回收站", "archive") { changeShelf(Shelf.TRASH) }
                }
            }
        }
    }
}
