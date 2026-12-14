package io.github.mangi.eta.mean.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import io.github.mangi.eta.mean.engine.LinkPreview
import io.github.mangi.eta.mean.engine.readInsertedLink
import io.github.mangi.eta.mean.engine.linkAddress
import io.github.mangi.eta.mean.files.prefixSafely
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

@Composable
internal fun InsertLink(desk: Desk, close: () -> Unit) {
    val offline by desk.engine.offline.collectAsState()
    val original = remember(desk) { desk.paper }
    val attachment = remember(desk) { desk.height > 0f && desk.route.current == PaperCard.READING }
    if (desk.paper.id != original.id) {
        LaunchedEffect(original.id) { close() }
        return
    }
    val focus = remember { FocusRequester() }
    var input by remember { mutableStateOf("") }
    var failure by remember(input) { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val address = remember(input) { linkAddress(input) }
    fun samePosition() = desk.paper.id == original.id && (attachment || desk.paper.text == original.text &&
        desk.paper.selection == original.selection && desk.draft == null)
    fun mayRead() = !desk.engine.offline.value && !desk.options.quiet && !desk.paper.privateEdits
    val network = !offline && !desk.options.quiet && !desk.paper.privateEdits && address != null && address.isHttps && address.port == 443 &&
        '.' in address.host && !address.host.endsWith(".local") && ':' !in address.host && address.host.any { it in 'a'..'z' }
    var include by remember(address, network) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun submit(read: Boolean) {
        if (busy) return
        val url = address ?: return
        if (!samePosition()) { desk.notice("文稿已变化，未添加链接"); close(); return }
        val parse = read && include && network
        if (read && (!parse || !mayRead())) return
        failure = null
        busy = true
        if (attachment && !parse) {
            desk.files.importShared(original.id, emptyList(), url.toString())
            close()
            return
        }
        scope.launch {
            val fallback = LinkPreview(url.toString(), url.host)
            val preview = if (parse && mayRead() && samePosition()) try {
                desk.engine.readInsertedLink(url, confirmed = true)
            } catch (e: CancellationException) { throw e } catch (_: Exception) { fallback } else fallback
            ensureActive()
            val id = if (preview.content.isEmpty() || !samePosition() || !mayRead()) null else try {
                desk.files.addLink(original.id, preview)
            } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
            ensureActive()
            if (samePosition()) {
                if (id != null && mayRead()) {
                    if (!attachment) desk.insert(preview.markdown)
                    desk.notice("已保存网页摘录，未自动授权引用") { if (desk.paper.id == original.id) desk.show(3, .94f) }
                } else if (parse) {
                    busy = false
                    failure = if (preview.content.isEmpty()) "未能读取网页。请检查网络和地址后重试，或只保留链接。"
                        else "未能添加摘录，请检查引用权限、资料数量和剩余空间。"
                    return@launch
                } else {
                    desk.insert(fallback.markdown)
                }
            } else desk.notice("文稿已变化，未添加链接")
            close()
        }
    }
    Dialog(onDismissRequest = close) {
        val colors = Ink.current
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(PaperRhythm.cardRadius)).background(colors.sheet)
            .verticalScroll(rememberScrollState()).padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                LeafIcon("layers")
                Label(if (attachment) "附加链接" else "插入链接", Modifier.semantics { heading() }, size = 19, strong = true)
            }
            Entry(input, if (attachment) "粘贴资料地址" else "粘贴网址", Modifier.fillMaxWidth().focusRequester(focus)) {
                if (!busy) input = it.prefixSafely(2049)
            }
            LaunchedEffect(focus) { withFrameNanos { }; focus.requestFocus() }
            if (network) {
                LeafSwitch("读取网页并保存摘录", include, enabled = !busy) { include = it; failure = null }
            }
            Label(when {
                busy && include -> "正在读取网页…"
                input.isNotBlank() && address == null -> "请输入有效的 HTTP 或 HTTPS 网址。"
                network && include -> "仅这一次访问 ${address?.host.orEmpty()} 并保存摘录。允许引用后，提问才会发送片段。"
                attachment -> "仅将地址作为文字附件保存到本机，不联网读取。允许引用后，提问可能会发送完整地址。"
                offline -> "完全离线，只插入链接。"
                desk.options.quiet || desk.paper.privateEdits -> "独处保护中，只插入链接。"
                else -> "只插入链接，不访问网页。"
            }, color = colors.muted, size = 13)
            if (failure != null) {
                Label(failure.orEmpty(), size = 14)
                if (include) Action(if (attachment) "只保存地址" else "只插入链接") { submit(false) }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LeafButton("取消", Modifier.weight(1f), soft = true, click = close)
                LeafButton(when {
                    include && failure != null -> "重试"
                    attachment -> "添加链接"
                    else -> "插入"
                }, Modifier.weight(1.4f), enabled = !busy && address != null) { submit(include) }
            }
        }
    }
}
