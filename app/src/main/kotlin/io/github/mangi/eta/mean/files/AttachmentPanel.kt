package io.github.mangi.eta.mean.files

import io.github.mangi.eta.mean.engine.inlineCaption

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.mangi.eta.mean.Reply
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** This is the only conversation-shaped surface. The parent owns both the document and the run. */
@Composable
internal fun AttachmentPanel(
    store: AttachmentStore,
    paperId: String,
    replies: List<Reply>,
    onAsk: (String) -> Unit,
    onInsert: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val all by store.items.collectAsState()
    val notices by store.notices.collectAsState()
    val request by store.requestedPreview.collectAsState()
    val files = all.filter { it.paperId == paperId }
    val chats = replies.filter { it.chat }
    val colors = MiuixTheme.colorScheme
    var pickerPaper by remember { mutableStateOf(paperId) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) store.importShared(pickerPaper, uris, null)
    }
    key(paperId) {
        var question by remember { mutableStateOf("") }
        var preview by remember { mutableStateOf<Pair<String, Int>?>(null) }
        var quote by remember { mutableStateOf<SourceContext?>(null) }
        var previewing by remember { mutableStateOf(false) }
        val list = rememberLazyListState()
        LaunchedEffect(request) {
            val reference = request ?: return@LaunchedEffect
            if (files.any { it.id == reference.first }) {
                preview = reference
                store.consumePreview(reference)
            }
        }
        val focused = files.firstOrNull { it.id == preview?.first }
        val selected = files.filter { it.selected }
        val canSend = enabled && question.isNotBlank() && chats.none { it.streaming } &&
            (files.isEmpty() || selected.isNotEmpty())
        val notice = notices[paperId] ?: notices[""]
        val mayPreview = canSend && selected.isNotEmpty() && selected.all { it.usable }
        LaunchedEffect(question, selected) { quote = null; previewing = false }
        LaunchedEffect(previewing, question, selected) {
            if (previewing && mayPreview) {
                quote = store.prepare(paperId, question.trim())
                previewing = false
            }
        }
        LaunchedEffect(chats.lastOrNull()?.id) {
            if (chats.isNotEmpty()) list.scrollToItem(files.size + chats.lastIndex)
        }
        Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (focused != null) {
                AttachmentPreview(store, focused, preview?.second ?: 0, onInsert, Modifier.weight(1f)) { preview = null }
                return@Column
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Label(if (files.isEmpty()) "附件与讨论" else "允许引用 ${selected.size} / ${files.size}",
                    Modifier.weight(1f), strong = true)
                Action("添加文件") { pickerPaper = paperId; picker.launch(arrayOf("*/*")) }
            }
            notice?.let {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Label(it, Modifier.weight(1f))
                    Action("知道了") { store.dismissNotice(paperId) }
                }
            }
            LazyColumn(state = list, modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(files, key = { "file-${it.id}" }) { attachment ->
                    AttachmentRow(attachment, store) { preview = attachment.id to 0 }
                }
                if (files.isEmpty() && chats.isEmpty()) item {
                    Label("从其他应用分享内容，或添加本机文件。在这里讨论，想留下的句子再放回文稿。")
                }
                items(chats, key = { "reply-${it.id}" }) { reply ->
                    FileExchange(reply, files, onInsert) { id, index -> preview = id to index }
                }
                val context = quote
                if (context != null) item {
                    Column(Modifier.background(colors.onSurface.copy(alpha = 0.04f), RoundedCornerShape(14.dp)).padding(12.dp)) {
                        Label("按当前问题检索的摘录 · 发送前会重新核对权限", strong = true)
                        val text = remember(context) {
                            context.content.lineSequence().drop(1).mapNotNull { line ->
                                val data = runCatching { Json.decodeFromString<Map<String, String>>(line) }.getOrNull()
                                    ?: return@mapNotNull null
                                "${data["文件"]} · ${data["位置"]}\n${data["原文"]}"
                            }.joinToString("\n\n")
                        }
                        SelectionContainer { Label(text.ifEmpty { "当前没有可用资料" }) }
                        Action("收起摘录") { quote = null }
                    }
                }
            }
            LaunchedEffect(quote) {
                if (quote != null) list.scrollToItem(files.size + chats.size)
            }
            if (files.isNotEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Label(when {
                        !enabled -> "AI 已暂停，仍可查看本机附件"
                        selected.isEmpty() -> "允许引用后，图片或相关摘录将随主动提问发送。重启后需重新授权。"
                        selected.any { it.busy } -> "资料解析中，提问会等待选中资料就绪"
                        selected.any { it.vision } -> "主动提问会发送 ${selected.count { it.vision }} 张图片的压缩副本。仅 OCR 只发送识别文字。"
                        else -> "上方文稿和这里共用已选资料，取消可停止后续引用。"
                    }, Modifier.weight(1f))
                    if (mayPreview) Action(if (previewing) "检索中" else "预览摘录", !previewing) { previewing = true }
                }
            }
            Row(Modifier.fillMaxWidth().background(colors.onSurface.copy(alpha = 0.055f), RoundedCornerShape(20.dp))
                .padding(start = 14.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                BasicTextField(value = question, onValueChange = { question = it.prefixSafely(8000) },
                    modifier = Modifier.weight(1f).padding(vertical = 10.dp), maxLines = 4,
                    textStyle = MiuixTheme.textStyles.body1.copy(color = colors.onSurface, fontSize = 16.sp),
                    cursorBrush = SolidColor(colors.primary),
                    decorationBox = { field ->
                        Box {
                            if (question.isEmpty()) Label(if (files.isEmpty()) "继续讨论…" else "围绕资料提问…")
                            field()
                        }
                    })
                Action("发送", canSend) { onAsk(question.trim()); question = "" }
            }
        }
    }
}

