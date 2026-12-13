package io.github.mangi.eta.mean.files

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.mangi.eta.mean.Reply
import io.github.mangi.eta.mean.engine.inlineCaption
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

// Outlines use the same 24-unit grid as the paper toolbar. Their labels belong to the touch targets.
private enum class Glyph(val path: String) {
    IMAGE("M6 3.5H18Q21 3.5 21 6.5V17.5Q21 20.5 18 20.5H6Q3 20.5 3 17.5V6.5Q3 3.5 6 3.5ZM3 16L8 11L13 16L16.5 12.5L21 17M16 7A1.3 1.3 0 1 1 15.99 7"),
    FILE("M6 3H14L20 9V19Q20 21 18 21H6Q4 21 4 19V5Q4 3 6 3ZM14 3V9H20M8 13H16M8 17H13"),
    LINK("M9 15L15 9M10 6L12 4A5.7 5.7 0 0 1 20 12L18 14M14 18L12 20A5.7 5.7 0 0 1 4 12L6 10"),
    NEXT("M9 5L16 12L9 19"), CLOSE("M5 5L19 19M19 5L5 19"),
    ADD("M4 12H20M12 4V20"), UP("M12 20V4M5 11L12 4L19 11"), CHECK("M4 12L9.5 17.5L20 6.5"),
    MORE("M4 12L4.5 12M12 12L12.5 12M20 12L20.5 12"),
    INSERT("M6 16V5Q6 3 8 3H16Q18 3 18 5V16M3 15V19Q3 21 5 21H19Q21 21 21 19V15M9 8H15M9 12H13"),
}

@Composable
private fun Symbol(icon: Glyph, tint: Color, side: Int = 21) {
    Spacer(Modifier.size(side.dp).drawWithCache {
        val path = PathParser().parsePathString(icon.path).toPath()
        val outline = Stroke(width = if (icon == Glyph.MORE) 3f else 1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        onDrawBehind {
            scale(size.minDimension / 24f, pivot = Offset.Zero) { drawPath(path, tint, style = outline) }
        }
    })
}

@Composable
private fun IconAction(label: String, icon: Glyph, enabled: Boolean = true, click: () -> Unit) {
    val colors = MiuixTheme.colorScheme
    val send = icon == Glyph.UP
    Box(Modifier.size(48.dp).clip(CircleShape).semantics { contentDescription = label }
        .clickable(enabled = enabled, role = Role.Button, onClick = click), contentAlignment = Alignment.Center) {
        if (send) {
            Box(Modifier.size(34.dp).background(colors.primary.copy(alpha = if (enabled) 1f else .1f), CircleShape),
                contentAlignment = Alignment.Center) {
                Symbol(icon, if (enabled) colors.surface else colors.onSurfaceSecondary)
            }
        } else Symbol(icon, colors.onSurface)
    }
}

@Composable
private fun SourceRow(icon: Glyph, title: String, detail: String, pick: () -> Unit) {
    val colors = MiuixTheme.colorScheme
    Row(Modifier.fillMaxWidth().heightIn(min = 76.dp).clip(RoundedCornerShape(12.dp))
        .clickable(role = Role.Button, onClick = pick).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(17.dp)) {
        Symbol(icon, colors.onSurface)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, color = colors.onSurface,
                style = MiuixTheme.textStyles.body1.copy(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium))
            Label(detail)
        }
        Symbol(Glyph.NEXT, colors.onSurfaceSecondary, 16)
    }
}

