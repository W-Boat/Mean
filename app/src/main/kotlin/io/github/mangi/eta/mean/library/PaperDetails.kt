package io.github.mangi.eta.mean.library

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.mangi.eta.mean.Paper
import io.github.mangi.eta.ui.components.ScaffoldPage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Text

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
    var revision by remember(source) { mutableStateOf<Paper?>(null) }
    var playing by remember(source) { mutableStateOf(false) }
    var error by remember(source) { mutableStateOf("") }
    val parent = rows.firstOrNull { it.id == source.parentId }
    val siblings = remember(source.id, rows) { rows.filter { it.parentId == source.id } }
    val continuity = remember(rows, source) { sameContinuity(source, rows).sortedBy { it.chapter } }
    val draft = editing.copy(title = title.trim(), book = book.trim(), chapter = chapter.toIntOrNull() ?: 0,
        tags = tags.split('，', ',').map { it.trim() }.filter { it.isNotBlank() }.distinct())
    var discard by remember { mutableStateOf(false) }
    fun exit() {
        when {
            busy -> return
            askTrash || confirmMerge || discard -> { askTrash = false; confirmMerge = false; discard = false }
            draft != source -> discard = true
            else -> onBack()
        }
    }
    BackHandler { exit() }
    LaunchedEffect(tab, source) {
        if (tab != DetailTab.HISTORY) { playing = false; return@LaunchedEffect }
        try {
            snapshot = withContext(Dispatchers.IO) { library.history(source.id) }
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { error = "无法读取历史版本。" }
    }
    LaunchedEffect(position, snapshot, playing, tab) {
        val journal = snapshot ?: return@LaunchedEffect
        if (tab != DetailTab.HISTORY) return@LaunchedEffect
        revision = withContext(Dispatchers.Default) { journal.version(position).interrupted() }
        if (playing && position > 0) {
            delay(950)
            position--
        } else playing = false
    }
    ScaffoldPage(title = if (trash) "已移至回收站" else "这张纸", compactTitle = true,
        onBack = ::exit, modifier = modifier.imePadding()) {
        item {
            Text(source.label(), modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp), fontSize = 22.sp)
            LibraryNote("${source.updatedAt.timestamp()} · ${source.text.length} 字 · 版本 ${source.revision}")
            if (!trash) LibraryRow {
                DetailTab.entries.forEach { option ->
                    LibraryAction(option.title, tab == option) {
                        if (draft == source || option == DetailTab.META) tab = option else discard = true
                    }
                }
            }
            if (busy) LibraryNote("正在保存…")
            if (error.isNotBlank()) LibraryNote(error)
            if (discard) {
                LibraryNote("还有未保存的修改。")
                LibraryRow {
                    LibraryAction("继续整理") { discard = false }
                    LibraryAction("放弃修改") { discard = false; onBack() }
                }
            }
        }
        if (trash) item { LibraryNote(source.text.take(800)) }
        else when (tab) {
            DetailTab.META -> item {
                if (source.privateEdits) LibraryNote("包含独写内容，已从自动回顾、自动归书和作品上下文中排除。")
                LibraryField("标题 · 留空时使用首行", title) { title = it }
                LibraryField("所属作品 · 留空即可解除关联", book) { book = it }
                val shelves = rows.map { it.book }.filter { it.isNotBlank() }.distinct()
                if (shelves.isNotEmpty()) LibraryRow {
                    shelves.forEach { name -> LibraryAction(name, book == name) { book = name } }
                }
                LibraryField("章号 · 留空为全书通用", chapter) { chapter = it.filter(Char::isDigit).take(7) }
                LibraryField("标签 · 逗号分隔，如卷：上卷，视角：林远", tags) { tags = it }
                LibraryRow {
                    LibraryAction("收藏", editing.favorite) { editing = editing.copy(favorite = !editing.favorite) }
                    LibraryAction(if (editing.learning) "允许学习" else "不参与学习", editing.learning) {
                        editing = editing.copy(learning = !editing.learning)
                    }
                    LibraryAction("灵感收件箱", "灵感" in draft.tags) {
                        tags = (if ("灵感" in draft.tags) draft.tags - "灵感" else draft.tags + "灵感").joinToString("，")
                    }
                }
                LibraryRow {
                    if (draft != source) LibraryAction("保存修改", true) {
                        discard = false
                        onUpdate { library.save(draft, force = true) }
                    } else {
                        LibraryAction("打开文稿", true) { onOpen(source) }
                        LibraryAction("导出与分享") { onExport(false) }
                        LibraryAction("移入回收站") { askTrash = true }
                    }
                }
                if (source.favorite || source.replies.any { it.favorite }) {
                    source.replies.filter { it.favorite }.forEach { LibraryNote("★ ${it.text.take(240)}") }
                }
            }
            DetailTab.NOVEL -> {
                item {
                    if (source.book.isBlank()) LibraryNote("在「整理」中填写书名，即可将这张纸作为章节或设定。")
                    else {
                        LibraryNote("《${source.book}》 · ${source.branch.ifBlank { "主线" }}")
                        LibraryRow {
                            LibraryAction("下一章", true) { onUpdate { library.nextChapter(source) } }
                            LibraryAction("整书导出") { onExport(true) }
                            LibraryAction("打开文稿") { onOpen(source) }
                        }
                        LibraryNote("创作卡 · 从指定章节起生效。新卡可在正文中继续编辑。")
                        var category by remember { mutableStateOf(loreKinds.first()) }
                        var name by remember { mutableStateOf("") }
                        var knownBy by remember { mutableStateOf("作者") }
                        LibraryRow {
                            loreKinds.forEach { kind -> LibraryAction(kind, category == kind) { category = kind } }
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
                items(continuity, key = { it.id }) { paper ->
                    val conflicting = paper.lore != null && continuity.any {
                        it.id != paper.id && it.lore == paper.lore && it.title == paper.title && it.text != paper.text
                    }
                    LibraryRow {
                        LibraryAction("${paper.chapter}  ·  ${paper.lore ?: "正文"}  ${paper.label()}", paper.id == source.id) {
                            onOpen(paper)
                        }
                    }
                    if (conflicting) LibraryNote("同名设定有不同内容，请对照原文。")
                }
            }
            DetailTab.HISTORY -> item {
                val journal = snapshot
                if (journal != null) {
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
                            LibraryAction("恢复这一版", true) {
                                onUpdate {
                                    val restored = prior.copy(learning = source.learning, privateEdits = source.privateEdits || prior.privateEdits)
                                    require(library.load(source.id) == source)
                                    library.save(restored, force = true)
                                }
                            }
                        }
                    }
                }
            }
            DetailTab.BRANCH -> item {
                LibraryNote("当前 · ${source.branch.ifEmpty { "主线" }}。分支保留当前正文和回答，附件仍在来源稿。之后的改动各自保存。")
                LibraryField("为试写分支命名", branchName) { branchName = it }
                if (branchName.isNotBlank()) LibraryRow {
                    LibraryAction("创建副本", true) { onUpdate { library.fork(source, branchName.trim()) } }
                }
                if (siblings.isNotEmpty()) LibraryRow {
                    siblings.forEach { child -> LibraryAction(child.branch) { onOpen(child) } }
                }
                if (parent != null) {
                    val diff = remember(source, parent) { PreviousPaper.between(parent, source) }
                    LibraryNote("与来源稿比较 · ${parent.label()} · 版本 ${parent.revision}")
                    LibraryNote("原文 ${diff.insert.length} 字\n${diff.insert.take(600)}")
                    LibraryNote("替换为 ${diff.removed} 字\n${source.text.drop(diff.offset).take(minOf(600, diff.removed))}")
                    if (confirmMerge) LibraryNote("整个来源稿正文将替换为当前分支。原稿的独立修改可从历史恢复，分支仍保留。")
                    LibraryRow {
                        LibraryAction("打开来源稿") { onOpen(parent) }
                        if (source.text != parent.text) LibraryAction(if (confirmMerge) "确认替换原文" else "合并预览", confirmMerge) {
                            if (confirmMerge) onUpdate { library.merge(source, parent) } else confirmMerge = true
                        }
                        if (confirmMerge) LibraryAction("取消") { confirmMerge = false }
                    }
                } else if (source.parentId.isNotBlank()) LibraryNote("来源稿已移除或位于回收站。")
            }
        }
        item {
            if (trash) LibraryRow {
                LibraryAction("恢复文稿", true) { onTrash(false) }
                LibraryAction("永久删除") { askTrash = true }
            }
            if (askTrash) Column {
                LibraryNote(if (trash) "永久删除正文、版本和关联附件。此操作无法撤销。" else "移入回收站后可以恢复。")
                LibraryRow {
                    LibraryAction("取消") { askTrash = false }
                    LibraryAction("确认删除") { onTrash(trash) }
                }
            }
        }
    }
}
