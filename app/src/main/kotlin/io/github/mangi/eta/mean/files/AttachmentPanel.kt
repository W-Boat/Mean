package io.github.mangi.eta.mean.files

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Process
import android.provider.OpenableColumns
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
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.runtime.snapshotFlow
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import io.github.mangi.eta.mean.Reply
import io.github.mangi.eta.mean.engine.inlineCaption
import io.github.mangi.eta.mean.library.rememberCollectionDraft
import io.github.mangi.eta.mean.shell.AnswerBody
import io.github.mangi.eta.mean.shell.Ink
import io.github.mangi.eta.mean.shell.LeafButton
import io.github.mangi.eta.mean.shell.LeafGroup
import io.github.mangi.eta.mean.shell.LeafMenu
import io.github.mangi.eta.mean.shell.LeafMenuRow
import io.github.mangi.eta.mean.shell.LeafSwitch
import io.github.mangi.eta.mean.shell.presentAnswer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

// Outlines use the same 24-unit grid as the paper toolbar. Their labels belong to the touch targets.
private enum class Glyph(val path: String) {
    CLOSE("M5 5L19 19M19 5L5 19"), CHECK("M4 12L9.5 17.5L20 6.5"),
    INSERT("M6 16V5Q6 3 8 3H16Q18 3 18 5V16M3 15V19Q3 21 5 21H19Q21 21 21 19V15M9 8H15M9 12H13"),
    STOP("M5 5H19V19H5Z"),
}

