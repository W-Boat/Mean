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
import androidx.compose.runtime.SideEffect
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.mangi.eta.mean.Reply
import io.github.mangi.eta.mean.engine.inlineCaption
import io.github.mangi.eta.mean.shell.AnswerBody
import io.github.mangi.eta.mean.shell.Ink
import io.github.mangi.eta.mean.shell.presentAnswer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

// Outlines use the same 24-unit grid as the paper toolbar. Their labels belong to the touch targets.
private enum class Glyph(val path: String) {
    IMAGE("M6 3.5H18Q21 3.5 21 6.5V17.5Q21 20.5 18 20.5H6Q3 20.5 3 17.5V6.5Q3 3.5 6 3.5ZM3 16L8 11L13 16L16.5 12.5L21 17M16 7A1.3 1.3 0 1 1 15.99 7"),
    FILE("M6 3H14L20 9V19Q20 21 18 21H6Q4 21 4 19V5Q4 3 6 3ZM14 3V9H20M8 13H16M8 17H13"),
    LINK("M9 15L15 9M10 6L12 4A5.7 5.7 0 0 1 20 12L18 14M14 18L12 20A5.7 5.7 0 0 1 4 12L6 10"),
    NEXT("M9 5L16 12L9 19"), CLOSE("M5 5L19 19M19 5L5 19"),
    UP("M12 20V4M5 11L12 4L19 11"), CHECK("M4 12L9.5 17.5L20 6.5"),
    MORE("M4 12L4.5 12M12 12L12.5 12M20 12L20.5 12"),
    INSERT("M6 16V5Q6 3 8 3H16Q18 3 18 5V16M3 15V19Q3 21 5 21H19Q21 21 21 19V15M9 8H15M9 12H13"),
    STOP("M5 5H19V19H5Z"),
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
                Symbol(icon, if (enabled) colors.onPrimary else colors.onSurfaceSecondary)
            }
        } else Symbol(icon, colors.onSurface)
    }
}

