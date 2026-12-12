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
import androidx.compose.foundation.layout.imePadding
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
import io.github.mangi.eta.mean.Paper
import io.github.mangi.eta.ui.components.PreferenceGroupItem
import io.github.mangi.eta.ui.components.ScaffoldPage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun PublicationScreen(initial: Publication, modifier: Modifier, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var papers by remember(initial) { mutableStateOf(initial.papers) }
    var title by remember(initial) { mutableStateOf(initial.name) }
    var format by remember { mutableStateOf(PublicationFormat.MARKDOWN) }
    var answers by remember { mutableStateOf(false) }
    var active by remember { mutableStateOf<Job?>(null) }
    var status by remember { mutableStateOf("") }
    val edition = remember(papers, title, answers) { Publication(papers, title, answers) }
    val characters = remember(papers) { papers.sumOf { it.text.length.toLong() } }
    val privateCount = remember(papers) { papers.count { it.privateEdits } }
    val answered = remember(papers) { papers.any { it.replies.any { reply ->
        !reply.accepted && !reply.streaming && !reply.waiting && reply.text.isNotBlank()
    } } }

    fun export(uri: Uri?) {
        if (active != null) return
        val selected = format
        status = if (selected == PublicationFormat.IMAGE) "正在分页绘制…" else "正在排版…"
        active = scope.launch {
            var pending: PublicationShare? = null
            val progress: (Int) -> Unit = { page ->
                launch(Dispatchers.Main.immediate) { status = "已生成 $page 张长图…" }
            }
            try {
                if (uri == null) {
                    runInterruptible(Dispatchers.IO) { pending = edition.prepareShare(context, selected, progress) }
                    val ready = requireNotNull(pending)
                    context.startActivity(ready.chooser)
                    expirePublication(ready.directory)
                    pending = null
                    status = if (ready.packed) "长图已打包，已打开分享菜单。" else "已打开分享菜单。"
                } else {
                    val n = runInterruptible(Dispatchers.IO) { edition.saveTo(context.contentResolver, uri, selected, progress) }
                    status = if (selected == PublicationFormat.IMAGE) "已保存 $n 张长图。" else "已保存 ${edition.fileStem}.${selected.extension}"
                }
            } catch (_: CancellationException) {
                status = "已取消。请检查目标位置是否有未写完的文件。"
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
        val uri = result.data?.data
        if (result.resultCode == Activity.RESULT_OK && uri != null) export(uri)
    }
    val chooseFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) export(uri)
    }
    fun save() {
        if (active != null) return
        try {
            if (format == PublicationFormat.IMAGE) chooseFolder.launch(null)
            else create.launch(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = format.mime
                putExtra(Intent.EXTRA_TITLE, "${edition.fileStem}.${format.extension}")
            })
        } catch (_: Exception) { status = "设备未提供可用的文件选择器，可以尝试分享。" }
    }
    fun back() { active?.cancel() ?: onBack() }
    BackHandler { back() }
    ScaffoldPage(title = "导出", compactTitle = true, modifier = modifier.imePadding(), onBack = ::back,
        actions = {
            if (active == null) LibraryAction("保存", true, ::save)
            else LibraryAction("取消") { active?.cancel() }
        }) {
        item {
            if (status.isNotBlank()) LibraryNote(status)
            if (active == null) {
                LibraryField(if (papers.size == 1) "标题与文件名" else "文集名称", title) { title = it.clipped(96) }
                LibraryRow {
                    PublicationFormat.entries.forEach { option ->
                        LibraryAction(option.label, option == format) { format = option; status = "" }
                    }
                }
                LibraryNote(when (format) {
                    PublicationFormat.MARKDOWN -> "保留 Markdown 原文，合并多篇时按顺序添加分隔线。"
                    PublicationFormat.HTML -> "离线阅读的网页，随系统切换深浅色，可从浏览器打印。"
                    PublicationFormat.WORD -> "可在 Word 中继续编辑，保留标题层级、引用与列表。"
                    PublicationFormat.EPUB -> "带目录的 EPUB 电子书，字号和字体由阅读器控制。"
                    PublicationFormat.IMAGE -> "保存到所选文件夹。每篇另起一张，长文自动分页。分享超过 32 张时打包成 ZIP。"
                })
                if (answered) LibraryRow {
                    LibraryAction("仅正文", !answers) { answers = false; status = "" }
                    LibraryAction("附回答", answers) { answers = true; status = "" }
                }
                if (answers) LibraryNote("各篇末尾附上已完成且未采纳的回答，不附提问、来源或推理记录。")
                LibraryNote("${papers.size} 篇 · 正文 $characters 字 · 明文文件" + if (privateCount > 0) " · 含 $privateCount 篇独写文稿" else "")
                LibraryRow {
                    LibraryAction(if (format == PublicationFormat.IMAGE) "选择文件夹" else "保存到设备", true, ::save)
                    LibraryAction("分享") { export(null) }
                }
                if (papers.size > 1) LibraryRow {
                    LibraryAction("按选择") { papers = initial.papers; status = "" }
                    LibraryAction("按章号") { papers = papers.sortedBy { it.chapter }; status = "" }
                    LibraryAction("按创建时间") { papers = papers.sortedBy { it.createdAt }; status = "" }
                    LibraryAction("倒序") { papers = papers.asReversed().toList(); status = "" }
                }
            }
        }
        if (active == null) itemsIndexed(papers, key = { _, paper -> paper.id }) { index, paper ->
            PreferenceGroupItem(index == 0, index == papers.lastIndex) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(horizontal = 5.dp, vertical = 6.dp)) {
                        Text("${index + 1}   ${paper.printTitle()}", maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 16.sp)
                        val info = listOfNotNull(paper.book.takeIf { it.isNotBlank() },
                            if (paper.chapter > 0) "第 ${paper.chapter} 章" else null,
                            if (paper.privateEdits) "独写" else null, "${paper.text.length} 字")
                        Text(info.joinToString(" · "), color = MiuixTheme.colorScheme.onSurface.copy(alpha = .68f),
                            fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    fun move(step: Int) {
                        val from = papers.indexOfFirst { it.id == paper.id }
                        if (from >= 0 && from + step in papers.indices) {
                            papers = papers.toMutableList().apply { add(from + step, removeAt(from)) }
                            status = ""
                        }
                    }
                    if (index > 0) LibraryAction("上移") { move(-1) }
                    if (index < papers.lastIndex) LibraryAction("下移") { move(1) }
                }
            }
        }
    }
}
