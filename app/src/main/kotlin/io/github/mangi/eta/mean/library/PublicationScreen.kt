package io.github.mangi.eta.mean.library

import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.mangi.eta.mean.shell.Ink
import io.github.mangi.eta.mean.shell.LeafButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.SwitchPreference

private class PublicationDraft(initial: Publication) {
    var papers by mutableStateOf(initial.papers)
    var title by mutableStateOf(initial.name)
    var format by mutableStateOf(PublicationFormat.MARKDOWN)
    var answers by mutableStateOf(initial.answers)
    var split by mutableStateOf(false)
    var pendingSave by mutableStateOf(false)
    var preview by mutableStateOf(false)
    var index by mutableStateOf(0)
}

@Composable
internal fun PublicationScreen(initial: Publication, modifier: Modifier, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val key = remember(initial) { initial.papers.joinToString(",") { "${it.id}:${it.revision}" } }
    val draft = rememberCollectionDraft("publication:$key") { PublicationDraft(initial) }
    var papers by draft::papers
    var title by draft::title
    var format by draft::format
    var answers by draft::answers
    var preview by draft::preview
    var index by draft::index
    var pendingSave by draft::pendingSave
    val separate = draft.split && papers.size > 1
    var active by remember { mutableStateOf<Job?>(null) }
    var status by remember { mutableStateOf("") }
    val edition = remember(papers, title, answers) { Publication(papers, title, answers) }
    val characters = remember(papers) { papers.sumOf { it.text.length.toLong() } }
    val privateCount = remember(papers) { papers.count { it.privateEdits } }
    val answered = remember(papers) { papers.any { it.replies.any { reply -> reply.publishable } } }

    fun export(uri: Uri?) {
        if (active != null || pendingSave) return
        val selected = format
        status = if (selected == PublicationFormat.IMAGE) "正在分页绘制…" else "正在排版…"
        active = scope.launch {
            var pending: PublicationShare? = null
            val progress: (Int) -> Unit = { page ->
                launch(Dispatchers.Main.immediate) { status = if (selected == PublicationFormat.IMAGE) "已生成 $page 张长图…" else "已生成 $page 篇…" }
            }
            try {
                if (uri == null) {
                    runInterruptible(Dispatchers.IO) { pending = edition.prepareShare(context, selected, separate, progress) }
                    val ready = requireNotNull(pending)
                    context.startActivity(ready.chooser)
                    expirePublication(ready.directory)
                    pending = null
                    status = if (ready.packed) "文件已打包，已打开分享菜单。" else "已打开分享菜单。"
                } else {
                    val n = runInterruptible(Dispatchers.IO) { edition.saveTo(context.contentResolver, uri, selected, separate, progress) }
                    status = when {
                        selected == PublicationFormat.IMAGE -> "已保存 $n 张长图。"
                        separate -> "已分篇保存 $n 个文件。"
                        else -> "已保存 ${edition.fileStem}.${selected.extension}"
                    }
                }
            } catch (_: CancellationException) {
                status = if (uri == null) "已取消分享。" else "已取消。请检查目标位置是否有未写完的文件。"
            } catch (_: OutOfMemoryError) {
                status = "可用内存不足，请减少本次选择的篇数。"
            } catch (_: Exception) {
                status = if (uri == null) "未能分享，请检查可用空间，或先保存到设备。"
                    else "未能全部保存，请检查目标位置的空间和权限。原稿已保留。"
            } finally {
                withContext(NonCancellable + Dispatchers.IO) { runCatching { pending?.directory?.deleteRecursively() } }
                active = null
            }
        }
    }

    val create = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (!pendingSave) { status = "导出设置已失效，请重新核对并保存。"; return@rememberLauncherForActivityResult }
        pendingSave = false
        val uri = result.data?.data
        if (result.resultCode == Activity.RESULT_OK && uri != null) export(uri)
    }
    val chooseFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (!pendingSave) { status = "导出设置已失效，请重新核对并保存。"; return@rememberLauncherForActivityResult }
        pendingSave = false
        if (uri != null) export(uri)
    }
    fun save() {
        if (active != null || pendingSave) return
        pendingSave = true
        status = ""
        try {
            if (format == PublicationFormat.IMAGE || separate) chooseFolder.launch(null)
            else create.launch(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = format.mime
                putExtra(Intent.EXTRA_TITLE, "${edition.fileStem}.${format.extension}")
            })
        } catch (_: Exception) { pendingSave = false; status = "设备未提供可用的文件选择器，可以尝试分享。" }
    }
    fun back() {
        when {
            active != null -> active?.cancel()
            pendingSave -> { pendingSave = false; status = "已取消选择保存位置。" }
            preview -> preview = false
            else -> onBack()
        }
    }
    BackHandler { back() }
    CollectionPage(title = if (papers.size > 1) "排序与导出" else "导出文稿", modifier = modifier, onBack = ::back,
        actions = {
            if (active != null) LibraryAction("取消") { active?.cancel() }
            else if (!pendingSave) LibraryAction("保存", true, ::save)
        }) {
        item(key = "export-settings", contentType = "settings") {
            if (status.isNotBlank()) CollectionStatus(status)
            if (pendingSave) CollectionStatus("等待选择保存位置…")
            if (active == null && !pendingSave) {
                if (answered) CollectionSegment(listOf("纯正文", "含回答"), if (answers) 1 else 0) {
                    answers = it == 1
                    status = ""
                }
                if (answers) LibraryNote("篇末附上未采纳的完整回答，排除候选、过期和中断的回答。不附带提问和来源地址。")
                CollectionHeading("文件格式")
                CollectionRail(PublicationFormat.entries.map { it.label }, format.ordinal) {
                    format = PublicationFormat.entries[it]
                    status = ""
                }
                CollectionPanel(true, true) {
                    LibraryNote(when (format) {
                        PublicationFormat.MARKDOWN -> "保留 Markdown 原文，多篇之间添加分隔线。"
                        PublicationFormat.TEXT -> "以 UTF-8 保存原文，多篇之间空一行。"
                        PublicationFormat.HTML -> "离线网页，支持深浅色和浏览器打印。"
                        PublicationFormat.WORD -> "可在 Word 中编辑，保留标题层级、引用和列表。"
                        PublicationFormat.EPUB -> "带目录的电子书，可在阅读器中调整字体和字号。"
                        PublicationFormat.IMAGE -> "选择文件夹保存长图。每篇另起一张，长文自动分页。分享超过 32 张时打包成 ZIP。"
                    })
                }
                CollectionHeading("导出内容")
                CollectionPanel(true, true) {
                    if (papers.size > 1) SwitchPreference(title = "分篇导出",
                        summary = "每篇按当前顺序编号。分享超过 32 个文件时打包成 ZIP。", checked = draft.split,
                        onCheckedChange = { draft.split = it; status = "" })
                    if (!separate) LibraryField(if (papers.size == 1) "标题与文件名" else "文集名称", title) { title = it.clipped(96); status = "" }
                    if (papers.size == 1) {
                        val first = papers.first()
                        if (first.book.isNotBlank() || first.chapter > 0) LibraryNote(listOfNotNull(
                            first.book.takeIf { it.isNotBlank() }, if (first.chapter > 0) "第 ${first.chapter} 章" else null,
                        ).joinToString(" · "))
                    }
                    LibraryNote("${papers.size} 篇，正文 $characters 字。导出的文件未加密。" +
                        if (privateCount > 0) "其中包含 $privateCount 篇独写文稿。" else "")
                }
                CollectionPanel(true, true) {
                    CollectionLink(if (preview) "收起预览" else "排版预览", "查看${format.label}的开头节选") { preview = !preview }
                    if (preview) {
                        if (papers.size > 1) {
                            LibraryNote("${index + 1} / ${papers.size} · ${papers[index].printTitle()}")
                            LibraryRow {
                                if (index > 0) LibraryAction("上一篇") { index-- }
                                if (index < papers.lastIndex) LibraryAction("下一篇") { index++ }
                            }
                        }
                        val sample = remember(edition, index) {
                            Publication(listOf(papers[index]), edition.sectionTitle(papers[index]), answers)
                        }
                        if (format == PublicationFormat.MARKDOWN || format == PublicationFormat.TEXT) {
                            LibraryNote(sample.markdownSample(plain = format == PublicationFormat.TEXT))
                        } else {
                            LibraryNote("按导出内容预览，分页与字形以阅读器或图片为准。")
                            PublicationPreview(sample)
                        }
                    }
                }
                LibraryRow {
                    LibraryAction("分享") { export(null) }
                }
                if (papers.size > 1) {
                    CollectionHeading("文稿顺序")
                    CollectionPanel(true, false) {
                        LibraryRow {
                            LibraryAction("按选择") { papers = initial.papers; status = "" }
                            LibraryAction("按章号") { papers = papers.sortedBy { it.chapter }; status = "" }
                            LibraryAction("按创建时间") { papers = papers.sortedBy { it.createdAt }; status = "" }
                            LibraryAction("倒序") { papers = papers.asReversed().toList(); status = "" }
                        }
                    }
                }
            }
        }
        if (active == null && !pendingSave && papers.size > 1) itemsIndexed(papers, key = { _, paper -> paper.id },
            contentType = { _, _ -> "order" }) { index, paper ->
            CollectionPanel(false, index == papers.lastIndex) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                        Text("${index + 1}   ${paper.printTitle()}", maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 16.sp)
                        val info = listOfNotNull(paper.book.takeIf { it.isNotBlank() },
                            if (paper.chapter > 0) "第 ${paper.chapter} 章" else null,
                            if (paper.privateEdits) "独写" else null, "${paper.text.length} 字")
                        Text(info.joinToString(" · "), color = Ink.current.muted, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    fun move(step: Int) {
                        val from = papers.indexOfFirst { it.id == paper.id }
                        if (from >= 0 && from + step in papers.indices) {
                            papers = papers.toMutableList().apply { add(from + step, removeAt(from)) }
                            status = ""
                        }
                    }
                    Row(Modifier.align(Alignment.End)) {
                        if (index > 1) LibraryAction("移到最前") { move(-index) }
                        if (index > 0) LibraryAction("上移") { move(-1) }
                        if (index < papers.lastIndex) LibraryAction("下移") { move(1) }
                    }
                }
            }
        }
        if (active == null && !pendingSave) item(key = "publish") {
            LeafButton("导出文稿", Modifier.fillMaxWidth().padding(top = 12.dp), click = ::save)
        }
    }
}
