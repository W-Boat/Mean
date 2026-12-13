package io.github.mangi.eta.mean.library

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.mangi.eta.mean.Paper
import io.github.mangi.eta.mean.shell.Ink
import io.github.mangi.eta.mean.shell.PaperChoice
import io.github.mangi.eta.ui.components.PreferenceGroupItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.SwitchPreference

private enum class DetailTab(val title: String) { META("整理"), NOVEL("作品"), HISTORY("回放"), BRANCH("分支") }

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
) {
    var tab by remember(source.id) { mutableStateOf(DetailTab.META) }
    val list = rememberLazyListState()
    var editing by remember(source) { mutableStateOf(source) }
    var title by remember(source) { mutableStateOf(source.title) }
    var book by remember(source) { mutableStateOf(source.book) }
    var chapter by remember(source) { mutableStateOf(source.chapter.takeIf { it > 0 }?.toString().orEmpty()) }
    var tags by remember(source) { mutableStateOf(source.tags.joinToString("，")) }
    var askTrash by remember(source) { mutableStateOf(false) }
    var branchName by remember(source) { mutableStateOf("") }
    var confirmMerge by remember(source) { mutableStateOf(false) }
    var snapshot by remember(source) { mutableStateOf<PaperJournal?>(null) }
    var position by remember(source) { mutableStateOf(0) }
    var revision by remember(source, snapshot, position) { mutableStateOf<Paper?>(null) }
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
    var choosingBook by remember(source.id) { mutableStateOf(false) }
    var category by remember(source.id) { mutableStateOf(loreKinds.first()) }
    var name by remember(source.id) { mutableStateOf("") }
    var knownBy by remember(source.id) { mutableStateOf("作者") }
    val draft = editing.copy(title = title.trim(), book = book.trim(), chapter = chapter.toIntOrNull() ?: 0,
        tags = tags.split('，', ',').map { it.trim() }.filter { it.isNotBlank() }.distinct())
    var discard by remember(source) { mutableStateOf(false) }
    var nextTab by remember(source) { mutableStateOf<DetailTab?>(null) }
    fun exit() {
        when {
            busy -> return
            choosingBook -> choosingBook = false
            draft != source || branchName.isNotBlank() || name.isNotBlank() -> { nextTab = null; discard = true }
            else -> onBack()
        }
    }
    BackHandler { exit() }
    if (choosingBook) {
        CollectionPage("选择作品", ::exit, modifier = modifier) {
            itemsIndexed(shelves, key = { _, shelf -> "shelf-$shelf" }, contentType = { _, _ -> "shelf" }) { index, shelf ->
                PreferenceGroupItem(index == 0, index == shelves.lastIndex) {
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
            tab = target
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
    restore?.let { prior ->
        CollectionConfirm("恢复第 ${prior.revision} 版？", "当前版本会保留在历史记录中。", "恢复这一版", { restore = null }) {
            restore = null
            onUpdate {
                val restored = prior.copy(learning = source.learning, privateEdits = source.privateEdits || prior.privateEdits)
                require(library.load(source.id) == source)
                library.save(restored, force = true)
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
    LaunchedEffect(position, snapshot, playing, tab) {
        val journal = snapshot ?: return@LaunchedEffect
        if (tab != DetailTab.HISTORY) return@LaunchedEffect
        try {
            revision = withContext(Dispatchers.Default) { journal.version(position).interrupted() }
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { playing = false; error = "暂时无法读取这一版。"; return@LaunchedEffect }
        error = ""
        if (playing && position > 0) {
            delay(950)
            position--
        } else playing = false
    }
    CollectionPage(title = if (trash) "回收站" else "文稿详情", compactTitle = true, listState = list,
        onBack = ::exit, modifier = modifier, actions = {
            if (draft != source && !busy && !trash) LibraryAction("保存", true) {
                onUpdate { library.save(draft, force = true) }
            }
        }) {
        item(key = "summary", contentType = "summary") {
            Text(source.label(), modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp), fontSize = 22.sp,
                maxLines = 3, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold, color = Ink.current.accent)
            LibraryNote("${source.updatedAt.timestamp()} · ${source.text.length} 字 · 第 ${source.revision} 版")
            if (!trash) LibraryRow {
                DetailTab.entries.forEach { option ->
                    PaperChoice(option.title, tab == option) {
                        if (!busy && tab != option) {
                            if (draft == source) tab = option else { nextTab = option; discard = true }
                        }
                    }
                }
            }
            if (busy) CollectionStatus("正在保存…")
            if (error.isNotBlank()) CollectionStatus(error)
        }
        if (trash) item(key = "trash", contentType = "trash") {
            PreferenceGroupItem(true, true) {
                LibraryRow {
                    LibraryAction("恢复文稿", true) { onTrash(false) }
                    LibraryAction("永久删除") { askTrash = true }
                }
                LibraryNote(source.text.clipped(800).ifBlank { "没有正文，包含 ${source.replies.size} 条回答。" })
            }
        }
        else when (tab) {
            DetailTab.META -> item(key = "metadata", contentType = "metadata") {
                if (source.privateEdits) LibraryNote("包含独写内容，已从自动回顾、自动归书和作品上下文中排除。")
                CollectionHeading("文稿信息")
                PreferenceGroupItem(true, true) {
                    LibraryField("标题", title) { title = it }
                    LibraryField("所属作品", book) { book = it }
                    if (shelves.isNotEmpty()) CollectionLink("从已有作品中选择") { choosingBook = true }
                    LibraryField("章号", chapter) { chapter = it.filter(Char::isDigit).take(7) }
                    LibraryField("标签，用逗号分隔", tags) { tags = it }
                    LibraryNote("不填标题时取正文首行。清空作品名可解除关联，章号留空表示全书通用。")
                }
                PreferenceGroupItem(true, true) {
                    SwitchPreference(title = "收藏", checked = editing.favorite,
                        onCheckedChange = { editing = editing.copy(favorite = it) })
                    SwitchPreference(title = "允许学习", checked = editing.learning,
                        onCheckedChange = { editing = editing.copy(learning = it) })
                    SwitchPreference(title = "灵感收件箱", checked = "灵感" in draft.tags, onCheckedChange = {
                        tags = (if (it) draft.tags + "灵感" else draft.tags - "灵感").distinct().joinToString("，")
                    })
                }
                if (draft == source && !busy) PreferenceGroupItem(true, true) {
                    CollectionLink("打开文稿") { onOpen(source) }
                    CollectionLink("导出与分享") { onExport(false) }
                    CollectionLink("移入回收站") { askTrash = true }
                }
                if (source.replies.any { it.favorite }) {
                    CollectionHeading("收藏的回答")
                    PreferenceGroupItem(true, true) {
                        source.replies.filter { it.favorite }.forEach { LibraryNote(it.text.clipped(240)) }
                    }
                }
            }
            DetailTab.NOVEL -> {
                item(key = "novel", contentType = "novel") {
                    if (source.book.isBlank()) LibraryNote("在「整理」中填写书名，即可将这张纸作为章节或设定。")
                    else {
                        CollectionHeading("《${source.book}》 · ${source.branch.ifBlank { "主线" }}")
                        PreferenceGroupItem(true, true) {
                        LibraryRow {
                            LibraryAction("下一章", true) { onUpdate { library.nextChapter(source) } }
                            LibraryAction("整书导出") { onExport(true) }
                            LibraryAction("打开文稿") { onOpen(source) }
                        }
                        }
                        CollectionHeading("创作卡")
                        PreferenceGroupItem(true, true) {
                        LibraryNote("从指定章节起生效。新卡可在正文中继续编辑。")
                        LibraryRow {
                            loreKinds.forEach { kind -> PaperChoice(kind, category == kind) { category = kind } }
                        }
                        LibraryField("名称", name) { name = it }
                        LibraryField("知情范围 · 多名人物用顿号分隔", knownBy) { knownBy = it }
                        if (name.isNotBlank()) LibraryRow {
                            LibraryAction("新建$category", true) {
                                val note = Paper(book = source.book, chapter = source.chapter, branch = source.branch,
                                    title = name.trim(), tags = listOf(category, "知情：${knownBy.trim().ifEmpty { "作者" }}"),
                                    learning = source.learning, privateEdits = source.privateEdits)
                                onUpdate { library.save(note, force = true) }
                            }
                        }
                        }
                        val unresolved = continuity.filter { it.lore == "伏笔" && "已回收" !in it.tags }
                        LibraryNote("本线 ${continuity.count { it.lore == null }} 章 · ${unresolved.size} 条伏笔未回收")
                        if (source.lore == "伏笔") LibraryRow {
                            val done = "已回收" in source.tags
                            LibraryAction(if (done) "标为未回收" else "标为已回收", done) {
                                onUpdate { library.save(source.copy(tags = if (done) source.tags - "已回收" else source.tags + "已回收")) }
                            }
                        }
                    }
                }
                itemsIndexed(continuity, key = { _, item -> item.id }, contentType = { _, _ -> "chapter" }) { index, paper ->
                    PreferenceGroupItem(index == 0, index == continuity.lastIndex) {
                        val chapterName = if (paper.chapter > 0) "第 ${paper.chapter} 章" else "全书"
                        CollectionLink(paper.label(), "$chapterName · ${paper.lore ?: "正文"}" +
                            if (paper.id == source.id) " · 当前文稿" else "") { onOpen(paper) }
                        if (paper.id in conflicts) LibraryNote("同名设定有不同内容，请对照原文。")
                    }
                }
            }
            DetailTab.HISTORY -> item(key = "history", contentType = "history") {
                val journal = snapshot
                if (journal == null && error.isBlank()) CollectionStatus("正在读取历史版本…")
                if (journal != null) PreferenceGroupItem(true, true) {
                    LibraryNote("最近 ${journal.undo.size + 1} 个已保存版本。恢复会保留当前内容的历史。")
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
                        val from = (prior.selection - 350).coerceAtLeast(0)
                        LibraryNote(prior.text.drop(from).take(1100))
                        prior.replies.lastOrNull()?.let { LibraryNote("伙伴 · ${it.text.take(220)}") }
                        if (position > 0 && !playing && prior.revision < source.revision) LibraryRow {
                            LibraryAction("恢复这一版", true) { restore = prior }
                        }
                    }
                }
            }
            DetailTab.BRANCH -> item(key = "branch", contentType = "branch") {
                PreferenceGroupItem(true, true) {
                LibraryNote("当前 · ${source.branch.ifEmpty { "主线" }}。分支保留当前正文和回答，附件仍在来源稿。之后的改动各自保存。")
                LibraryField("为试写分支命名", branchName) { branchName = it }
                if (branchName.isNotBlank()) LibraryRow {
                    LibraryAction("创建副本", true) { onUpdate { library.fork(source, branchName.trim()) } }
                }
                if (siblings.isNotEmpty()) LibraryRow {
                    siblings.forEach { child -> LibraryAction(child.branch) { onOpen(child) } }
                }
                }
                if (parent != null) {
                    CollectionHeading("与来源稿比较")
                    PreferenceGroupItem(true, true) {
                    val diff = remember(source, parent) { PreviousPaper.between(parent, source) }
                    LibraryNote("${parent.label()} · 版本 ${parent.revision}")
                    LibraryNote("原文 ${diff.insert.length} 字\n${diff.insert.take(600)}")
                    LibraryNote("替换为 ${diff.removed} 字\n${source.text.drop(diff.offset).take(minOf(600, diff.removed))}")
                    LibraryRow {
                        LibraryAction("打开来源稿") { onOpen(parent) }
                        if (source.text != parent.text) LibraryAction("合并到来源稿") { confirmMerge = true }
                    }
                    }
                } else if (source.parentId.isNotBlank()) LibraryNote("来源稿已移除或位于回收站。")
            }
        }
    }
}