@Composable
private fun AttachmentRow(file: Attachment, store: AttachmentStore, onPreview: () -> Unit) {
    var confirm by remember(file.id) { mutableStateOf(false) }
    var voice by remember(file.id) { mutableStateOf(false) }
    var denied by remember(file.id) { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        denied = !granted
        if (granted) store.transcribe(file.id)
    }
    val color = MiuixTheme.colorScheme
    val size = android.text.format.Formatter.formatShortFileSize(androidx.compose.ui.platform.LocalContext.current, file.size)
    Column(Modifier.fillMaxWidth().background(if (file.selected) color.primary.copy(alpha = 0.08f)
        else color.onSurface.copy(alpha = 0.04f), RoundedCornerShape(16.dp)).padding(horizontal = 12.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).clickable(enabled = file.usable || file.state == AttachmentState.STORED,
                role = Role.Button, onClickLabel = "预览原文", onClick = onPreview)) {
                Text(text = file.name, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = color.onSurface, style = MiuixTheme.textStyles.body1.copy(fontSize = 15.sp))
                Label(if (file.size > 0) "${file.label} · $size" else file.label)
            }
            if (file.busy || file.usable) Action(if (file.selected) "取消引用" else "允许引用") { store.select(file.id, !file.selected) }
        }
        if (file.note.isNotBlank()) Label(file.note)
        if (file.picture && !file.busy) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Label(if (file.ocrOnly) "仅 OCR · 发送文字" else "视觉 · 发送图片", Modifier.weight(1f), strong = true)
                Action(if (file.ocrOnly) "切换为图片" else "切换为仅 OCR") { store.setOcrOnly(file.id, !file.ocrOnly) }
            }
        }
        if (denied) Label("未获得系统语音权限，保留原件。")
        if (voice) Label("使用系统本机语音识别处理开头最多 90 秒。该服务需要麦克风权限，部分设备可能打开麦克风。仅接受读取了音轨的结果。")
        if (confirm) Label("移除本机副本和索引，原文件及已保存的回答不受影响。")
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (voice) {
                Action("取消") { voice = false }
                Action("允许本机听写") { voice = false; permission.launch(android.Manifest.permission.RECORD_AUDIO) }
            } else if (confirm) {
                Action("保留") { confirm = false }
                Action("确认移除") { store.remove(file.id) }
            } else {
                if (file.usable || file.state == AttachmentState.STORED) Action("预览") { onPreview() }
                if (file.media && !file.busy && file.fingerprint.isNotBlank()) Action("听写") { voice = true }
                if (file.fingerprint.isNotBlank() && !file.busy && file.state != AttachmentState.READY) {
                    Action(if (file.usable) "深入解析" else "重试") { store.retry(file.id) }
                }
                Action(if (file.busy) "取消导入" else "移除") { confirm = true }
            }
        }
    }
}