@Composable
private fun SourceRow(icon: Glyph, title: String, detail: String, pick: () -> Unit) {
    val colors = MiuixTheme.colorScheme
    Row(Modifier.fillMaxWidth().heightIn(min = 62.dp).clip(RoundedCornerShape(12.dp))
        .clickable(role = Role.Button, onClick = pick).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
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
private fun Sources(onPhotos: () -> Unit, onFiles: () -> Unit, onLink: (() -> Unit)?) {
    SourceRow(Glyph.IMAGE, "图片", "从相册选择，可只引用文字", onPhotos)
    SourceRow(Glyph.FILE, "文件", "从本机或云盘选择文档、音频或视频", onFiles)
    if (onLink != null) SourceRow(Glyph.LINK, "插入链接", "可同时读取网页并保存摘录", onLink)
    Label("图片和文件先存到本机。允许引用后，纸面提问和共读会共用这些资料。", Modifier.padding(vertical = 10.dp))
}

/** Keep the last frame during a drag without leaving a collector running on another page. */
@Composable
private fun <T : Any> StateFlow<T>.whileReading(active: Boolean): T? {
    var snapshot by remember(this) { mutableStateOf<T?>(null) }
    if (active) LaunchedEffect(this) { this@whileReading.collect { snapshot = it } }
    return snapshot
}

/** The parent owns the document, the run and navigation back to the reference card. */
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
    active: Boolean = true,
    privateEdits: Boolean = false,
    draft: androidx.compose.runtime.MutableState<String>,
    onStop: ((String) -> Unit)? = null,
    onAskChecked: ((String) -> Boolean)? = null,
    onInsertReply: ((String, String) -> Unit)? = null,
) {
    var question by draft
    val all = store.items.whileReading(active)
    val notices = store.notices.whileReading(active).orEmpty()
    if (all == null) {
        Column(modifier.fillMaxWidth()) { Label("图片、文件与链接", Modifier.padding(vertical = 12.dp)) }
        return
    }
    val request = if (active) store.requestedPreview.collectAsState().value else null
    val files = remember(all, paperId) { all.filter { it.paperId == paperId } }
    val chats = remember(replies) { replies.filter { it.chat } }
    val colors = MiuixTheme.colorScheme
    val context = LocalContext.current
    // The picker can return after a document change. Never bind its result to the new paper.
    var pickerPaper by rememberSaveable { mutableStateOf<String?>(null) }
    fun accept(uris: List<android.net.Uri>) {
        val source = pickerPaper ?: return
        pickerPaper = null
        if (uris.isNotEmpty()) store.importShared(source, uris, null)
    }
    val picker = if (active) rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments(), ::accept) else null
    val photos = if (active) rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(), ::accept) else null
    var pickerError by remember(paperId) { mutableStateOf<String?>(null) }
    fun pick(launch: () -> Unit) {
        if (!active || pickerPaper != null) return
        pickerError = null
        pickerPaper = paperId
        try {
            launch()
        } catch (_: android.content.ActivityNotFoundException) {
            pickerPaper = null
            pickerError = "未找到系统选择器，请从其他应用分享资料。"
        } catch (_: SecurityException) {
            pickerPaper = null
            pickerError = "无法打开系统选择器，请检查系统限制。"
        }
    }
    key(paperId) {
        var editing by remember { mutableStateOf(TextFieldValue()) }
        val value = if (editing.text == question) editing else TextFieldValue(question, TextRange(question.length))
        var adding by rememberSaveable(paperId) { mutableStateOf(false) }
        var transcribing by rememberSaveable { mutableStateOf<String?>(null) }
        var denied by remember { mutableStateOf<String?>(null) }
        val permission = if (active) rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            val id = transcribing
            transcribing = null
            if (id != null && store.items.value.any { it.id == id && it.paperId == paperId }) {
                if (granted) store.transcribe(id) else denied = id
            }
        } else null
        val addPhotos = {
            if (photos != null) {
                pick { photos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
                adding = false
            }
        }
        val addFiles = {
            if (picker != null) {
                pick { picker.launch(arrayOf("*/*")) }
                adding = false
            }
        }
        val addLink = onLink?.let { open -> { adding = false; open() } }
        var preview by rememberSaveable(paperId) { mutableStateOf<Pair<String, Int>?>(null) }
        val list = rememberLazyListState()
        var previousCount by rememberSaveable { mutableStateOf(files.size) }
        var lastChat by rememberSaveable { mutableStateOf<String?>(null) }
        request?.takeIf { ref -> files.any { it.id == ref.first } }?.let { reference ->
            SideEffect {
                adding = false
                preview = reference
                store.consumePreview(reference)
            }
        }
        val focused = files.firstOrNull { it.id == preview?.first }
        val selected = remember(files) { files.filter { it.selected } }
        val imageCount = selected.count { it.vision }
        val running = chats.lastOrNull { it.streaming }
        val canSend = enabled && value.composition == null && question.isNotBlank() && running == null && imageCount <= 4 &&
            (files.isEmpty() || (!privateEdits && selected.isNotEmpty() && selected.all { it.usable }))
        val notice = pickerError ?: notices[paperId] ?: notices[""]
        val mayPreview = canSend && selected.isNotEmpty()
        var quote by remember(question, selected, mayPreview) { mutableStateOf<SourceContext?>(null) }
        var previewing by remember(question, selected, mayPreview) { mutableStateOf(false) }
        if (active && previewing && mayPreview && focused == null && !adding) LaunchedEffect(question, selected) {
            try {
                quote = store.prepare(paperId, question.trim())
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { pickerError = "无法预览摘录，请检查资料或重新解析。" }
            finally { previewing = false }
        }
        Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (focused != null) {
                key(focused.id, preview?.second) { AttachmentPreview(store, focused, preview?.second ?: 0, onInsert, Modifier.weight(1f), active) { preview = null } }
                return@Column
            }
            if (adding) {
                if (active) BackHandler { adding = false }
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Label("添加资料", Modifier.weight(1f).semantics { heading() }, strong = true)
                        IconAction("回到共读", Glyph.CLOSE) { adding = false }
                    }
                    Sources(addPhotos, addFiles, addLink)
                }
                return@Column
            }
            val empty = files.isEmpty() && chats.isEmpty()
            if (!empty) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Label(if (files.isEmpty()) "共读记录" else "已选 ${selected.size} / ${files.size} 份",
                    Modifier.weight(1f).semantics { heading() }, strong = true)
                Action("添加资料") { adding = true }
            }
            val offset = if (notice == null) 0 else 1
            if (active) LaunchedEffect(chats.lastOrNull()?.id, files.size, notice) {
                val lastId = chats.lastOrNull()?.id
                when {
                    notice != null -> list.scrollToItem(0)
                    files.size > previousCount -> list.scrollToItem(previousCount)
                    files.isNotEmpty() && selected.isEmpty() && lastChat == null && lastId != null -> list.scrollToItem(0)
                    lastId != null && lastId != lastChat && quote == null -> list.scrollToItem(files.size + chats.lastIndex)
                }
                previousCount = files.size
                lastChat = lastId
            }
            LazyColumn(state = list, modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (notice != null) item(key = "notice", contentType = "notice") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Label(notice, Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite })
                        Action("知道了") { if (pickerError != null) pickerError = null else store.dismissNotice(paperId) }
                    }
                }
                items(files, key = { "file-${it.id}" }, contentType = { "file" }) { attachment ->
                    val size = remember(context, attachment.size) { android.text.format.Formatter.formatShortFileSize(context, attachment.size) }
                    AttachmentRow(attachment, store, size, enabled && !privateEdits, denied == attachment.id, addFiles,
                        onTranscribe = {
                            if (permission != null && transcribing == null) {
                                denied = null
                                transcribing = attachment.id
                                try { permission.launch(android.Manifest.permission.RECORD_AUDIO) }
                                catch (_: SecurityException) { transcribing = null; denied = attachment.id }
                                catch (_: android.content.ActivityNotFoundException) { transcribing = null; denied = attachment.id }
                            }
                        }, onPreview = { preview = attachment.id to 0 })
                }
                if (empty) item(key = "empty", contentType = "empty") {
                    Column(Modifier.fillMaxWidth()) { Sources(addPhotos, addFiles, addLink) }
                }
                items(chats, key = { "reply-${it.id}" }, contentType = { "chat" }) { reply ->
                    FileExchange(reply, files, onInsert = { part ->
                        if (onInsertReply == null) onInsert(part) else onInsertReply(part, reply.id)
                    }, retry = if (question.isEmpty() && running == null) ({ question = reply.question }) else null,
                        onPreview = { id, index -> preview = id to index })
                }
                val excerpt = quote
                if (excerpt != null) item(key = "excerpt", contentType = "excerpt") {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Label("相关摘录", strong = true)
                        Label("发送前会重新核对引用权限和可用篇幅。")
                        val text = remember(excerpt) {
                            excerpt.content.lineSequence().drop(1).mapNotNull { line ->
                                val data = runCatching { Json.decodeFromString<Map<String, String>>(line) }.getOrNull()
                                    ?: return@mapNotNull null
                                "${data["文件"]} · ${data["位置"]}\n${data["原文"]}"
                            }.joinToString("\n\n")
                        }
                        SelectionContainer { Label(text.ifEmpty { "当前没有可用资料" }) }
                    }
                }
            }
            if (active && quote != null) LaunchedEffect(quote) {
                list.scrollToItem(offset + files.size + chats.size)
            }
            if (files.isNotEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Label(when {
                        privateEdits -> "本稿含独处期间的内容，只在本机阅读资料。"
                        !enabled -> "已暂停回应，仍可在本机阅读。"
                        selected.isEmpty() -> "勾选后，纸面与共读提问会发送图片或摘录。重启后需重选。"
                        imageCount > 4 -> "每次最多发送 4 张图片。请取消部分引用，或改为只发文字。"
                        selected.any { it.busy } -> "正在解析资料，完成后即可提问。"
                        imageCount > 0 -> "提问会附 $imageCount 张压缩图片及摘录。"
                        else -> "提问会附相关摘录。"
                    }, Modifier.weight(1f))
                    if (mayPreview) Action(when {
                        previewing -> "检索中…"
                        quote != null -> "收起摘录"
                        else -> "预览摘录"
                    }, !previewing) { if (quote != null) quote = null else previewing = true }
                }
            }
            Spacer(Modifier.fillMaxWidth().height(1.dp).background(colors.onSurface.copy(alpha = .13f)))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                val prompt = when {
                    !enabled || privateEdits && files.isNotEmpty() -> "已暂停回应"
                    chats.isNotEmpty() -> "接着说…"
                    files.isEmpty() -> "想说点什么…"
                    else -> "想一起读哪一段…"
                }
                BasicTextField(value = value, onValueChange = { updated ->
                    val safe = updated.text.prefixSafely(8000)
                    editing = if (safe == updated.text) updated else updated.copy(text = safe)
                    question = safe
                },
                    enabled = active && enabled && (!privateEdits || files.isEmpty()),
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).semantics { contentDescription = "共读对话" }, maxLines = 4,
                    textStyle = MiuixTheme.textStyles.body1.copy(color = colors.onSurface, fontSize = 16.sp),
                    cursorBrush = SolidColor(colors.primary),
                    decorationBox = { field ->
                        Box(Modifier.fillMaxWidth().padding(vertical = 10.dp), contentAlignment = Alignment.CenterStart) {
                            if (question.isEmpty()) Label(prompt)
                            field()
                        }
                    })
                if (running != null && onStop != null) IconAction("停止共读回答", Glyph.STOP, active) { onStop(running.id) }
                else IconAction("发送", Glyph.UP, active && canSend && !previewing) {
                    if (question.isNotBlank() && value.text == question && store.items.value.filter { it.paperId == paperId } == files) {
                        val message = question.trim()
                        val accepted = onAskChecked?.invoke(message) ?: run { onAsk(message); true }
                        if (accepted) {
                            question = ""
                            editing = TextFieldValue()
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AttachmentRow(
    file: Attachment,
    store: AttachmentStore,
    size: String,
    maySelect: Boolean,
    denied: Boolean,
    onReselect: () -> Unit,
    onTranscribe: () -> Unit,
    onPreview: () -> Unit,
) {
    var confirm by remember(file.id) { mutableStateOf(false) }
    var voice by remember(file.id) { mutableStateOf(false) }
    var details by remember(file.id) { mutableStateOf(false) }
    val color = MiuixTheme.colorScheme
    val canOpen = file.usable || file.state == AttachmentState.STORED
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).heightIn(min = 58.dp).clip(RoundedCornerShape(12.dp)).clickable(enabled = canOpen,
                role = Role.Button, onClickLabel = "预览原文", onClick = onPreview),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Symbol(if (file.picture) Glyph.IMAGE else Glyph.FILE, if (file.selected) color.primary else color.onSurfaceSecondary)
                Column(Modifier.weight(1f)) {
                    Text(text = file.name, maxLines = if (details) 6 else 2, overflow = TextOverflow.Ellipsis,
                        color = color.onSurface, style = MiuixTheme.textStyles.body1.copy(fontSize = 15.sp))
                    Label(if (file.size > 0) "${file.label} · $size" else file.label)
                }
            }
            IconAction(if (details) "收起${file.name}的操作" else "管理${file.name}", Glyph.MORE) {
                details = !details
                confirm = false
                voice = false
            }
        }
        if (file.note.isNotBlank() && (details || file.state != AttachmentState.READY)) Label(file.note)
        if (file.state == AttachmentState.FAILED && file.fingerprint.isEmpty()) Action("重新选择文件", onClick = onReselect)
        if (file.state == AttachmentState.INDEXING) Action("停止解析，保留原件") { store.cancelParsing(file.id) }
        if ((file.usable && maySelect) || file.selected) {
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                val label = when {
                    !maySelect -> "取消引用"
                    file.vision -> "允许引用图片"
                    else -> "允许引用文字"
                }
                Row(Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
                    .semantics { contentDescription = "$label，${file.name}" }
                    .toggleable(file.selected, role = Role.Checkbox) { store.select(file.id, it) }
                    .padding(horizontal = 6.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val line = Ink.current.muted
                    Box(Modifier.size(19.dp).drawBehind {
                        if (file.selected) drawCircle(color.primary) else drawCircle(line, style = Stroke(1.4.dp.toPx()))
                    }, contentAlignment = Alignment.Center) {
                        if (file.selected) Symbol(Glyph.CHECK, color.onPrimary, 15)
                    }
                    Text(label, color = color.primary, fontSize = 14.sp)
                }
                if (file.picture && !file.busy && maySelect) {
                    Action(if (file.ocrOnly) "改发图片" else "只发文字") { store.setOcrOnly(file.id, !file.ocrOnly) }
                }
            }
        }
        if (denied) Label("未获麦克风权限，已保留原件。如需听写，可在系统设置中授权。")
        if (voice) Label("使用系统本机语音识别处理开头最多 90 秒。该服务需要麦克风权限，部分设备可能打开麦克风。仅接受读取了音轨的结果。")
        if (confirm) Label("移除本机副本和索引，原文件及已保存的回答不受影响。")
        if (details) FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (voice) {
                Action("取消") { voice = false }
                Action("允许本机听写") { voice = false; onTranscribe() }
            } else if (confirm) {
                Action("保留") { confirm = false }
                Action("确认移除") { store.remove(file.id) }
            } else {
                if (file.media && !file.busy && file.fingerprint.isNotBlank()) Action("听写") { voice = true }
                if (file.fingerprint.isNotBlank() && !file.busy && file.state != AttachmentState.READY) {
                    Action(if (file.usable) "深入解析" else "重试") { store.retry(file.id) }
                }
                Action(if (file.state == AttachmentState.COPYING) "取消导入" else "移除") { confirm = true }
            }
        }
        Spacer(Modifier.fillMaxWidth().height(1.dp).background(color.onSurface.copy(alpha = .10f)))
    }
}

