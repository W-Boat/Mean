package io.github.mangi.eta.mean.library

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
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
import io.github.mangi.eta.mean.shell.Ink
import io.github.mangi.eta.mean.shell.LeafGroup
import io.github.mangi.eta.mean.shell.LeafMenu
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

private class TransferDraft {
    var importing by mutableStateOf<ImportType?>(null)
    var saving by mutableStateOf(false)
}

@Composable
internal fun LibraryTransfer(
    library: PaperLibrary,
    modifier: Modifier,
    onBack: () -> Unit,
    onExport: () -> Unit,
    onBatch: (() -> Unit)? = null,
    onImported: () -> Unit,
) {
    val resolver = LocalContext.current.contentResolver
    val scope = rememberCoroutineScope()
    var active by remember { mutableStateOf<Job?>(null) }
    var pass by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    val request = rememberCollectionDraft("library-transfer") { TransferDraft() }
    var preview by remember { mutableStateOf<ImportPreview?>(null) }
    var committing by remember { mutableStateOf(false) }
    var backup by rememberSaveable { mutableStateOf(false) }
    DisposableEffect(Unit) {
        onDispose {
            val pending = preview
            if (pending != null && !committing) {
                kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch { pending.discard() }
            }
        }
    }
    fun transfer(uri: Uri, importing: Boolean, formatIn: ImportType = ImportType.MEAN) {
        if (active != null) return
        if (uri.scheme != "content") { status = "无法访问这个位置，请用系统文件选择器重试。"; return }
        val encrypted = !importing || formatIn == ImportType.MEAN
        if (encrypted && pass.length < 8) {
            status = "请重新输入备份口令，再选择文件。"
            return
        }
        val secret = if (encrypted) pass.toCharArray() else charArrayOf()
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
                        requireNotNull(resolver.openOutputStream(uri, "wt")).use { out -> library.backup(out, secret) }
                    }
                }
                preview = pending
                pending = null
                status = if (importing) "" else "已导出。"
            } catch (_: CancellationException) {
                status = if (importing) "已取消导入。" else "已取消。请丢弃未写完的导出文件。"
            } catch (_: Exception) {
                status = if (importing) "未能读取，请核对口令、格式、文件完整性和可用空间。" else "未完成导出，请检查可用空间和文件权限。"
            } finally {
                secret.fill('\u0000')
                withContext(NonCancellable + Dispatchers.IO) { pending?.discard() }
                active = null
            }
        }
    }
    val saveBackup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) {
        val expected = request.saving
        request.saving = false
        if (it != null && expected) transfer(it, false)
        else if (it != null) status = "保存操作已失效，请重新选择位置。"
    }
    val openFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        val type = request.importing
        request.importing = null
        if (it != null && type != null) transfer(it, true, type)
        else if (it != null) status = "导入操作已失效，请重新选择文件。"
    }
    fun selectFile(type: ImportType) {
        if (request.importing != null || request.saving) return
        request.importing = type
        status = ""
        runCatching { openFile.launch(arrayOf("*/*")) }
            .onFailure { request.importing = null; status = "无法打开文件选择器，请检查系统文件管理器。" }
    }
    fun leave() {
        if (committing) return
        val staged = preview
        when {
            active != null -> active?.cancel()
            request.importing != null || request.saving -> { request.importing = null; request.saving = false; pass = "" }
            staged != null -> {
                preview = null
                kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch { staged.discard() }
            }
            backup -> { backup = false; pass = ""; status = "" }
            else -> onBack()
        }
    }
    BackHandler { leave() }
    val staged = preview
    val title = when { staged != null -> "导入前检查"; backup -> "文稿库备份"; else -> "存取" }
    CollectionPage(title = title, onBack = ::leave, modifier = modifier) {
        item(key = "transfer", contentType = "transfer") {
            if (status.isNotBlank()) CollectionStatus(status)
            when {
                active != null -> if (!committing) LibraryRow { LibraryAction("取消") { active?.cancel() } }
                request.importing != null || request.saving -> CollectionStatus("等待系统文件选择器…")
                staged != null -> CollectionPanel(true, true) {
                    LibraryNote("${staged.count} 篇文稿 · ${staged.attachments} 份附件 · ${staged.conflicts} 篇同编号")
                    LibraryNote("已有编号的整篇文稿及附件会跳过，包括回收站中的内容。恢复的附件默认不选中。")
                    LibraryRow {
                        LibraryAction("取消") { leave() }
                        if (staged.count > staged.conflicts) LibraryAction("导入新文稿", true) {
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
                !backup -> {
                    LeafGroup {
                        LeafMenu("导入文字", detail = "TXT 或 Markdown，最大 12 MiB。") { selectFile(ImportType.MARKDOWN) }
                        LeafMenu("导入 Eta 会话", detail = "仅读取备份中的会话文字，最大 12 MiB。") { selectFile(ImportType.ETA) }
                        LeafMenu("导出本篇", click = onExport)
                        if (onBatch != null) LeafMenu("多选与导出", click = onBatch)
                        LeafMenu("文稿库备份", detail = "加密备份与恢复，包含历史版本和附件。") {
                            status = ""
                            backup = true
                        }
                    }
                    LibraryNote("新导入的文字默认关闭学习。凭据、任务和工具记录不会迁入。")
                }
                else -> {
                    CollectionHeading("备份口令")
                    CollectionPanel(true, true) {
                    LibraryNote("导出时设置至少 8 位独立口令，恢复时输入原口令。忘记口令将无法恢复。")
                    val colors = MiuixTheme.colorScheme
                    BasicTextField(
                        value = pass, onValueChange = { pass = it; status = "" }, singleLine = true,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
                            .background(Ink.current.field, RoundedCornerShape(12.dp))
                            .heightIn(min = 48.dp).semantics { contentDescription = "备份口令" },
                        textStyle = TextStyle(color = colors.onSurface, fontSize = 18.sp),
                        cursorBrush = SolidColor(colors.primary), visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        decorationBox = { inner ->
                            Box(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                                if (pass.isEmpty()) Text("输入口令", color = Ink.current.muted)
                                inner()
                            }
                        },
                    )
                    LibraryRow {
                        LibraryAction("加密导出", pass.length >= 8) {
                            if (pass.length >= 8) runCatching { request.saving = true; saveBackup.launch("Mean-${LocalDate.now()}.mean") }
                                .onFailure { request.saving = false; status = "无法选择保存位置，请检查系统文件管理器。" }
                            else status = "口令至少需要 8 位。"
                        }
                        LibraryAction("恢复备份") {
                            if (pass.length >= 8) selectFile(ImportType.MEAN)
                            else status = "请输入原备份口令。"
                        }
                    }
                    }
                    CollectionHeading("备份范围")
                    CollectionPanel(true, true) {
                        LibraryNote("包含正文、历史、作品、回答、回收站和附件。凭据、定时任务和独立人格记忆不会备份。")
                        LibraryNote("每篇文稿连同历史最多 32 MiB，每份附件原件最多 96 MiB。")
                    }
                }
            }
        }
    }
}