@Composable
private fun SourceChooser(onPhotos: () -> Unit, onFiles: () -> Unit, onLink: (() -> Unit)?, close: () -> Unit) {
    val colors = MiuixTheme.colorScheme
    BackHandler(onBack = close)
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("添加资料", Modifier.weight(1f).semantics { heading() }, color = colors.onSurface,
                style = MiuixTheme.textStyles.body1.copy(fontSize = 21.sp, lineHeight = 30.sp, fontWeight = FontWeight.SemiBold))
            IconAction("回到共读", Glyph.CLOSE, click = close)
        }
        SourceRow(Glyph.IMAGE, "图片", "从系统相册选择", onPhotos)
        SourceRow(Glyph.FILE, "文件", "选择可引用的文档", onFiles)
        if (onLink != null) SourceRow(Glyph.LINK, "链接", "粘贴网址后确认是否读取", onLink)
        Spacer(Modifier.fillMaxWidth().height(1.dp).background(colors.onSurface.copy(alpha = .12f)))
        Label("添加后可以预览，确认发送时再交给模型。", Modifier.padding(vertical = 16.dp))
    }
}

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
    onLink: (() -> Unit)? = null,
) {
    val all by store.items.collectAsState()
    val notices by store.notices.collectAsState()
    val request by store.requestedPreview.collectAsState()
    val files = remember(all, paperId) { all.filter { it.paperId == paperId } }
    val chats = remember(replies) { replies.filter { it.chat } }
    val colors = MiuixTheme.colorScheme
    // The picker can return after a document change. Never bind its result to the new paper.
    var pickerPaper by rememberSaveable { mutableStateOf<String?>(null) }
    fun accept(uris: List<android.net.Uri>) {
        val source = pickerPaper ?: return
        pickerPaper = null
        if (uris.isNotEmpty()) store.importShared(source, uris, null)
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments(), ::accept)
    val photos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(), ::accept)
    key(paperId) {
        var adding by rememberSaveable(paperId) { mutableStateOf(files.isEmpty() && chats.isEmpty()) }
        var question by remember { mutableStateOf("") }
        var preview by remember { mutableStateOf<Pair<String, Int>?>(null) }
        var quote by remember { mutableStateOf<SourceContext?>(null) }
        var previewing by remember { mutableStateOf(false) }
        val list = rememberLazyListState()
        var previousCount by remember { mutableStateOf(files.size) }
        var lastChat by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(files.size) { if (files.size > previousCount) adding = false }
        LaunchedEffect(request, files) {
            val reference = request ?: return@LaunchedEffect
            if (files.any { it.id == reference.first }) {
                preview = reference
                store.consumePreview(reference)
            }
        }
        val focused = files.firstOrNull { it.id == preview?.first }
        val selected = remember(files) { files.filter { it.selected } }
        val imageCount = selected.count { it.vision }
        val canSend = enabled && question.isNotBlank() && chats.none { it.streaming } && imageCount <= 4 &&
            (files.isEmpty() || selected.isNotEmpty())
        val notice = notices[paperId] ?: notices[""]
        val mayPreview = canSend && selected.isNotEmpty() && selected.all { it.usable }
        LaunchedEffect(question, selected, enabled) { quote = null; previewing = false }
        LaunchedEffect(previewing, question, selected, mayPreview) {
            if (previewing && mayPreview) {
                quote = store.prepare(paperId, question.trim())
                previewing = false
            } else if (previewing) previewing = false
        }
        Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (focused != null) {
                key(focused.id) { AttachmentPreview(store, focused, preview?.second ?: 0, onInsert, Modifier.weight(1f)) { preview = null } }
                return@Column
            }
            if (adding) {
                SourceChooser(
                    onPhotos = {
                        pickerPaper = paperId
                        photos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        adding = false
                    },
                    onFiles = { pickerPaper = paperId; picker.launch(arrayOf("*/*")); adding = false },
                    onLink = onLink?.let { open -> { adding = false; open() } },
                    close = { adding = false },
                )
                return@Column
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                val title = when {
                    files.isEmpty() -> "说说话"
                    selected.isEmpty() -> "选一份想一起读的资料"
                    selected.size == 1 -> "共读 · ${selected.first().name}"
                    else -> "共读 ${selected.size} 份资料"
                }
                Text(title, Modifier.weight(1f).semantics { heading() }, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = colors.onSurface, style = MiuixTheme.textStyles.body1.copy(fontSize = 17.sp, fontWeight = FontWeight.Medium))
                IconAction("添加资料", Glyph.ADD) { adding = true }
            }
            val offset = if (notice == null) 0 else 1
            LaunchedEffect(chats.lastOrNull()?.id, files.size, notice) {
                val lastId = chats.lastOrNull()?.id
                when {
                    notice != null -> list.scrollToItem(0)
                    files.size > previousCount -> list.scrollToItem(previousCount)
                    lastId != null && lastId != lastChat && quote == null -> list.scrollToItem(files.size + chats.lastIndex)
                }
                previousCount = files.size
                lastChat = lastId
            }
            LazyColumn(state = list, modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (notice != null) item(key = "notice", contentType = "notice") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Label(notice, Modifier.weight(1f))
                        Action("知道了") { store.dismissNotice(paperId) }
                    }
                }
                items(files, key = { "file-${it.id}" }, contentType = { "file" }) { attachment ->
                    AttachmentRow(attachment, store) { preview = attachment.id to 0 }
                }
                if (files.isEmpty() && chats.isEmpty()) item(key = "empty", contentType = "empty") {
                    Label("这里说的话会留在纸边。想放进正文时，再选那一句。")
                }
                items(chats, key = { "reply-${it.id}" }, contentType = { "chat" }) { reply ->
                    FileExchange(reply, files, onInsert) { id, index -> preview = id to index }
                }
                val context = quote
                if (context != null) item(key = "excerpt", contentType = "excerpt") {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Label("这次会参考的片段", strong = true)
                        Label("发送前会重新核对引用权限。")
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
                if (quote != null) list.scrollToItem(offset + files.size + chats.size)
            }
            if (files.isNotEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Label(when {
                        !enabled -> "已暂停回应，仍可在本机阅读。"
                        selected.isEmpty() -> "允许引用后，图片或摘录会随提问发送。重启后需重新授权。"
                        imageCount > 4 -> "每次最多发送 4 张图片。请取消部分引用，或改为只发文字。"
                        imageCount > 0 -> "提问时会发送 $imageCount 张压缩图片及摘录。可切换为只发文字。"
                        selected.any { it.busy } -> "还在读资料，解析完成后再发送摘录。"
                        else -> "纸面和这里共用已选资料。提问时会发送相关摘录。"
                    }, Modifier.weight(1f))
                    if (mayPreview) Action(if (previewing) "检索中" else "预览摘录", !previewing) { previewing = true }
                }
            }
            Spacer(Modifier.fillMaxWidth().height(1.dp).background(colors.onSurface.copy(alpha = .13f)))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                val prompt = when {
                    !enabled -> "已暂停回应"
                    chats.isNotEmpty() -> "接着说…"
                    files.isEmpty() -> "想说点什么…"
                    else -> "想一起读哪一段…"
                }
                BasicTextField(value = question, onValueChange = { question = it.prefixSafely(8000) },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).semantics { contentDescription = "共读对话" }, maxLines = 4,
                    textStyle = MiuixTheme.textStyles.body1.copy(color = colors.onSurface, fontSize = 16.sp),
                    cursorBrush = SolidColor(colors.primary),
                    decorationBox = { field ->
                        Box(Modifier.fillMaxWidth().padding(vertical = 10.dp), contentAlignment = Alignment.CenterStart) {
                            if (question.isEmpty()) Label(prompt)
                            field()
                        }
                    })
                IconAction("发送", Glyph.UP, canSend) { onAsk(question.trim()); question = "" }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AttachmentRow(file: Attachment, store: AttachmentStore, onPreview: () -> Unit) {
    var confirm by remember(file.id) { mutableStateOf(false) }
    var voice by remember(file.id) { mutableStateOf(false) }
    var details by remember(file.id) { mutableStateOf(false) }
    var denied by remember(file.id) { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        denied = !granted
        if (granted) store.transcribe(file.id)
    }
    val color = MiuixTheme.colorScheme
    val size = android.text.format.Formatter.formatShortFileSize(androidx.compose.ui.platform.LocalContext.current, file.size)
    val canOpen = file.usable || file.state == AttachmentState.STORED
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).heightIn(min = 58.dp).clickable(enabled = canOpen,
                role = Role.Button, onClickLabel = "预览原文", onClick = onPreview),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Symbol(if (file.picture) Glyph.IMAGE else Glyph.FILE, if (file.selected) color.primary else color.onSurfaceSecondary)
                Column(Modifier.weight(1f)) {
                    Text(text = file.name, maxLines = if (details) 3 else 1, overflow = TextOverflow.Ellipsis,
                        color = color.onSurface, style = MiuixTheme.textStyles.body1.copy(fontSize = 15.sp))
                    Label(if (file.size > 0) "${file.label} · $size" else file.label)
                }
            }
            if (file.busy || file.usable) {
                Row(Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).semantics { contentDescription = "允许引用${file.name}" }
                    .toggleable(file.selected, role = Role.Checkbox) { store.select(file.id, it) }
                    .padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (file.selected) Symbol(Glyph.CHECK, color.primary, 16)
                    Text(if (file.selected) "已选" else "允许引用", color = color.primary,
                        style = MiuixTheme.textStyles.body1.copy(fontSize = 14.sp))
                }
            }
            IconAction(if (details) "收起${file.name}的操作" else "管理${file.name}", Glyph.MORE) {
                details = !details
                confirm = false
                voice = false
            }
        }
        if (file.note.isNotBlank() && (details || file.state != AttachmentState.READY)) Label(file.note)
        if (file.picture && !file.busy && (details || file.selected)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Label(if (file.ocrOnly) "只发送识别文字" else "发送压缩图片", Modifier.weight(1f))
                Action(if (file.ocrOnly) "改发图片" else "只发文字") { store.setOcrOnly(file.id, !file.ocrOnly) }
            }
        }
        if (denied) Label("未获得系统语音权限，保留原件。")
        if (voice) Label("使用系统本机语音识别处理开头最多 90 秒。该服务需要麦克风权限，部分设备可能打开麦克风。仅接受读取了音轨的结果。")
        if (confirm) Label("移除本机副本和索引，原文件及已保存的回答不受影响。")
        if (details) FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (voice) {
                Action("取消") { voice = false }
                Action("允许本机听写") { voice = false; permission.launch(android.Manifest.permission.RECORD_AUDIO) }
            } else if (confirm) {
                Action("保留") { confirm = false }
                Action("确认移除") { store.remove(file.id) }
            } else {
                if (canOpen) Action("预览") { onPreview() }
                if (file.media && !file.busy && file.fingerprint.isNotBlank()) Action("听写") { voice = true }
                if (file.fingerprint.isNotBlank() && !file.busy && file.state != AttachmentState.READY) {
                    Action(if (file.usable) "深入解析" else "重试") { store.retry(file.id) }
                }
                Action(if (file.busy) "取消导入" else "移除") { confirm = true }
            }
        }
        Spacer(Modifier.fillMaxWidth().height(1.dp).background(color.onSurface.copy(alpha = .10f)))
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
    LaunchedEffect(file.id, file.state, file.indexVersion, target) {
        val loaded = try { store.preview(file.id) }
            catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() }
        parts = loaded
        page = loaded.getOrNull(target)?.pageNumber()
        if (loaded.isNotEmpty()) state.scrollToItem(target.coerceIn(0, loaded.lastIndex))
    }
    LaunchedEffect(file.id, file.state, file.indexVersion, page) {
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
            items(loaded.size, key = { "${file.referenceId}-$it" }, contentType = { "passage" }) { index ->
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
    val type = MiuixTheme.textStyles.body1.copy(fontSize = 17.sp, lineHeight = 29.sp, fontFamily = FontFamily.Serif)
    Column(Modifier.fillMaxWidth().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SelectionContainer {
            Text(text = reply.question, color = colors.onSurface, style = type,
                modifier = Modifier.semantics { stateDescription = "我说" })
        }
        val answer = reply.error.ifBlank { reply.text }
        val accent = if (reply.error.isBlank()) io.github.mangi.eta.mean.shell.Ink.current.partner else colors.onSurfaceSecondary
        // Only paint the live cursor. Selecting the answer never copies a cursor character.
        var cursor by remember(reply.id) { mutableStateOf<Rect?>(null) }
        SelectionContainer {
            BasicText(text = answer, onTextLayout = { layout ->
                if (reply.streaming) cursor = layout.getCursorRect(answer.length)
            },
                modifier = Modifier.fillMaxWidth().semantics {
                    stateDescription = when {
                        reply.error.isNotBlank() -> "未能回应"
                        reply.streaming -> "正在回应"
                        else -> "伙伴回应"
                    }
                }.drawBehind {
                    val stroke = 2.dp.toPx()
                    if (!reply.streaming) {
                        drawLine(accent, Offset(stroke / 2, 6.sp.toPx()), Offset(stroke / 2, 22.sp.toPx()), stroke, StrokeCap.Round)
                    }
                }.padding(start = 11.dp).drawBehind {
                    if (reply.streaming) cursor?.let { rect ->
                        val x = rect.left.coerceAtMost(size.width - 1.dp.toPx())
                        val half = 8.sp.toPx()
                        drawLine(accent, Offset(x, rect.center.y - half), Offset(x, rect.center.y + half), 2.dp.toPx(), StrokeCap.Round)
                    }
                }, style = type.copy(color = accent))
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
                if (ready) Label("松开写进正文", Modifier.background(colors.surface, RoundedCornerShape(12.dp)).padding(12.dp))
                else IconAction("写进正文", Glyph.INSERT) { onInsert(reply.text) }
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