@Composable
private fun AttachmentPreview(
    store: AttachmentStore, file: Attachment, target: Int, onInsert: (String) -> Unit,
    modifier: Modifier, active: Boolean, onBack: () -> Unit,
) {
    if (active) BackHandler(onBack = onBack)
    val saveCopy = if (active) rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { destination ->
        if (destination != null) {
            store.exportOriginal(file.paperId, file.id, destination)
            onBack()
        }
    } else null
    var exportError by remember(file.id) { mutableStateOf(false) }
    val state = rememberLazyListState(initialFirstVisibleItemIndex = target.coerceIn(0, (file.count - 1).coerceAtLeast(0)))
    var parts by remember(file.id, file.state, file.indexVersion, target) { mutableStateOf<List<Passage>?>(null) }
    var page by remember(file.id, file.indexVersion) { mutableStateOf<Int?>(null) }
    var image by remember(file.id, file.state, file.indexVersion, page) { mutableStateOf<ImageBitmap?>(null) }
    if (active) LaunchedEffect(file.id, file.state, file.indexVersion, target) {
        if (parts != null) return@LaunchedEffect
        val loaded = try { store.preview(file.id) }
            catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() }
        parts = loaded
        page = loaded.getOrNull(target)?.pageNumber()
    }
    if (active && (page != null || file.picture)) LaunchedEffect(file.id, file.state, file.indexVersion, page) {
        if (image == null) image = store.imagePreview(file.id, page)?.asImageBitmap()
    }
    Column(modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Action("返回") { onBack() }
            Text(text = file.name, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                color = MiuixTheme.colorScheme.onSurface)
            Action("另存", active) {
                exportError = false
                try { saveCopy?.launch(displayName(file.name)) }
                catch (_: android.content.ActivityNotFoundException) { exportError = true }
                catch (_: SecurityException) { exportError = true }
            }
        }
        if (exportError) Label("无法打开另存位置，请检查系统文件选择器。")
        if (page != null && image != null) Action("收起原页") { page = null }
        if (page == null && image != null && file.picture) {
            Action("插入图片") {
                val caption = inlineCaption(parts?.firstOrNull()?.text.orEmpty().substringBefore("，未识别"), "图片")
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
            val reference = file.referenceId
            items(loaded.size, key = { "$reference-$it" }, contentType = { "passage" }) { index ->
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

private val pagePattern = Regex("^第 (\\d+) 页")
private fun Passage.pageNumber() = pagePattern.find(location)?.groupValues?.get(1)?.toIntOrNull()

@Composable
private fun FileExchange(reply: Reply, files: List<Attachment>, onInsert: (String) -> Unit, retry: (() -> Unit)?, onPreview: (String, Int) -> Unit) {
    val colors = MiuixTheme.colorScheme
    val type = MiuixTheme.textStyles.body1.copy(fontSize = 17.sp, lineHeight = 29.sp, fontFamily = FontFamily.Serif)
    Column(Modifier.fillMaxWidth().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SelectionContainer {
            Text(text = reply.question, color = colors.onSurface, style = type,
                modifier = Modifier.semantics { stateDescription = "我说" })
        }
        val presentation = remember(reply.text, reply.streaming) { presentAnswer(reply.text, reply.streaming) }
        val answer = remember(presentation) { presentation.readable }
        val interactive = presentation.card != null && reply.error.isBlank() && !reply.stale && !reply.accepted
        val accent = if (reply.error.isBlank()) io.github.mangi.eta.mean.shell.Ink.current.partner else colors.onSurfaceSecondary
        // Only paint the live cursor. Selecting the answer never copies a cursor character.
        var cursor by remember(reply.id) { mutableStateOf<Rect?>(null) }
        if (interactive) AnswerBody(reply.id, reply.text, reply.streaming, motion = false, insert = onInsert)
        else if (answer.isNotBlank() || reply.streaming) SelectionContainer {
            BasicText(text = answer, onTextLayout = { layout ->
                if (reply.streaming) cursor = layout.getCursorRect(layout.layoutInput.text.length)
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
        if (reply.error.isNotBlank()) {
            Label(reply.error, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            if (retry != null) Action("重新编辑问题", onClick = retry)
        }
        val sources = remember(reply.sources) {
            reply.sources.mapNotNull { AttachmentIndex.marker.find(it) }.distinctBy { it.value }
        }
        var expanded by remember(reply.id) { mutableStateOf(false) }
        if (sources.size > 1) Action(if (expanded) "收起参考片段" else "查看 ${sources.size} 条参考片段") { expanded = !expanded }
        if (sources.size == 1 || expanded) sources.forEach { match ->
            val item = files.singleOrNull { it.referenceId == match.groupValues[1] }
            val n = (match.groupValues[2].toIntOrNull() ?: 0) - 1
            if (item == null || !item.usable || n !in 0 until item.count) Label("来源已移除或失效")
            else {
                val full = reply.sources.firstOrNull { it.startsWith(match.value) }?.removePrefix(match.value)?.trim()
                Action(full ?: "${item.name} · 片段 ${n + 1}") { onPreview(item.id, n) }
            }
        }
        if (!interactive && !reply.streaming && reply.error.isBlank() && !reply.stale && !reply.accepted && answer.isNotBlank()) {
            val sentences = remember(answer) { readingSentences(answer) }
            var choosing by rememberSaveable(reply.id) { mutableStateOf(false) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                ReadingInsert(answer, "整段写进正文", onInsert)
                if (sentences.size > 1) Action(if (choosing) "收起" else "挑一句") { choosing = !choosing }
            }
            if (choosing) {
                var first by rememberSaveable(reply.id) { mutableStateOf(0) }
                Label("点按或长按右侧图标向上拖，写进正文。")
                sentences.drop(first).take(8).forEach { line ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Label(line, Modifier.weight(1f), strong = true)
                        ReadingInsert(line, "写进正文，${line.prefixSafely(24)}", onInsert)
                    }
                }
                Row {
                    if (first > 0) Action("前一组") { first = (first - 8).coerceAtLeast(0) }
                    if (first + 8 < sentences.size) Action("后一组") { first += 8 }
                }
            }
        }
    }
}

internal fun readingSentences(answer: String): List<String> {
    val iterator = java.text.BreakIterator.getSentenceInstance(java.util.Locale.CHINA)
    iterator.setText(answer)
    return buildList {
        var from = iterator.first()
        var end = iterator.next()
        while (end != java.text.BreakIterator.DONE) {
            val line = answer.substring(from, end).trim()
            if (line.isNotEmpty()) add(line)
            from = end
            end = iterator.next()
        }
    }
}

@Composable
private fun ReadingInsert(text: String, description: String, onInsert: (String) -> Unit) {
    val insert by rememberUpdatedState(onInsert)
    var drag by remember(text) { mutableFloatStateOf(0f) }
    var ready by remember(text) { mutableStateOf(false) }
    Box(Modifier.graphicsLayer { translationY = drag }.pointerInput(text) {
        val threshold = 64.dp.toPx()
        detectDragGesturesAfterLongPress(
            onDragCancel = { drag = 0f; ready = false },
            onDragEnd = { if (ready) insert(text); drag = 0f; ready = false },
        ) { change, offset ->
            change.consume()
            drag = (drag + offset.y).coerceIn(-threshold * 1.5f, 0f)
            ready = drag <= -threshold
        }
    }) {
        IconAction(if (ready) "松开写进正文" else description, if (ready) Glyph.CHECK else Glyph.INSERT) { onInsert(text) }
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
