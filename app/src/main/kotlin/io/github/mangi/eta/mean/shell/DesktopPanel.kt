package io.github.mangi.eta.mean.shell

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.mangi.eta.agent.device.LocalNetworkPermission
import io.github.mangi.eta.mean.Paper
import io.github.mangi.eta.mean.desktop.DesktopServer
import io.github.mangi.eta.mean.desktop.LocalHttps
import io.github.mangi.eta.ui.app.rememberLocalNetworkPermissionRequest
import kotlinx.coroutines.*

@Composable
internal fun DesktopPanel(desk: Desk) {
    val offline by desk.engine.offline.collectAsState()
    val scope = rememberCoroutineScope()
    var pages by remember { mutableStateOf<List<Paper>>(emptyList()) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var replies by remember { mutableStateOf(false) }
    var chat by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var server by remember { mutableStateOf<DesktopServer?>(null) }
    var opening by remember { mutableStateOf<Job?>(null) }
    var paired by remember { mutableStateOf(false) }
    var filter by remember { mutableStateOf("") }
    val muted = Ink.current.muted
    fun stop() {
        opening?.cancel()
        server?.close()
        server = null
        paired = false
    }
    LifecycleResumeEffect(desk) { onPauseOrDispose { stop() } }
    LaunchedEffect(offline) { if (offline) stop() }
    LaunchedEffect(desk) {
        val current = desk.paper
        try {
            pages = withContext(Dispatchers.IO) {
                (listOf(current) + desk.library.all()).distinctBy { it.id }.filter { it.text.isNotBlank() || it.replies.isNotEmpty() }
            }
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { status = "读取文稿失败，请返回重试。" }
    }
    val live = server
    LaunchedEffect(live) {
        if (live == null) return@LaunchedEffect
        while (!live.session.expired()) { paired = live.session.paired; delay(750) }
        if (live == server) { stop(); status = "连接已结束。再次开启会更换证书和配对码。" }
    }
    val requestPermission = rememberLocalNetworkPermissionRequest { status = "请重新点开启连接。" }
    fun begin() {
        if (LocalNetworkPermission.accessState(desk.app) == LocalNetworkPermission.AccessState.DENIED) {
            requestPermission(); return
        }
        status = ""
        val snapshot = pages.filter { it.id in selected }.associateBy { it.id }
        val allowReplies = replies
        val allowChat = chat && !desk.options.quiet
        opening = scope.launch {
            var pending: DesktopServer? = null
            try {
                withContext(Dispatchers.IO) {
                    val address = LocalHttps.address(desk.app) ?: return@withContext
                    pending = DesktopServer(desk.app, desk.engine, LocalHttps.open(address), snapshot, allowReplies, allowChat)
                }
                ensureActive()
                val created = pending
                if (created == null) status = "请连接受信任的无线或有线局域网后重试。"
                else if (!desk.engine.offline.value) {
                    created.start()
                    server = created
                    pending = null
                }
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { status = "暂时无法开启连接，请检查局域网权限与系统安全设置。" }
            finally { pending?.close(); opening = null }
        }
    }
    val visible = remember(pages, filter) { pages.filter { filter.isBlank() || it.nameForDesktop().contains(filter, true) || it.book.contains(filter, true) } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(24.dp, 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (live != null) item {
            Label(if (paired) "电脑已连接" else "在电脑浏览器中打开", size = 21, strong = true)
            SelectionContainer { Label(live.url, size = 18, color = Ink.current.accent) }
            Spacer(Modifier.height(16.dp))
            Label("先核对浏览器显示的证书 SHA-256 指纹，完全一致再继续。无需安装任何证书。", color = muted, size = 14)
            Label(live.fingerprint.chunked(8).joinToString(" "), size = 14)
            if (!paired) {
                Spacer(Modifier.height(24.dp))
                Label("一次性配对码 · 3 分钟内有效", color = muted, size = 14)
                Label(live.session.code.chunked(4).joinToString("  "), size = 36, strong = true)
            }
            Label("只读共享 ${selected.size} 篇${if (replies) " · 含回答" else ""}${if (chat) " · 允许对话" else ""}")
            Label("请保持此页在前台。离开、闲置 15 分钟或连接满 1 小时会断开。电脑上已保存的副本会保留。", color = muted, size = 14)
            Action("结束连接", chosen = true) { stop() }
        } else if (offline) item { Label("完全离线已开启。恢复联网后才能连接电脑。") }
        else if (opening != null) item { Label("正在生成临时证书…") }
        else {
            item {
                Label("在大屏上继续", strong = true, size = 22)
                Label("让电脑和手机连接同一可信网络。仅共享本次勾选的文稿，电脑可以阅读和保存副本。", color = muted, size = 14)
                if (desk.options.quiet) Label("独写模式下电脑只可阅读和导出。", color = muted)
                else Flag("允许电脑对话", chat) { chat = it }
                if (chat) Label("问题和你在电脑上引用的文字会发给当前模型，可能产生费用。电脑无法调用手机工具。", size = 13, color = muted)
                if (selected.isNotEmpty()) Flag("包含已有回答", replies) { replies = it }
                if (status.isNotEmpty()) Label(status, color = Ink.current.accent)
                if (selected.isNotEmpty() || chat) Action("开启连接  ·  已选 ${selected.size} 篇", chosen = true) { begin() }
                else Label("选择文稿或允许对话后开启连接。", size = 14, color = muted)
                Spacer(Modifier.height(12.dp))
                if (pages.size > 5) Entry(filter, "查找标题或书名", Modifier.fillMaxWidth()) { filter = it }
            }
            items(visible, key = { it.id }) { paper ->
                Flag(paper.nameForDesktop(), paper.id in selected) { checked ->
                    selected = if (checked) selected + paper.id else selected - paper.id
                    if (selected.isEmpty()) replies = false
                }
            }
        }
    }
}

private fun Paper.nameForDesktop() = title.ifBlank { text.lineSequence().firstOrNull { it.isNotBlank() }?.take(42) ?: "无标题" }
