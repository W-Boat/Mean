package io.github.mangi.eta.mean.library

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.mangi.eta.mean.Paper
import io.github.mangi.eta.mean.shell.Ink
import io.github.mangi.eta.mean.shell.LeafButton
import io.github.mangi.eta.mean.shell.LeafGroup
import io.github.mangi.eta.mean.shell.LeafMenu
import io.github.mangi.eta.mean.shell.LeafSwitch
import io.github.mangi.eta.mean.shell.PageFont
import io.github.mangi.eta.mean.shell.PaperChoice
import io.github.mangi.eta.mean.shell.splice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Text

private enum class DetailTab(val title: String) {
    SUMMARY("文稿详情"), META("整理"), READ("阅读"), NOVEL("作品"), CARD("创作卡"),
    RELATIONS("人物关系与时间线"), HISTORY("回放"), BRANCH("分支"),
}

private class DetailDraft(source: Paper) {
    var editing by mutableStateOf(source)
    var title by mutableStateOf(source.title)
    var book by mutableStateOf(source.book)
    var chapter by mutableStateOf(source.chapter.takeIf { it > 0 }?.toString().orEmpty())
    var tags by mutableStateOf(source.tags.joinToString("，"))
    var branchName by mutableStateOf("")
    var alternative by mutableStateOf(source.text)
    var card by mutableStateOf<Paper?>(null)
    var body by mutableStateOf("")
    var category by mutableStateOf(loreKinds.first())
    var name by mutableStateOf("")
    var knownBy by mutableStateOf("作者")
}

private fun Paper.rewrite(body: String): Paper {
    if (text == body) return this
    val diff = PreviousPaper.between(this, copy(text = body))
    return splice(diff.offset, diff.insert.length, body, diff.offset + diff.removed)
}

@Composable
private fun DraftBody(label: String, body: String, update: (String) -> Unit) {
    CollectionHeading(label)
    BasicTextField(body, update, modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp)
        .background(Ink.current.mist, RoundedCornerShape(15.dp)).padding(14.dp).semantics { contentDescription = label },
        textStyle = TextStyle(color = Ink.current.ink, fontSize = 16.sp, lineHeight = 26.sp),
        cursorBrush = SolidColor(Ink.current.blue), minLines = 4, maxLines = 9)
}

internal fun historyExcerpt(prior: Paper, latest: Paper, authorOnly: Boolean, compare: Boolean): List<String> {
    val visible = if (authorOnly) prior.copy(text = prior.authorText()) else prior
    if (compare) {
        val current = if (authorOnly) latest.copy(text = latest.authorText()) else latest
        val diff = PreviousPaper.between(visible, current)
        if (diff.insert.isEmpty() && diff.removed == 0) return listOf("两版正文相同。")
        return listOf("这一版 · ${diff.insert.length} 字\n${diff.insert.clipped(600)}",
            "最新稿 · ${diff.removed} 字\n${current.text.substring(diff.offset, diff.offset + minOf(600, diff.removed)).trimEnd { it.isHighSurrogate() }}")
    }
    val from = (prior.selection - 350).coerceIn(0, (visible.text.length - 350).coerceAtLeast(0))
    val excerpt = visible.text.substring(from, minOf(from + 1100, visible.text.length))
        .trimStart { it.isLowSurrogate() }.trimEnd { it.isHighSurrogate() }
    return listOfNotNull(excerpt.ifBlank { "这一版没有符合条件的正文。" },
        if (authorOnly) null else prior.replies.lastOrNull()?.let { "伙伴 · ${it.text.clipped(220)}" })
}

