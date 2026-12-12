package io.github.mangi.eta.mean.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import io.github.mangi.eta.mean.engine.LinkPreview
import io.github.mangi.eta.mean.engine.readInsertedLink
import io.github.mangi.eta.mean.engine.linkAddress
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

@Composable
internal fun InsertLink(desk: Desk, close: () -> Unit) {
    val offline by desk.engine.offline.collectAsState()
    val original = remember { desk.paper }
    val focus = remember { FocusRequester() }
    var input by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val address = remember(input) { linkAddress(input) }
    val network = !offline && !desk.options.quiet && !desk.paper.privateEdits && address?.isHttps == true
    val scope = rememberCoroutineScope()
    fun submit(parse: Boolean) {
        val url = address ?: return
        busy = true
        scope.launch {
            val fallback = LinkPreview(url.toString(), url.host)
            val preview = if (parse && network && !desk.engine.offline.value) try {
                desk.engine.readInsertedLink(url, confirmed = parse && network)
            } catch (e: CancellationException) { throw e } catch (_: Exception) { fallback } else fallback
            ensureActive()
            val id = if (preview.content.isEmpty()) null else try {
                desk.files.addLink(original.id, preview)
            } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
            ensureActive()
            if (desk.paper.id == original.id && desk.paper.text == original.text && desk.paper.selection == original.selection) {
                desk.insert(preview.markdown)
                if (id != null) desk.includeInline(id, "(${preview.destination})")
                else if (parse) desk.notice("已插入链接，未能附加网页摘录")
            } else desk.notice("文稿已变化，未插入链接")
            close()
        }
    }
    Dialog(onDismissRequest = close) {
        Column(Modifier.fillMaxWidth().background(Ink.current.paper, RoundedCornerShape(26.dp))
            .verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Label("插入链接", size = 19, strong = true)
            Entry(input, "粘贴网址", Modifier.fillMaxWidth().focusRequester(focus)) { if (!busy) input = it.take(2049) }
            LaunchedEffect(Unit) { focus.requestFocus() }
            Label(when {
                busy -> "正在读取网页…"
                input.isNotBlank() && address == null -> "请填写有效的 HTTP 或 HTTPS 网址。"
                network -> "插入时会访问该公开网页，提取摘要，并将摘录加入提问上下文。"
                else -> "仅插入地址。独写、离线或非 HTTPS 链接不会访问网页。"
            }, color = Ink.current.muted, size = 13)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Action("取消") { close() }
                if (network) Action("仅链接", enabled = !busy) { submit(false) }
                Action(if (network) "插入并解析" else "插入", chosen = true, enabled = !busy && address != null) { submit(network) }
            }
        }
    }
}
