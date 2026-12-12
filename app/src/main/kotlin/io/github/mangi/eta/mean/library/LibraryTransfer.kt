package io.github.mangi.eta.mean.library

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.mangi.eta.mean.Paper
import io.github.mangi.eta.ui.components.ScaffoldPage
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

private enum class ExportType { TEXT, ANSWERS, NOVEL, ARCHIVE }

@Composable
internal fun LibraryTransfer(
    library: PaperLibrary,
    paper: Paper,
    modifier: Modifier,
    onBack: () -> Unit,
    onImported: () -> Unit,
) {
    val resolver = LocalContext.current.contentResolver
    val scope = rememberCoroutineScope()
    var active by remember { mutableStateOf<Job?>(null) }
    var pass by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var exportType by rememberSaveable { mutableStateOf(ExportType.TEXT) }
    var importType by rememberSaveable { mutableStateOf(ImportType.MEAN) }
    var preview by remember { mutableStateOf<ImportPreview?>(null) }
    var committing by remember { mutableStateOf(false) }
    DisposableEffect(Unit) {
        onDispose {
            val pending = preview
            if (pending != null && !committing) {
                kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch { pending.discard() }
            }
        }
    }
    fun transfer(uri: Uri, importing: Boolean) {
        if (active != null) return
        val secret = pass.toCharArray()
        val formatIn = importType
        val formatOut = exportType
        pass = ""
        status = if (importing) "正在核对文件…" else "正在导出…"
        active = scope.launch {
            var pending: ImportPreview? = null
            try {
                runInterruptible(Dispatchers.IO) {
                    if (importing) {
                        requireNotNull(resolver.openInputStream(uri)).use {
                            pending = ImportPreview(library.vault).prepare(it, formatIn, secret)
                        }
                    } else {
                        requireNotNull(resolver.openOutputStream(uri, "wt")).use { out ->
                            when (formatOut) {
                                ExportType.ARCHIVE -> library.backup(out, secret)
                                ExportType.TEXT, ExportType.ANSWERS -> out.write(paper.markdown(formatOut == ExportType.ANSWERS).toByteArray())
                                ExportType.NOVEL -> {
                                    val chapters = sameContinuity(paper, library.all()).filter { it.lore == null }.sortedBy { it.chapter }
                                    require(chapters.isNotEmpty())
                                    val writer = out.bufferedWriter()
                                    writer.appendLine("# ${paper.book}")
                                    for (part in chapters) {
                                        if (Thread.currentThread().isInterrupted) throw InterruptedException()
                                        writer.appendLine().appendLine("## ${part.title.ifBlank { "第 ${part.chapter} 章" }}")
                                        writer.appendLine().appendLine(part.text)
                                    }
                                    writer.flush()
                                }
                            }
                        }
                    }
                }
                preview = pending
                pending = null
                status = if (importing) "" else "已导出。"
            } catch (_: CancellationException) {
                status = "已取消。请丢弃未写完的导出文件。"
            } catch (_: Exception) {
                status = if (importing) "未能读取，请核对口令、格式、文件完整性和可用空间。" else "未完成导出，请检查可用空间和文件权限。"
            } finally {
                secret.fill('\u0000')
                withContext(NonCancellable + Dispatchers.IO) { pending?.discard() }
                active = null
            }
        }
    }
    val saveDocument = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/markdown")) {
        if (it != null) transfer(it, false)
    }
    val saveBackup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) {
        if (it != null) transfer(it, false)
    }
    val openFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        if (it != null) transfer(it, true)
    }
    fun leave() {
        if (committing) return
        if (active != null) active?.cancel() else onBack()
    }
    BackHandler { leave() }
    ScaffoldPage(title = "存取", onBack = ::leave, modifier = modifier.imePadding(), compactTitle = true) {
        item {
            if (status.isNotBlank()) LibraryNote(status)
            val staged = preview
            when {
                active != null -> if (!committing) LibraryRow { LibraryAction("取消") { active?.cancel() } }
                staged != null -> {
                    LibraryNote("${staged.count} 篇文稿 · ${staged.attachments} 份附件 · ${staged.conflicts} 篇同编号")
                    LibraryNote("已有编号的整篇文稿及附件会跳过，包括回收站中的内容。恢复的附件默认不选中。")
                    LibraryRow {
                        LibraryAction("取消") { leave() }
                        LibraryAction("导入新文稿", true) {
                            if (!committing) {
                                committing = true
                                status = "正在导入…"
                                active = scope.launch {
                                    try {
                                        withContext(Dispatchers.IO) { staged.commit() }
                                        preview = null
                                        onImported()
                                    } catch (cancel: CancellationException) { throw cancel }
                                    catch (_: Exception) {
                                        preview = null
                                        status = "导入未完成，已保留原文稿。"
                                    } finally { active = null; committing = false }
                                }
                            }
                        }
                    }
                }
                else -> {
                    LibraryNote("Markdown · ${paper.label()}")
                    LibraryNote("以下导出为明文，文件保存位置由你选择。整书只包含当前故事线的章节正文。")
                    LibraryRow {
                        LibraryAction("仅正文") { exportType = ExportType.TEXT; saveDocument.launch("Mean-${paper.id.take(8)}.md") }
                        LibraryAction("含回答与来源") { exportType = ExportType.ANSWERS; saveDocument.launch("Mean-notes.md") }
                        if (paper.book.isNotBlank()) LibraryAction("整书") { exportType = ExportType.NOVEL; saveDocument.launch("Mean-book.md") }
                    }
                    LibraryNote("导入 Markdown、TXT 或 Eta 备份中的会话文字，最大 12 MiB。原凭据、任务与工具记录不会迁入，新导入的文稿默认关闭学习。")
                    LibraryRow {
                        LibraryAction("导入文字") { importType = ImportType.MARKDOWN; openFile.launch(arrayOf("*/*")) }
                        LibraryAction("导入 Eta 会话") { importType = ImportType.ETA; openFile.launch(arrayOf("*/*")) }
                    }
                    LibraryNote("文稿库加密备份")
                    LibraryNote("含正文、历史、作品、回答、回收站与附件。凭据、定时任务和独立人格记忆不在备份内。单篇含历史最多 32 MiB，每份附件原件最多 96 MiB。")
                    LibraryNote("请输入至少 8 位独立口令。忘记口令后无法恢复。")
                    val colors = MiuixTheme.colorScheme
                    BasicTextField(
                        value = pass, onValueChange = { pass = it }, singleLine = true,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics { contentDescription = "备份口令" },
                        textStyle = TextStyle(color = colors.onSurface, fontSize = 18.sp),
                        cursorBrush = SolidColor(colors.primary), visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        decorationBox = { inner ->
                            Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
                                if (pass.isEmpty()) Text("备份口令")
                                inner()
                            }
                        },
                    )
                    LibraryRow {
                        LibraryAction("加密导出", pass.length >= 8) {
                            if (pass.length >= 8) { exportType = ExportType.ARCHIVE; saveBackup.launch("Mean-${LocalDate.now()}.mean") }
                            else status = "口令至少需要 8 位。"
                        }
                        LibraryAction("恢复备份") {
                            if (pass.length >= 8) { importType = ImportType.MEAN; openFile.launch(arrayOf("*/*")) }
                            else status = "请输入原备份口令。"
                        }
                    }
                }
            }
        }
    }
}
