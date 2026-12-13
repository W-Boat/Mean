package io.github.mangi.eta.mean.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.Role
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
    val focus = remember { FocusRequester() }
    var input by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val address = remember(input) { linkAddress(input) }
    fun samePosition() = desk.paper.id == original.id && desk.paper.text == original.text &&
        desk.paper.selection == original.selection && desk.draft == null
    fun mayRead() = !desk.engine.offline.value && !desk.options.quiet && !desk.paper.privateEdits
    val network = !offline && !desk.options.quiet && !desk.paper.privateEdits && address != null && address.isHttps && address.port == 443 &&
        '.' in address.host && !address.host.endsWith(".local") && ':' !in address.host && address.host.any { it in 'a'..'z' }
    var include by remember(address, network) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun submit() {
        if (busy) return
        val url = address ?: return
        if (!samePosition()) { desk.notice("文稿已变化，未插入链接"); close(); return }
        val parse = include && network
        busy = true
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
                    desk.insert(preview.markdown)
                    desk.includeInline(id, "(${preview.destination})")
                } else {
                    desk.insert(fallback.markdown)
                    if (parse) desk.notice("已插入链接，未能附加网页摘录")
                }
            } else desk.notice("文稿已变化，未插入链接")
            close()
        }
    }
    Dialog(onDismissRequest = close) {
        val colors = Ink.current
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(colors.sheet)
            .verticalScroll(rememberScrollState()).padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Label("插入链接", Modifier.semantics { heading() }, size = 19, strong = true)
            Entry(input, "粘贴网址", Modifier.fillMaxWidth().focusRequester(focus)) { if (!busy) input = it.prefixSafely(2049) }
            LaunchedEffect(focus) { withFrameNanos { }; focus.requestFocus() }
            if (network) {
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
                    .toggleable(include, enabled = !busy, role = Role.Checkbox) { include = it },
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Label("读取网页并加入参考", Modifier.weight(1f), strong = true)
                    Label(if (include) "✓" else "○", size = 19, color = colors.accent)
                }
            }
            Label(when {
                busy && include -> "正在读取网页…"
                input.isNotBlank() && address == null -> "请输入有效的 HTTP 或 HTTPS 网址。"
                network && include -> "将访问 ${address?.host.orEmpty()}，保存网页摘录。纸面和共读提问会发送相关片段。"
                else -> "只插入链接，不访问网页。"
            }, color = colors.muted, size = 13)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Action("取消", Modifier.weight(1f)) { close() }
                Action("插入", Modifier.weight(1f).background(colors.tint, RoundedCornerShape(12.dp)),
                    chosen = true, enabled = !busy && address != null, click = ::submit)
            }
        }
    }
}