@Composable
private fun AttachmentPreview(
    store: AttachmentStore, file: Attachment, target: Int, onInsert: (String) -> Unit,
    modifier: Modifier, onBack: () -> Unit,
) {
    BackHandler(onBack = onBack)
    val saveCopy = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { destination ->
        if (destination != null) {
            store.exportOriginal(file.paperId, file.id, destination)
            onBack()
        }
    }
    val state = rememberLazyListState()
    var parts by remember(file.id) { mutableStateOf<List<Passage>?>(null) }
    var image by remember(file.id) { mutableStateOf<ImageBitmap?>(null) }
    var page by remember(file.id) { mutableStateOf<Int?>(null) }
    LaunchedEffect(file.id, file.state, target) {
        val loaded = try { store.preview(file.id) }
            catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() }
        parts = loaded
        page = loaded.getOrNull(target)?.pageNumber()
        if (loaded.isNotEmpty()) state.scrollToItem(target.coerceIn(0, loaded.lastIndex))
    }
    LaunchedEffect(file.id, page) {
        image = null
        image = store.imagePreview(file.id, page)?.asImageBitmap()
    }
    Column(modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Action("返回") { onBack() }
            Text(text = file.name, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                color = MiuixTheme.colorScheme.onSurface)
            Action("另存") { saveCopy.launch(displayName(file.name)) }
            if (page != null && image != null) Action("收起原页") { page = null }
            if (page == null && image != null) Action("插入图片") {
                val caption = inlineCaption(parts?.firstOrNull()?.text.orEmpty().substringBefore("，未识别"), "图片")
                store.select(file.id, true)
                onInsert("![$caption](mean://${file.id})\n")
            }
        }
        image?.let { bitmap ->
            Image(bitmap = bitmap, contentDescription = page?.let { "第 $it 页原件" } ?: file.name,
                modifier = Modifier.fillMaxWidth().weight(1f))
        }
        val loaded = parts
        if (loaded == null) Label("正在读取…")
        else if (loaded.isEmpty()) Label(file.note.ifBlank { "没有可预览的文字" })
        else LazyColumn(state = state, modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            items(loaded.size) { index ->
                val part = loaded[index]
                Column(Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Label(part.location, Modifier.weight(1f), strong = index == target)
                        part.pageNumber()?.let { n -> Action("原页") { page = n } }
                        Action("引用") { onInsert("> " + part.text.replace("\n", "\n> ") + "\n——${file.name} · ${part.location}") }
                    }
                    SelectionContainer { Text(text = part.text, color = MiuixTheme.colorScheme.onSurface,
                        style = MiuixTheme.textStyles.body1.copy(fontSize = 16.sp, lineHeight = 26.sp)) }
                }
            }
        }
    }
}

private fun Passage.pageNumber() = Regex("^第 (\\d+) 页").find(location)?.groupValues?.get(1)?.toIntOrNull()

@Composable
private fun FileExchange(reply: Reply, files: List<Attachment>, onInsert: (String) -> Unit, onPreview: (String, Int) -> Unit) {
    val colors = MiuixTheme.colorScheme
    val insert by rememberUpdatedState(onInsert)
    var drag by remember { mutableFloatStateOf(0f) }
    var ready by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(text = reply.question, color = colors.onSurface,
            modifier = Modifier.align(Alignment.End).background(colors.primary.copy(alpha = 0.09f),
                RoundedCornerShape(16.dp, 16.dp, 4.dp, 16.dp)).padding(horizontal = 14.dp, vertical = 10.dp))
        val answer = reply.error.ifBlank { reply.text }
        SelectionContainer {
            Text(text = answer + if (reply.streaming) " ▍" else "", color = colors.onSurface,
                style = MiuixTheme.textStyles.body1.copy(fontSize = 16.sp, lineHeight = 25.sp))
        }
        val sources = remember(reply.sources) {
            reply.sources.mapNotNull { AttachmentIndex.marker.find(it) }.distinctBy { it.value }
        }
        var expanded by remember(reply.id) { mutableStateOf(false) }
        if (sources.size > 1) Action(if (expanded) "收起参考片段" else "查看 ${sources.size} 条参考片段") { expanded = !expanded }
        if (sources.size == 1 || expanded) sources.forEach { match ->
            val item = files.firstOrNull { it.referenceId == match.groupValues[1] }
            val n = (match.groupValues[2].toIntOrNull() ?: 0) - 1
            if (item == null || !item.usable || n !in 0 until item.count) Label("来源已移除或失效")
            else {
                val full = reply.sources.firstOrNull { it.startsWith(match.value) }?.removePrefix(match.value)?.trim()
                Action(full ?: "${item.name} · 片段 ${n + 1}") { onPreview(item.id, n) }
            }
        }
        if (!reply.streaming && reply.error.isBlank() && reply.text.isNotBlank()) {
            Box(Modifier.graphicsLayer { translationY = drag }.pointerInput(reply.id, reply.text) {
                val threshold = 64.dp.toPx()
                detectDragGesturesAfterLongPress(
                    onDragCancel = { drag = 0f; ready = false },
                    onDragEnd = { if (ready) insert(reply.text); drag = 0f; ready = false },
                ) { change, offset ->
                    change.consume()
                    drag = (drag + offset.y).coerceIn(-threshold * 1.5f, 0f)
                    ready = drag <= -threshold
                }
            }) {
                Action(if (ready) "松开插入" else "插入正文") { onInsert(reply.text) }
            }
        }
    }
}

@Composable
private fun Action(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    Box(Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).clip(RoundedCornerShape(14.dp))
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center) {
        Text(text = label, color = if (enabled) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurface.copy(alpha = 0.5f),
            style = MiuixTheme.textStyles.body1.copy(fontSize = 14.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Label(text: String, modifier: Modifier = Modifier, strong: Boolean = false) {
    Text(text = text, modifier = modifier, color = MiuixTheme.colorScheme.onSurface.copy(alpha = if (strong) 1f else 0.72f),
        style = MiuixTheme.textStyles.body1.copy(fontSize = if (strong) 15.sp else 13.sp, lineHeight = 20.sp))
}