@Composable
private fun Symbol(icon: Glyph, tint: Color, side: Int = 21) {
    Spacer(Modifier.size(side.dp).drawWithCache {
        val path = PathParser().parsePathString(icon.path).toPath()
        val outline = Stroke(width = 1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        onDrawBehind {
            scale(size.minDimension / 24f, pivot = Offset.Zero) { drawPath(path, tint, style = outline) }
        }
    })
}

@Composable
private fun IconAction(label: String, icon: Glyph, enabled: Boolean = true, click: () -> Unit) {
    Box(Modifier.size(48.dp).clip(CircleShape).semantics { contentDescription = label }
        .clickable(enabled = enabled, role = Role.Button, onClick = click), contentAlignment = Alignment.Center) {
        Symbol(icon, if (enabled) Ink.current.ink else Ink.current.muted)
    }
}

@Composable
private fun Sources(onPhotos: () -> Unit, onFiles: () -> Unit, onLink: (() -> Unit)?) {
    LeafGroup {
        LeafMenu("图片", "image", "从相册选择，可只引用文字", click = onPhotos)
        LeafMenu("选择文件", "paper", "本机或云盘中的文档、音频和视频", click = onFiles)
        if (onLink != null) LeafMenu("粘贴链接", "layers", "只存地址，或授权读取网页摘录", click = onLink)
    }
    Label("附件先存到本机。打开预览后，可逐份允许引用。")
}

/** Keep the last frame during a drag without leaving a collector running on another page. */
@Composable
private fun <T : Any> StateFlow<T>.whileReading(active: Boolean): T? {
    var snapshot by remember(this) { mutableStateOf<T?>(null) }
    if (active) LaunchedEffect(this) { this@whileReading.collect { snapshot = it } }
    return snapshot
}

// Match the store's per-document limit before querying a potentially large picker result.
private const val PICK_LIMIT = 32

private fun Context.hasReadGrant(uri: Uri): Boolean = uri.scheme == "content" && !uri.authority.isNullOrBlank() &&
    uri.authority?.substringAfterLast('@')?.startsWith("$packageName.") != true &&
    runCatching {
        checkUriPermission(uri, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_READ_URI_PERMISSION) == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

private fun Context.pickedName(uri: Uri, index: Int): String {
    val name = try {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            val column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (column >= 0 && cursor.moveToFirst()) cursor.getString(column) else null
        }
    } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
    return if (name.isNullOrBlank()) "附件 ${index + 1}" else displayName(name)
}

@Composable
private fun AttachmentSelection(
    uris: List<Uri>, existing: Int, close: () -> Unit, attach: suspend (Boolean) -> Boolean,
) {
    val context = LocalContext.current.applicationContext
    var names by remember(uris) { mutableStateOf<List<String>>(emptyList()) }
    var invalid by remember(uris) { mutableStateOf(false) }
    var failed by remember(uris) { mutableStateOf(false) }
    var destination by remember(uris) { mutableStateOf<Boolean?>(null) }
    var operation by remember(uris) { mutableStateOf<Job?>(null) }
    fun cancel() {
        operation?.cancel()
        close()
    }
    val busy = destination != null
    val ready = !busy && !invalid && names.size == uris.size
    val full = existing + uris.size > PICK_LIMIT
    val submit by rememberUpdatedState(attach)
    LaunchedEffect(uris) {
        names = withContext(Dispatchers.IO) {
            if (!uris.all(context::hasReadGrant)) return@withContext emptyList()
            uris.mapIndexed { index, uri -> ensureActive(); context.pickedName(uri, index) }
        }
        invalid = names.isEmpty()
    }
    // Cancel or recreation drops the in-flight decision. A late save callback must never reopen a paper.
    LaunchedEffect(destination) {
        val newPaper = destination ?: return@LaunchedEffect
        operation = currentCoroutineContext()[Job]
        failed = false
        invalid = !withContext(Dispatchers.IO) { uris.all(context::hasReadGrant) }
        if (!invalid) {
            if (submit(newPaper)) close() else failed = true
        }
        operation = null
        destination = null
    }
    Dialog(onDismissRequest = ::cancel) {
        Column(Modifier.fillMaxWidth().background(Ink.current.paper, RoundedCornerShape(22.dp))
            .verticalScroll(rememberScrollState()).padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("选择关联方式", Modifier.weight(1f).semantics { heading() }, color = Ink.current.ink,
                    fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Action("取消", onClick = ::cancel)
            }
            Label("待关联 ${uris.size} 份")
            if (names.isNotEmpty()) LeafGroup {
                names.forEachIndexed { index, name ->
                    Text("${index + 1}. $name", Modifier.fillMaxWidth().padding(vertical = 10.dp), color = Ink.current.ink,
                        fontSize = 15.sp, lineHeight = 22.sp)
                }
            }
            Label(when {
                invalid -> "读取授权已失效。请取消后重新选择。"
                names.isEmpty() -> "正在读取文件名…"
                failed -> "未能确认当前文稿已保存，尚未添加附件。请重试。"
                busy -> "正在确认文稿…"
                full -> "本篇最多保存 $PICK_LIMIT 份附件。可另开新纸，或取消后少选几份。"
                else -> "另开新纸会先保存本篇。附件默认仅存本机，引用需另行允许。"
            }, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            LeafButton("附到这里", Modifier.fillMaxWidth(), enabled = ready && !full) { if (destination == null) destination = false }
            LeafButton("另开新纸", Modifier.fillMaxWidth(), soft = true, enabled = ready) { if (destination == null) destination = true }
        }
    }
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
    onAttach: suspend (source: String, uris: List<Uri>, newPaper: Boolean) -> Boolean,
    onStop: ((String) -> Unit)? = null,
    onAskChecked: ((String) -> Boolean)? = null,
    onInsertReply: ((String, String) -> Unit)? = null,
    addCommand: Int = 0,
    consumed: () -> Unit = {},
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
    // Only the paper identifier is saved. Never put temporary grants, filenames or approval in a Bundle.
    var pickerPaper by rememberSaveable(paperId) { mutableStateOf<String?>(null) }
    var pendingPaper by rememberSaveable(paperId) { mutableStateOf<String?>(null) }
    var pending by rememberCollectionDraft("picker-$paperId") { mutableStateOf<List<Uri>>(emptyList()) }
    var pickerError by remember(paperId) { mutableStateOf<String?>(null) }
    fun clearSelection() {
        pendingPaper = null
        pending = emptyList()
    }
    fun accept(uris: List<Uri>) {
        val source = pickerPaper ?: return
        pickerPaper = null
        if (source != paperId || uris.isEmpty()) return
        val chosen = uris.asSequence().distinct().take(PICK_LIMIT + 1).toList()
        if (chosen.size > PICK_LIMIT) {
            pickerError = "每篇最多保存 $PICK_LIMIT 份附件，请重新选择。"
            return
        }
        pendingPaper = source
        pending = chosen
    }
    val picker = key(paperId) { rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments(), ::accept) }
    val photos = key(paperId) { rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(), ::accept) }
    if (pickerPaper != null && pickerPaper != paperId) SideEffect { pickerPaper = null }
    if (pendingPaper != null && (pendingPaper != paperId || pending.isEmpty())) SideEffect {
        clearSelection()
        pickerError = "未关联附件，请重新选择。"
    }
    if (active && pendingPaper == paperId && pending.isNotEmpty()) {
        val selected = pending
        AttachmentSelection(selected, files.size, ::clearSelection) { newPaper ->
            pendingPaper == paperId && pending == selected && onAttach(paperId, selected, newPaper)
        }
    }
    fun pick(launch: () -> Unit) {
        if (!active || pickerPaper != null || pendingPaper != null) return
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
            pick { photos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
            adding = false
        }
        val addFiles = {
            pick { picker.launch(arrayOf("*/*")) }
            adding = false
        }
        val addLink = onLink?.let { open -> { adding = false; open() } }
        var preview by rememberSaveable(paperId) { mutableStateOf<Pair<String, Int>?>(null) }
        val acknowledge by rememberUpdatedState(consumed)
        LaunchedEffect(paperId, active, addCommand) {
            if (active && addCommand > 0) {
                preview = null
                adding = true
                acknowledge()
            }
        }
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
                key(focused.id, preview?.second) {
                    AttachmentPreview(store, focused, preview?.second ?: -1, onInsert, Modifier.weight(1f), active,
                        notice = notice, dismissNotice = { if (pickerError != null) pickerError = null else store.dismissNotice(paperId) },
                        maySelect = enabled && !privateEdits, denied = denied == focused.id,
                        onReselect = { preview = null; addFiles() }, onTranscribe = {
                            if (permission != null && transcribing == null) {
                                denied = null
                                transcribing = focused.id
                                try { permission.launch(android.Manifest.permission.RECORD_AUDIO) }
                                catch (_: SecurityException) { transcribing = null; denied = focused.id }
                                catch (_: android.content.ActivityNotFoundException) { transcribing = null; denied = focused.id }
                            }
                        }) { preview = null }
                }
                return@Column
            }
            if (adding) {
                if (active) BackHandler { adding = false }
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Label("添加附件", Modifier.weight(1f).semantics { heading() }, strong = true)
                        IconAction("返回讨论", Glyph.CLOSE) { adding = false }
                    }
                    Sources(addPhotos, addFiles, addLink)
                }
                return@Column
            }
            val documents: LazyListScope.() -> Unit = {
                if (notice != null) item(key = "notice", contentType = "notice") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Label(notice, Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite })
                        Action("知道了") { if (pickerError != null) pickerError = null else store.dismissNotice(paperId) }
                    }
                }
                items(files, key = { "file-${it.id}" }, contentType = { "file" }) { attachment ->
                    val top = if (files.first().id == attachment.id) 20.dp else 0.dp
                    val bottom = if (files.last().id == attachment.id) 20.dp else 0.dp
                    val kind = if (attachment.picture) "image" else "paper"
                    Column(Modifier.fillMaxWidth().background(Ink.current.mist, RoundedCornerShape(top, top, bottom, bottom))
                        .padding(horizontal = 12.dp)) {
                        LeafMenuRow(attachment.name, kind, attachment.label, if (attachment.selected) "可引用" else "",
                            Modifier) { preview = attachment.id to -1 }
                        if (bottom == 0.dp) Spacer(Modifier.fillMaxWidth().height(1.dp).background(Ink.current.stroke))
                    }
                }
                item(key = "fileActions", contentType = "fileActions") {
                    Column(Modifier.fillMaxWidth()) {
                        if (files.isEmpty()) LeafMenu("选择文件", "pin", click = addFiles)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (files.isEmpty()) Action("图片", onClick = addPhotos)
                            else Label("允许引用 ${selected.size} / ${files.size} 份", Modifier.weight(1f))
                            if (addLink != null) Action("粘贴链接", onClick = addLink)
                        }
                        if (files.isEmpty()) Label("添加后可预览，逐份选择是否允许引用。")
                    }
                }
            }
            val discussion: LazyListScope.() -> Unit = {
                item(key = "discussion", contentType = "discussion") {
                    Column(Modifier.fillMaxWidth()) {
                        Row(Modifier.padding(top = 15.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("围绕资料讨论", Modifier.weight(1f).semantics { heading() }, color = Ink.current.ink,
                                fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                            Label("独立对话")
                        }
                        if (chats.isEmpty()) Label("与纸面共用已授权的资料。这里的对话不会自动加入正文。")
                    }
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
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                val split = maxWidth.value / LocalDensity.current.fontScale >= 570f
                val thread = if (split) rememberLazyListState() else list
                val firstReply = if (split) 1 else files.size + 2 + (if (notice == null) 0 else 1)
                if (active) LaunchedEffect(chats.lastOrNull()?.id, files.size, notice, split) {
                    val lastId = chats.lastOrNull()?.id
                    when {
                        notice != null -> list.scrollToItem(0)
                        files.size > previousCount -> list.scrollToItem(previousCount)
                        files.isNotEmpty() && selected.isEmpty() && lastChat == null && lastId != null -> list.scrollToItem(0)
                        lastId != null && lastId != lastChat && quote == null -> thread.scrollToItem(firstReply + chats.lastIndex)
                    }
                    previousCount = files.size
                    lastChat = lastId
                }
                if (active && quote != null) LaunchedEffect(quote, split) {
                    thread.scrollToItem(firstReply + chats.size)
                }
                if (split) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(23.dp)) {
                    LazyColumn(Modifier.weight(1f), state = list, content = documents)
                    LazyColumn(Modifier.weight(1f), state = thread, content = discussion)
                } else LazyColumn(Modifier.fillMaxWidth(), state = list) {
                    documents()
                    discussion()
                }
            }
            if (files.isNotEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Label(when {
                        privateEdits -> "本稿含独处期间的内容，只在本机阅读资料。"
                        !enabled -> "已暂停回应，仍可在本机阅读。"
                        selected.isEmpty() -> "点开附件允许引用后，提问会发送图片或摘录。重启后需重选。"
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
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val prompt = when {
                    !enabled || privateEdits && files.isNotEmpty() -> "已暂停回应"
                    chats.isNotEmpty() -> "接着说…"
                    else -> "问一问这份资料"
                }
                BasicTextField(value = value, onValueChange = { updated ->
                    val safe = updated.text.prefixSafely(8000)
                    editing = if (safe == updated.text) updated else updated.copy(text = safe)
                    question = safe
                },
                    enabled = active && enabled && (!privateEdits || files.isEmpty()),
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).background(Ink.current.mist, RoundedCornerShape(15.dp))
                        .semantics { contentDescription = "共读对话" }, maxLines = 4,
                    textStyle = MiuixTheme.textStyles.body1.copy(color = colors.onSurface, fontSize = 16.sp),
                    cursorBrush = SolidColor(colors.primary),
                    decorationBox = { field ->
                        Box(Modifier.fillMaxWidth().padding(vertical = 10.dp, horizontal = 14.dp), contentAlignment = Alignment.CenterStart) {
                            if (question.isEmpty()) Label(prompt)
                            field()
                        }
                    })
                if (running != null && onStop != null) IconAction("停止共读回答", Glyph.STOP, active) { onStop(running.id) }
                else LeafButton("发送", enabled = active && canSend && !previewing) {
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
private fun AttachmentActions(
    file: Attachment,
    store: AttachmentStore,
    maySelect: Boolean,
    denied: Boolean,
    onReselect: () -> Unit,
    onTranscribe: () -> Unit,
    onBack: () -> Unit,
) {
    var confirm by remember(file.id) { mutableStateOf(false) }
    var voice by remember(file.id) { mutableStateOf(false) }
    val context = LocalContext.current
    val size = remember(context, file.size) { android.text.format.Formatter.formatShortFileSize(context, file.size) }
    Column(Modifier.fillMaxWidth()) {
        Text(file.name, Modifier.semantics { heading() }, color = Ink.current.ink, fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold)
        Label(listOf(file.mime, if (file.size > 0) size else "", file.label).filter { it.isNotBlank() }.joinToString(" · "))
        if (file.note.isNotBlank()) Label(file.note)
        if (file.state == AttachmentState.FAILED && file.fingerprint.isEmpty()) Action("重新选择文件", onClick = onReselect)
        if (file.state == AttachmentState.INDEXING) Action("停止解析，保留原件") { store.cancelParsing(file.id) }
        if ((file.usable && maySelect) || file.selected) {
            LeafGroup {
                LeafSwitch("允许引用", file.selected, when {
                    !maySelect -> "当前只能取消引用。"
                    file.vision -> "提问会发送压缩图片和文字摘录。"
                    else -> "本篇提问与讨论会发送相关文字摘录。"
                }) { store.select(file.id, it) }
                if (file.picture && !file.busy && maySelect) {
                    LeafSwitch("只发文字", file.ocrOnly) { store.setOcrOnly(file.id, it) }
                }
            }
        } else if (!maySelect) Label("已暂停引用，仍可在本机阅读。")
        else if (!file.busy) Label("这份附件没有可供引用的内容。")
        if (denied) Label("未获麦克风权限，已保留原件。如需听写，可在系统设置中授权。")
        if (voice) Label("使用系统本机语音识别处理开头最多 90 秒。该服务需要麦克风权限，部分设备可能打开麦克风。仅接受读取了音轨的结果。")
        if (confirm) Label("移除本机副本和索引，原文件及已保存的回答不受影响。")
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (voice) {
                Action("取消") { voice = false }
                Action("允许本机听写") { voice = false; onTranscribe() }
            } else if (confirm) {
                Action("保留") { confirm = false }
                LeafButton("确认移除", danger = true) { store.remove(file.id); onBack() }
            } else {
                if (file.media && !file.busy && file.fingerprint.isNotBlank()) Action("听写") { voice = true }
                if (file.fingerprint.isNotBlank() && !file.busy && file.state != AttachmentState.READY) {
                    Action(if (file.usable) "深入解析" else "重试") { store.retry(file.id) }
                }
                Action(if (file.state == AttachmentState.COPYING) "取消导入" else "移除附件") { confirm = true }
            }
        }
    }
}

@Composable
private fun AttachmentPreview(
    store: AttachmentStore, file: Attachment, target: Int, onInsert: (String) -> Unit,
    modifier: Modifier, active: Boolean, maySelect: Boolean, denied: Boolean,
    notice: String?, dismissNotice: () -> Unit,
    onReselect: () -> Unit, onTranscribe: () -> Unit, onBack: () -> Unit,
) {
    if (active) BackHandler(onBack = onBack)
    val saveCopy = if (active) rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { destination ->
        if (destination != null) {
            store.exportOriginal(file.paperId, file.id, destination)
            onBack()
        }
    } else null
    var exportError by remember(file.id) { mutableStateOf(false) }
    val state = rememberLazyListState()
    var positioned by rememberSaveable(file.id, target) { mutableStateOf(false) }
    var parts by remember(file.id, file.state, file.indexVersion, target) { mutableStateOf<List<Passage>?>(null) }
    var page by remember(file.id, file.indexVersion) { mutableStateOf<Int?>(null) }
    var image by remember(file.id, file.state, file.indexVersion, page) { mutableStateOf<ImageBitmap?>(null) }
    if (active) LaunchedEffect(file.id, file.state, file.indexVersion, target) {
        if (parts != null) return@LaunchedEffect
        val loaded = if (!file.usable) emptyList() else try { store.preview(file.id) }
            catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() }
        parts = loaded
        page = loaded.getOrNull(target.coerceAtLeast(0))?.pageNumber()
    }
    if (active && !positioned && target in parts.orEmpty().indices) LaunchedEffect(file.id, target) {
        snapshotFlow { state.layoutInfo.totalItemsCount }.first { it > target + 1 }
        state.scrollToItem(target + 1)
        positioned = true
    }
    if (active && !file.busy && (page != null || file.picture)) LaunchedEffect(file.id, file.state, file.indexVersion, page) {
        if (image == null) image = store.imagePreview(file.id, page)?.asImageBitmap()
    }
    Column(modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Action("返回讨论") { onBack() }
            Spacer(Modifier.weight(1f))
            Action("另存原件", active && !file.busy && file.fingerprint.isNotEmpty()) {
                exportError = false
                try { saveCopy?.launch(displayName(file.name)) }
                catch (_: android.content.ActivityNotFoundException) { exportError = true }
                catch (_: SecurityException) { exportError = true }
            }
        }
        if (exportError) Label("无法打开另存位置，请检查系统文件选择器。")
        if (notice != null) Row(verticalAlignment = Alignment.CenterVertically) {
            Label(notice, Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite })
            Action("知道了", onClick = dismissNotice)
        }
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
        LazyColumn(state = state, modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item(key = "actions", contentType = "actions") {
                AttachmentActions(file, store, maySelect, denied, onReselect, onTranscribe, onBack)
                if (loaded == null) Label("正在读取…")
                else if (loaded.isEmpty() && file.usable) Label("没有可预览的文字")
            }
            if (loaded == null) return@LazyColumn
            val reference = file.referenceId
            items(loaded.size, key = { "$reference-$it" }, contentType = { "passage" }) { index ->
                val part = loaded[index]
                Column(Modifier.fillMaxWidth().background(Ink.current.mist, RoundedCornerShape(18.dp))
                    .padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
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
    val type = MiuixTheme.textStyles.body1.copy(fontSize = 16.sp, lineHeight = 25.sp)
    Column(Modifier.fillMaxWidth().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SelectionContainer(Modifier.align(Alignment.End).fillMaxWidth(.86f)) {
            Text(text = reply.question, color = colors.onSurface, style = type,
                modifier = Modifier.fillMaxWidth().wrapContentWidth(Alignment.End)
                    .background(Ink.current.tint, RoundedCornerShape(18.dp, 18.dp, 5.dp, 18.dp))
                    .padding(horizontal = 15.dp, vertical = 11.dp).semantics { stateDescription = "我说" })
        }
        val presentation = remember(reply.text, reply.streaming) { presentAnswer(reply.text, reply.streaming) }
        val answer = remember(presentation) { presentation.readable }
        val interactive = presentation.card != null && reply.error.isBlank() && !reply.stale && !reply.accepted
        val accent = Ink.current.partner
        // Only paint the live cursor. Selecting the answer never copies a cursor character.
        var cursor by remember(reply.id) { mutableStateOf<Rect?>(null) }
        if (interactive) AnswerBody(reply.id, reply.text, reply.streaming, motion = false, insert = onInsert)
        else if (answer.isNotBlank() || reply.streaming) SelectionContainer(Modifier.fillMaxWidth(.86f)) {
            BasicText(text = answer, onTextLayout = { layout ->
                if (reply.streaming) cursor = layout.getCursorRect(layout.layoutInput.text.length)
            },
                modifier = Modifier.background(Ink.current.mist, RoundedCornerShape(18.dp, 18.dp, 18.dp, 5.dp)).semantics {
                    stateDescription = when {
                        reply.error.isNotBlank() -> "未能回应"
                        reply.streaming -> "正在回应"
                        else -> "伙伴回应"
                    }
                }.padding(horizontal = 15.dp, vertical = 11.dp).drawBehind {
                    if (reply.streaming) cursor?.let { rect ->
                        val x = rect.left.coerceAtMost(size.width - 1.dp.toPx())
                        val half = 8.sp.toPx()
                        drawLine(accent, Offset(x, rect.center.y - half), Offset(x, rect.center.y + half), 2.dp.toPx(), StrokeCap.Round)
                    }
                }, style = type.copy(color = Ink.current.ink))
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
                Action("放回纸面") { onInsert(answer) }
                ReadingInsert(answer, "长按拖入正文", onInsert)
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
