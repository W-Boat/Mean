package io.github.mangi.eta.mean.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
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
    var loading by remember { mutableStateOf(true) }
    val focus = LocalFocusManager.current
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
    LaunchedEffect(desk, offline) {
        if (offline) return@LaunchedEffect
        loading = true
        val current = desk.paper
        try {
            pages = withContext(Dispatchers.IO) {
                (listOf(current) + desk.library.all()).distinctBy { it.id }.filter { it.text.isNotBlank() || it.replies.isNotEmpty() }
            }
            selected = selected.intersect(pages.map { it.id }.toSet())
            if (selected.isEmpty()) replies = false
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { status = "读取文稿失败，请返回重试。" }
        finally { loading = false }
    }
    val live = server
    LaunchedEffect(live) {
        if (live == null) return@LaunchedEffect
        while (!live.session.expired()) { paired = live.session.paired; delay(750) }
        if (live == server) { stop(); status = "连接已结束。再次开启会更换证书和配对码。" }
    }
    val requestPermission = rememberLocalNetworkPermissionRequest { status = "请重新点开启连接。" }
    fun begin() {
        if (opening != null || server != null || desk.engine.offline.value || (selected.isEmpty() && (!chat || desk.options.quiet))) return
        focus.clearFocus()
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
    Column(Modifier.fillMaxSize().background(settingsBackground())) {
        if (live != null) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 13.dp)) {
                SettingsGroup(if (paired) "电脑已连接" else "在电脑浏览器中打开") {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        SelectionContainer { Label(live.url, size = 18, color = Ink.current.accent) }
                        Label("请核对浏览器中的证书 SHA-256 指纹，完全一致再继续。无需安装证书。", color = muted, size = 14)
                        Label(live.fingerprint.chunked(8).joinToString(" "), size = 14)
                    }
                }
                if (!paired) SettingsGroup("一次性配对码 · 3 分钟内有效") {
                    Label(live.session.code.chunked(4).joinToString("  "), Modifier.padding(16.dp), size = 28, strong = true)
                }
                SettingsGroup("共享范围") {
                    Label("只读共享 ${selected.size} 篇${if (replies) " · 含回答" else ""}${if (chat) " · 允许对话" else ""}",
                        Modifier.padding(16.dp))
                }
                SettingsHint("离开此页、闲置 15 分钟或连接满 1 小时会断开。电脑上已保存的副本会保留。")
            }
            Action("结束连接", Modifier.fillMaxWidth().padding(12.dp), chosen = true) { stop() }
        } else if (offline) SettingsHint("完全离线已开启。恢复联网后才能连接电脑。")
        else if (opening != null) SettingsHint("正在生成临时证书…")
        else if (loading) SettingsHint("正在读取文稿…")
        else {
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(13.dp, 10.dp)) {
                item {
                    SettingsHint("在同一可信网络上，电脑可以阅读并保存你勾选的文稿。")
                    if (pages.size > 5) Entry(filter, "查找标题或书名", Modifier.fillMaxWidth()) { filter = it.take(80) }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Label("共享文稿 · 已选 ${selected.size} 篇", Modifier.weight(1f).padding(start = 16.dp, top = 10.dp, bottom = 10.dp),
                            size = 14, strong = true, color = muted)
                        if (selected.isNotEmpty()) Action("清空选择") { selected = emptySet(); replies = false }
                    }
                    val hidden = selected.size - visible.count { it.id in selected }
                    if (hidden > 0) SettingsHint("另有 $hidden 篇已选文稿不在搜索结果中，也将共享。")
                    if (visible.isEmpty()) SettingsHint(if (pages.isEmpty()) "还没有可共享的文稿。" else "没有匹配的文稿。")
                }
                items(visible, key = { it.id }) { paper ->
                    val top = if (paper.id == visible.first().id) 20.dp else 0.dp
                    val bottom = if (paper.id == visible.last().id) 20.dp else 0.dp
                    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(top, top, bottom, bottom)).background(Ink.current.sheet)) {
                        Flag(paper.nameForDesktop(), paper.id in selected) { checked ->
                            selected = if (checked) selected + paper.id else selected - paper.id
                            if (selected.isEmpty()) replies = false
                        }
                    }
                }
                item {
                    if (selected.isNotEmpty() || !desk.options.quiet) SettingsGroup("附加内容") {
                        if (selected.isNotEmpty()) Flag("包含已有回答", replies) { replies = it }
                        if (!desk.options.quiet) Flag("允许电脑对话", chat) { chat = it }
                    }
                    if (desk.options.quiet) SettingsHint("独写模式下电脑只可阅读和导出。")
                    else if (chat) SettingsHint("电脑上的问题和引用会发给模型，可能产生费用。电脑无法调用手机工具。")
                }
            }
            if (status.isNotEmpty()) SettingsHint(status)
            val ready = selected.isNotEmpty() || (chat && !desk.options.quiet)
            Action(when {
                !ready -> if (desk.options.quiet) "请先选择文稿" else "请选择文稿或允许对话"
                selected.isEmpty() -> "开启连接 · 仅对话"
                else -> "开启连接 · 已选 ${selected.size} 篇"
            },
                Modifier.fillMaxWidth().padding(horizontal = 13.dp, vertical = 8.dp).background(Ink.current.sheet, RoundedCornerShape(18.dp)),
                chosen = true, enabled = ready) { begin() }
        }
    }
}

private fun Paper.nameForDesktop() = title.ifBlank { text.lineSequence().firstOrNull { it.isNotBlank() }?.take(42) ?: "无标题" }