@Composable
internal fun PaperDetails(
    library: PaperLibrary,
    source: Paper,
    rows: List<Paper>,
    trash: Boolean,
    busy: Boolean,
    onBack: () -> Unit,
    onOpen: (Paper) -> Unit,
    onUpdate: (() -> Paper?) -> Unit,
    modifier: Modifier,
    onExport: (wholeBook: Boolean) -> Unit,
    onTrash: (Boolean) -> Unit,
    archived: Boolean = false,
    onArchive: (Boolean) -> Unit = {},
    startInBook: Boolean = false,
    stored: Boolean = true,
) {
    val home = if (startInBook && source.book.isNotBlank()) DetailTab.NOVEL else DetailTab.SUMMARY
    var tab by rememberSaveable(source.id, source.revision) { mutableStateOf(home) }
    val list = rememberLazyListState()
    val fields = rememberCollectionDraft("metadata:${source.id}:${source.revision}:$stored") { DetailDraft(source) }
    var editing by fields::editing
    var title by fields::title
    var book by fields::book
    var chapter by fields::chapter
    var tags by fields::tags
    var askTrash by remember(source) { mutableStateOf(false) }
    var branchName by fields::branchName
    var alternative by fields::alternative
    var comparing by remember(source) { mutableStateOf(false) }
    var card by fields::card
    var body by fields::body
    var confirmMerge by remember(source) { mutableStateOf(false) }
    var confirmRewrite by remember(source) { mutableStateOf(false) }
    var snapshot by remember(source) { mutableStateOf<PaperJournal?>(null) }
    var position by rememberSaveable(source.id, source.revision) { mutableStateOf(0) }
    var authorOnly by rememberSaveable(source.id) { mutableStateOf(false) }
    var compare by rememberSaveable(source.id) { mutableStateOf(false) }
    var revision by remember(source, snapshot, position) { mutableStateOf<Paper?>(null) }
    var excerpt by remember(source, snapshot, position, authorOnly, compare) { mutableStateOf(emptyList<String>()) }
    var restore by remember(source) { mutableStateOf<Paper?>(null) }
    var playing by remember(source) { mutableStateOf(false) }
    var error by remember(source) { mutableStateOf("") }
    val parent = remember(rows, source.parentId) { rows.firstOrNull { it.id == source.parentId } }
    val siblings = remember(source.id, rows) { rows.filter { it.parentId == source.id } }
    val continuity = remember(rows, source) { sameContinuity(source, rows).sortedBy { it.chapter } }
    val conflicts = remember(continuity) {
        continuity.filter { it.lore != null }.groupBy { it.lore to it.title }.values
            .filter { group -> group.any { it.text != group.first().text } }.flatten().mapTo(mutableSetOf()) { it.id }
    }
    val shelves = remember(rows) { rows.map { it.book }.filter { it.isNotBlank() }.distinct() }
    var choosingBook by rememberSaveable(source.id) { mutableStateOf(false) }
    var category by fields::category
    var name by fields::name
    var knownBy by fields::knownBy
    val draft = editing.copy(title = title.trim(), book = book.trim(), chapter = chapter.toIntOrNull() ?: 0,
        tags = tags.split('，', ',').map { it.trim() }.filter { it.isNotBlank() }.distinct())
    val cardChanged = name != card?.title.orEmpty() || body != card?.text.orEmpty() ||
        category != (card?.lore ?: loreKinds.first()) || knownBy != card?.audiences()?.joinToString("、").orEmpty().ifBlank { "作者" }
    var discard by remember(source) { mutableStateOf(false) }
    var nextTab by remember(source) { mutableStateOf<DetailTab?>(null) }
    fun visit(target: DetailTab) {
        list.requestScrollToItem(0)
        tab = target
    }
    fun openCard(paper: Paper?) {
        card = paper
        body = paper?.text.orEmpty()
        name = paper?.title.orEmpty()
        category = paper?.lore ?: loreKinds.first()
        knownBy = paper?.audiences()?.joinToString("、").orEmpty().ifBlank { "作者" }
        visit(DetailTab.CARD)
    }
    fun exit() {
        val target = when (tab) {
            home -> null
            DetailTab.RELATIONS, DetailTab.CARD -> DetailTab.NOVEL
            else -> home
        }
        val changed = when (tab) {
            DetailTab.CARD -> cardChanged
            DetailTab.BRANCH -> alternative != source.text || branchName.isNotBlank()
            DetailTab.META -> draft != source
            else -> false
        }
        when {
            busy -> return
            choosingBook -> choosingBook = false
            changed -> { nextTab = target; discard = true }
            target != null -> visit(target)
            else -> onBack()
        }
    }
    BackHandler { exit() }
    if (tab == DetailTab.READ) {
        PaperReader(source, modifier, ::exit) { onOpen(source) }
        return
    }
    if (choosingBook) {
        CollectionPage("选择作品", ::exit, modifier = modifier) {
            itemsIndexed(shelves, key = { _, shelf -> "shelf-$shelf" }, contentType = { _, _ -> "shelf" }) { index, shelf ->
                CollectionPanel(index == 0, index == shelves.lastIndex) {
                    CollectionLink(shelf, if (book == shelf) "已选" else "") { book = shelf; choosingBook = false }
                }
            }
        }
        return
    }
    if (discard) CollectionConfirm("放弃未保存的修改？", "取消后可以继续编辑。", "放弃修改", { discard = false }) {
        discard = false
        val target = nextTab
        if (target == null) onBack() else {
            editing = source
            title = source.title
            book = source.book
            chapter = source.chapter.takeIf { it > 0 }?.toString().orEmpty()
            tags = source.tags.joinToString("，")
            name = ""
            branchName = ""
            alternative = source.text
            comparing = false
            visit(target)
            nextTab = null
        }
    }
    if (askTrash) CollectionConfirm(if (trash) "永久删除这篇文稿？" else "移入回收站？",
        if (trash) "正文、历史版本和关联附件将被永久删除，无法撤销。" else "可在文稿管理的回收站中恢复。",
        if (trash) "永久删除" else "移入回收站", { askTrash = false }) {
        askTrash = false
        onTrash(trash)
    }
    if (confirmMerge && parent != null) CollectionConfirm("替换来源稿正文？",
        "将用当前分支替换来源稿的完整正文。来源稿的独立修改可从历史恢复，分支仍会保留。", "确认替换", { confirmMerge = false }) {
        confirmMerge = false
        onUpdate { library.merge(source, parent) }
    }
    if (confirmRewrite) CollectionConfirm("合并到原稿？", "${alternative.clipped(320)}\n\n当前原稿会保留在历史版本中。",
        "合并", { confirmRewrite = false }) {
        confirmRewrite = false
        val next = source.rewrite(alternative)
        onUpdate { library.saveIfCurrent(source, next) }
    }
    restore?.let { prior ->
        CollectionConfirm("恢复第 ${prior.revision} 版？", "当前版本会保留在历史记录中。", "恢复这一版", { restore = null }) {
            restore = null
            onUpdate {
                val restored = prior.copy(learning = source.learning, privateEdits = source.privateEdits || prior.privateEdits)
                library.saveIfCurrent(source, restored)
            }
        }
    }
    LaunchedEffect(tab, source) {
        error = ""
        if (tab != DetailTab.HISTORY) { playing = false; return@LaunchedEffect }
        try {
            val saved = withContext(Dispatchers.IO) { library.history(source.id) }
            position = position.coerceIn(0, saved.undo.size)
            snapshot = saved
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { error = "无法读取历史版本。" }
    }
    LaunchedEffect(position, snapshot, playing, tab, authorOnly, compare) {
        val journal = snapshot ?: return@LaunchedEffect
        if (tab != DetailTab.HISTORY) return@LaunchedEffect
        try {
            val at = position
            val onlyMine = authorOnly
            val comparing = compare && at > 0
            val (prior, lines) = withContext(Dispatchers.Default) {
                val saved = journal.version(at).interrupted()
                saved to historyExcerpt(saved, source, onlyMine, comparing)
            }
            revision = prior
            excerpt = lines
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { playing = false; error = "暂时无法读取这一版。"; return@LaunchedEffect }
        error = ""
        if (playing && position > 0) {
            delay(950)
            position--
        } else playing = false
    }
    CollectionPage(title = if (trash) "回收站" else tab.title, compactTitle = true, listState = list,
        onBack = ::exit, modifier = modifier, actions = {
            if (tab == DetailTab.META && draft != source && !busy && !trash) LibraryAction("保存", true) {
                onUpdate { if (stored) library.saveIfCurrent(source, draft) else library.saveNew(draft) }
            } else if (tab == DetailTab.SUMMARY && !trash) LibraryAction("继续写") { if (!busy) onOpen(source) }
        }) {
        item(key = "summary", contentType = "summary") {
            if (tab == DetailTab.SUMMARY || tab == DetailTab.HISTORY || tab == DetailTab.BRANCH || trash) {
                Text(source.label(), modifier = Modifier.padding(vertical = 8.dp),
                    style = TextStyle(fontFamily = PageFont, fontWeight = FontWeight.Bold, fontSize = 22.sp, lineHeight = 33.sp),
                    maxLines = 3, overflow = TextOverflow.Ellipsis, color = Ink.current.ink)
                Text("${source.updatedAt.timestamp()} · ${source.text.length} 字 · 第 ${source.revision} 版", color = Ink.current.muted, fontSize = 14.sp)
            }
            if (busy) CollectionStatus("正在保存…")
            if (error.isNotBlank()) CollectionStatus(error)
        }
        if (trash) item(key = "trash", contentType = "trash") {
            CollectionPanel(true, true) {
                LibraryRow {
                    LibraryAction("恢复文稿", true) { onTrash(false) }
                    LibraryAction("永久删除") { askTrash = true }
                }
                LibraryNote(source.text.clipped(800).ifBlank { "没有正文，包含 ${source.replies.size} 条回答。" })
            }
        }
        else when (tab) {
            DetailTab.READ -> Unit
            DetailTab.SUMMARY -> item(key = "overview") {
                PaperExcerpt(source.text.clipped(140).ifBlank { "这张纸还没有正文。" })
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    LibraryAction(if (source.favorite) "取消收藏" else "收藏") {
                        val next = source.copy(favorite = !source.favorite)
                        onUpdate { if (stored) library.saveIfCurrent(source, next) else library.saveNew(next) }
                    }
                    LibraryAction("阅读") { visit(DetailTab.READ) }
                    LibraryAction("整理") { visit(DetailTab.META) }
                }
                LeafGroup {
                    LeafMenu("作品", detail = source.book.ifBlank { "未归书" }) { visit(DetailTab.NOVEL) }
                    LeafMenu("分支", detail = "另写一版，保留原稿。") { visit(DetailTab.BRANCH) }
                    if (stored) LeafMenu("回放", detail = "查看旧稿与差异。") { visit(DetailTab.HISTORY) }
                    LeafMenu("导出") { onExport(false) }
                    if (stored) {
                        LeafMenu(if (archived) "移回文稿" else "归档", detail = "保留作品、版本和引用。") { onArchive(!archived) }
                        LeafMenu("移至回收站") { askTrash = true }
                    }
                }
            }
            DetailTab.META -> item(key = "metadata", contentType = "metadata") {
                if (source.privateEdits) LibraryNote("包含独写内容，已从自动回顾、自动归书和作品上下文中排除。")
                CollectionHeading("文稿信息")
                CollectionPanel(true, true) {
                    LibraryField("稿名", title) { title = it }
                    LibraryField("书名", book) { book = it }
                    if (shelves.isNotEmpty()) CollectionLink("从已有作品中选择") { choosingBook = true }
                    LibraryField("章号", chapter) { chapter = it.filter(Char::isDigit).take(7) }
                    LibraryField("标签，用逗号分隔", tags) { tags = it }
                    LibraryNote("不填标题时取正文首行。清空作品名可解除关联，章号留空表示全书通用。")
                }
                LeafGroup {
                    LeafSwitch("收藏", editing.favorite) { editing = editing.copy(favorite = it) }
                    LeafSwitch("允许学习", editing.learning) { editing = editing.copy(learning = it) }
                    LeafSwitch("灵感收件箱", "灵感" in draft.tags) {
                        tags = (if (it) draft.tags + "灵感" else draft.tags - "灵感").distinct().joinToString("，")
                    }
                }
                LeafButton("保留整理", Modifier.fillMaxWidth(), enabled = !busy) {
                    if (draft == source) exit() else onUpdate { if (stored) library.saveIfCurrent(source, draft) else library.saveNew(draft) }
                }
                if (source.replies.any { it.favorite }) {
                    CollectionHeading("收藏的回答")
                    CollectionPanel(true, true) {
                        source.replies.filter { it.favorite }.forEach { LibraryNote(it.text.clipped(240)) }
                    }
                }
            }
            DetailTab.CARD -> item(key = "card-editor") {
                val original = card
                LibraryField("卡片名称", name) { name = it }
                CollectionRail(loreKinds, loreKinds.indexOf(category)) { category = loreKinds[it] }
                DraftBody("记录", body) { body = it }
                CollectionHeading("谁知道这件事")
                val audience = when (knownBy) { "作者" -> 0; "读者" -> 1; else -> 2 }
                CollectionSegment(listOf("作者", "读者", "人物"), audience) {
                    knownBy = when (it) { 0 -> "作者"; 1 -> "读者"; else -> if (audience != 2) "" else knownBy }
                }
                if (audience == 2) LibraryField("知情人物，用顿号分隔", knownBy) { knownBy = it }
                LibraryNote("从第 ${(original ?: source).chapter} 章起生效。章号为零时适用于全书。")
                LeafButton("保存创作卡", Modifier.fillMaxWidth(), enabled = name.isNotBlank() && knownBy.isNotBlank() && !busy) {
                    val base = original ?: Paper(book = source.book, chapter = source.chapter, branch = source.branch,
                        learning = source.learning, privateEdits = source.privateEdits)
                    val other = base.tags.filterNot { it == base.lore || it.startsWith("知情：") || it.startsWith("知情:") }
                    val next = base.rewrite(body).copy(title = name.trim(), tags = listOf(category, "知情：${knownBy.trim()}") + other)
                    if (original == next) visit(DetailTab.NOVEL)
                    else onUpdate { if (original == null) library.saveNew(next) else library.saveIfCurrent(original, next) }
                }
                if (original != null && !cardChanged) LibraryAction("在正文中打开") { onOpen(original) }
            }
            DetailTab.RELATIONS -> {
                val timeline = continuity.filter { it.lore in setOf("人物", "关系", "时间线", "伏笔") }
                item { LibraryNote("按本线章节排列，写作引用受章号、知情范围和学习授权限制。") }
                if (timeline.isEmpty()) item { CollectionEmpty("还没有人物或事件", "", "新增创作卡") { openCard(null) } }
                itemsIndexed(timeline, key = { _, p -> p.id }) { _, p ->
                    val audience = p.audiences().joinToString("、").ifBlank { "作者" }
                    LeafMenu("第 ${p.chapter} 章 · ${p.label()}", "line", "${p.lore} · $audience\n${p.text.clipped(120)}") { openCard(p) }
                }
            }
            DetailTab.NOVEL -> {
                item(key = "novel", contentType = "novel") {
                    if (source.book.isBlank()) CollectionEmpty("尚未归书", "在「整理」中填写书名，即可将这张纸作为章节或设定。", "整理") { visit(DetailTab.META) }
                    else {
                        val latest = continuity.lastOrNull { it.lore == null && it.branch == source.branch } ?: source
                        BookCover(source.book, source.branch.ifBlank { "主线" }, latest.chapter) {
                            onUpdate { library.nextChapter(latest) }
                        }
                        LibraryRow {
                            LibraryAction("整书导出") { onExport(true) }
                            LibraryAction("打开文稿") { onOpen(source) }
                            LibraryAction("整理") { visit(DetailTab.META) }
                        }
                        val unresolved = continuity.filter { it.lore == "伏笔" && "已回收" !in it.tags }
                        LibraryNote("本线 ${continuity.count { it.lore == null }} 章 · ${unresolved.size} 条伏笔未回收")
                        if (source.lore == "伏笔") LibraryRow {
                            val done = "已回收" in source.tags
                            LibraryAction(if (done) "标为未回收" else "标为已回收", done) {
                                onUpdate { library.saveIfCurrent(source, source.copy(tags = if (done) source.tags - "已回收" else source.tags + "已回收")) }
                            }
                        }
                    }
                }
                if (source.book.isNotBlank()) {
                    itemsIndexed(continuity.filter { it.lore == null }, key = { _, item -> item.id }, contentType = { _, _ -> "chapter" }) { _, paper ->
                        val chapterName = if (paper.chapter > 0) "第 ${paper.chapter} 章" else "全书"
                        LeafMenu(paper.label(), detail = chapterName + if (paper.id == source.id) " · 当前文稿" else "") { onOpen(paper) }
                    }
                    item(key = "add-card") {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            CollectionHeading("创作卡")
                            CollectionAdd("新增") { openCard(null) }
                        }
                    }
                    itemsIndexed(continuity.filter { it.lore != null }, key = { _, item -> item.id }, contentType = { _, _ -> "card" }) { _, paper ->
                        LeafMenu(paper.label(), detail = "${paper.lore} · ${paper.text.clipped(80)}") { openCard(paper) }
                        if (paper.id in conflicts) LibraryNote("同名设定有不同内容，请对照原文。")
                    }
                    item(key = "relationships") { LeafMenu("人物关系与时间线", "line", "按章节限制可见信息。") { visit(DetailTab.RELATIONS) } }
                }
            }
            DetailTab.HISTORY -> item(key = "history", contentType = "history") {
                val journal = snapshot
                if (journal == null && error.isBlank()) CollectionStatus("正在读取历史版本…")
                if (journal != null) CollectionPanel(true, true) {
                    LibraryNote("最近 ${journal.undo.size + 1} 个自动保存的版本。另存副本不会改变当前稿，附件保留在原稿。")
                    LibraryAction("保存此刻的副本") { onUpdate { library.versionCopy(source, source) } }
                    LibraryRow {
                        if (position < journal.undo.size) LibraryAction("更早") { playing = false; position++ }
                        if (journal.undo.isNotEmpty()) LibraryAction(if (playing) "暂停" else "播放", playing) {
                            if (!playing && position == 0) position = journal.undo.size
                            playing = !playing
                        }
                        if (position > 0) {
                            LibraryAction("更晚") { playing = false; position-- }
                            LibraryAction("最新") { playing = false; position = 0 }
                        }
                    }
                    revision?.let { prior ->
                        LibraryNote("${prior.updatedAt.timestamp()} · 第 ${prior.revision} 版 · ${prior.replies.size} 条回答")
                        LibraryRow {
                            PaperChoice("只看本人", authorOnly) { authorOnly = !authorOnly }
                            if (position > 0) PaperChoice("与最新稿对照", compare) { compare = !compare }
                        }
                        excerpt.forEach { PaperExcerpt(it) }
                        if (position > 0 && !playing && prior.revision < source.revision) LibraryRow {
                            LibraryAction("另存副本", true) { onUpdate { library.versionCopy(source, prior) } }
                            LibraryAction("恢复这一版") { restore = prior }
                        }
                    }
                }
            }
            DetailTab.BRANCH -> item(key = "branch", contentType = "branch") {
                CollectionPanel(true, true) {
                LibraryNote("当前 · ${source.branch.ifEmpty { "主线" }}。分支保留当前正文和回答，附件仍在来源稿。之后的改动各自保存。")
                CollectionHeading("原稿")
                PaperExcerpt(source.text.clipped(120).ifEmpty { "新纸" })
                LibraryField("为试写分支命名", branchName) { branchName = it }
                DraftBody("试写另一版", alternative) { alternative = it; comparing = false }
                LibraryRow {
                    LibraryAction("比较") { comparing = true }
                    if (branchName.isNotBlank()) LibraryAction("另存分支", true) {
                        val next = source.rewrite(alternative)
                        val label = branchName.trim()
                        onUpdate { library.fork(next, label) }
                    }
                }
                if (comparing) {
                    val diff = remember(source, alternative) { PreviousPaper.between(source, source.copy(text = alternative)) }
                    if (source.text == alternative) LibraryNote("两版正文相同。")
                    else {
                        PaperExcerpt("原稿 · ${diff.insert.length} 字\n${diff.insert.clipped(600)}")
                        PaperExcerpt("试写 · ${diff.removed} 字\n${alternative.substring(diff.offset, diff.offset + minOf(diff.removed, 600)).trimEnd { it.isHighSurrogate() }}")
                        if (stored) LeafButton("确认合并预览", Modifier.fillMaxWidth(), enabled = !busy) { confirmRewrite = true }
                    }
                }
                if (siblings.isNotEmpty() && alternative == source.text && branchName.isBlank()) LibraryRow {
                    siblings.forEach { child -> LibraryAction(child.branch) { onOpen(child) } }
                }
                }
                if (parent != null && alternative == source.text && branchName.isBlank()) {
                    CollectionHeading("与来源稿比较")
                    CollectionPanel(true, true) {
                    val diff = remember(source, parent) { PreviousPaper.between(parent, source) }
                    LibraryNote("${parent.label()} · 版本 ${parent.revision}")
                    LibraryNote("原文 ${diff.insert.length} 字\n${diff.insert.take(600)}")
                    LibraryNote("替换为 ${diff.removed} 字\n${source.text.drop(diff.offset).take(minOf(600, diff.removed))}")
                    LibraryRow {
                        LibraryAction("打开来源稿") { onOpen(parent) }
                        if (source.text != parent.text) LibraryAction("合并到来源稿") { confirmMerge = true }
                    }
                    }
                } else if (parent == null && source.parentId.isNotBlank()) LibraryNote("来源稿已移除或位于回收站。")
            }
        }
    }
}
