package io.github.mangi.eta.mean.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.mangi.eta.agent.device.LocalNetworkPermission
import io.github.mangi.eta.mean.Paper
import io.github.mangi.eta.mean.desktop.DesktopServer
import io.github.mangi.eta.mean.desktop.LocalHttps
import io.github.mangi.eta.ui.app.rememberLocalNetworkPermissionRequest
import kotlinx.coroutines.*

/** A reviewed snapshot, never a saved or automatically restored grant. */
internal data class DesktopScope(val papers: Map<String, Paper>, val replies: Boolean, val chat: Boolean) {
    val summary: String get() = buildString {
        if (papers.isEmpty()) append("仅对话，不共享文稿。") else {
            append("电脑可只读浏览并导出 ${papers.size} 篇文稿")
            append(if (replies) "及已有问答。" else "，不含问答。")
            append(if (chat) "允许电脑对话。" else "未授权电脑对话。")
        }
    }
    fun confirmation() = buildString {
        append(summary)
        if (papers.isNotEmpty()) {
            append("\n\n")
            append(papers.values.joinToString("\n", limit = 8, truncated = "其余 ${papers.size - 8} 篇") {
                it.nameForDesktop().take(56)
            })
            if (papers.values.any { it.privateEdits }) append("\n包含独处时写下的内容。")
        }
        if (chat) append("\n\n电脑发出的提问、历史对话和选作参考的文稿会发给模型，可能产生费用。电脑不能调用手机工具。")
        append("\n\n只允许同一可信局域网内的一台电脑配对。离开此页即撤销，电脑上已保存的副本会保留。")
    }
}

internal fun desktopScope(pages: List<Paper>, selected: Set<String>, replies: Boolean, chat: Boolean,
                          quiet: Boolean, offline: Boolean): DesktopScope? {
    if (offline) return null
    val papers = pages.filter { it.id in selected }.associateBy { it.id }
    if (papers.size != selected.size) return null
    val allowChat = chat && !quiet && papers.values.none { it.privateEdits }
    if (papers.isEmpty() && !allowChat) return null
    return DesktopScope(papers, replies && papers.isNotEmpty(), allowChat)
}

private val selectionSaver = listSaver<Set<String>, String>(
    // Avoid oversized saved-instance state. Never silently restore just part of a selection.
    save = { ids -> if (ids.sumOf { it.length } <= 32_768) ids.toList() else emptyList() },
    restore = { it.toSet() },
)

@Composable
internal fun DesktopPanel(desk: Desk) {
    val offline by desk.engine.offline.collectAsState()
    val quiet = desk.options.quiet
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val list = rememberLazyListState()
    var pages by remember { mutableStateOf<List<Paper>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    var selected by rememberSaveable(stateSaver = selectionSaver) { mutableStateOf<Set<String>>(emptySet()) }
    var replies by rememberSaveable { mutableStateOf(false) }
    var chat by rememberSaveable { mutableStateOf(false) }
    // The filter can contain a private title or an excerpt. Only restore opaque IDs.
    var filter by remember { mutableStateOf("") }
    var status by rememberSaveable { mutableStateOf("") }
    var review by remember { mutableStateOf<DesktopScope?>(null) }
    var server by remember { mutableStateOf<DesktopServer?>(null) }
    var opening by remember { mutableStateOf<Job?>(null) }
    var paired by remember { mutableStateOf(false) }
    val muted = Ink.current.muted
    val proposal = remember(pages, selected, replies, chat, quiet, offline) {
        desktopScope(pages, selected, replies, chat, quiet, offline)
    }
    fun stop(message: String) {
        review = null
        if (opening != null || server != null) {
            opening?.cancel()
            server?.close()
            server = null
            paired = false
            status = message
        }
    }
    LifecycleResumeEffect(desk) { onPauseOrDispose { stop("连接已断开，本次授权已撤销。") } }
    LaunchedEffect(offline, quiet) {
        if (offline || quiet && chat) {
            stop("连接已断开，本次授权已撤销。")
            chat = false
        }
    }
    LaunchedEffect(desk, offline, refresh) {
        if (offline) return@LaunchedEffect
        loading = true
        failed = false
        val current = desk.paper
        try {
            pages = withContext(Dispatchers.IO) {
                (listOf(current) + desk.library.all()).distinctBy { it.id }.filter { it.text.isNotBlank() || it.replies.isNotEmpty() }
            }
            selected = selected.intersect(pages.map { it.id }.toSet())
            if (selected.isEmpty()) replies = false
            if (pages.any { it.id in selected && it.privateEdits }) chat = false
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { failed = true }
        finally { loading = false }
    }
    val live = server
    LaunchedEffect(live) {
        if (live == null) return@LaunchedEffect
        while (!live.session.expired()) {
            paired = live.session.paired
            delay(750)
        }
        if (live == server) stop(when {
            !live.session.timedOut() -> "连接已断开。重新配对会生成新的证书和配对码。"
            paired -> "本次授权已过期。请重新确认共享范围。"
            else -> "配对码已过期。请重新配对。"
        })
    }
    val requestPermission = rememberLocalNetworkPermissionRequest {
        status = if (LocalNetworkPermission.accessState(desk.app) == LocalNetworkPermission.AccessState.DENIED)
            "未获得局域网权限，未共享文稿。" else "局域网权限已开启。请再次确认共享范围。"
    }
    fun begin(grant: DesktopScope) {
        review = null
        if (opening != null || server != null || desk.engine.offline.value || (grant.chat && desk.options.quiet)) return
        if (grant != proposal || loading || failed) return
        if (LocalNetworkPermission.accessState(desk.app) == LocalNetworkPermission.AccessState.DENIED) {
            runCatching { requestPermission() }.onFailure { status = "无法请求权限，请在系统设置中允许 Mean 访问局域网。" }
            return
        }
        status = ""
        val job = scope.launch(start = CoroutineStart.LAZY) {
            var pending: DesktopServer? = null
            try {
                withContext(Dispatchers.IO) {
                    val address = LocalHttps.address(desk.app) ?: return@withContext
                    pending = DesktopServer(desk.app, desk.engine, LocalHttps.open(address), grant.papers, grant.replies, grant.chat)
                }
                ensureActive()
                val created = pending
                if (created == null) status = "未找到可用网络。请接入同一可信局域网后重试。"
                else if (!desk.engine.offline.value && !(grant.chat && desk.options.quiet)) {
                    created.start()
                    server = created
                    pending = null
                }
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { status = "无法开启连接。请检查局域网权限与系统安全设置后重试。" }
            finally { pending?.close(); opening = null }
        }
        opening = job
        job.start()
    }
    val visible = remember(pages, filter) {
        pages.filter { filter.isBlank() || it.nameForDesktop().contains(filter.trim(), true) || it.book.contains(filter.trim(), true) }
    }
    val privateSelection = remember(proposal) { proposal?.papers?.values?.any { it.privateEdits } == true }
    val hidden = remember(selected, visible) { selected.size - visible.count { it.id in selected } }
    Column(Modifier.fillMaxSize().background(settingsBackground()).testTag("mean_desktop")) {
        if (offline) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 8.dp)) {
                SettingsHint("完全离线已开启。要连接电脑，请先在隐私与联网中恢复联网。")
            }
        } else if (live != null) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
                SettingsGroup(if (paired) "电脑已连接" else "等待电脑配对") {
                    if (!paired) {
                        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Label("在电脑浏览器中打开", color = muted, size = 14)
                            SelectionContainer { Label(live.url, size = 18, color = Ink.current.accent) }
                            Label("核对浏览器显示的证书 SHA-256 指纹。完全一致再输入配对码，无需安装证书。", size = 14)
                            Label(live.fingerprint.chunked(8).joinToString(" "), size = 14)
                        }
                        SettingsHint("一次性配对码，3 分钟内有效")
                        Label(live.session.code.chunked(4).joinToString("  "), Modifier.padding(horizontal = 16.dp), size = 26, strong = true)
                    }
                    proposal?.let { Label(it.summary, Modifier.padding(16.dp)) }
                }
                SettingsHint("离开此页、闲置 15 分钟或连接满 1 小时会断开。电脑上已保存的副本会保留。")
            }
            LeafButton(if (paired) "断开并撤销授权" else "取消配对", Modifier.fillMaxWidth().padding(horizontal = 20.dp), danger = true) {
                stop("连接已断开，本次授权已撤销。")
            }
        } else if (opening != null) {
            SettingsHint("正在生成临时证书…")
            Action("取消连接", Modifier.fillMaxWidth()) { stop("已取消，未共享文稿。") }
        } else if (loading) SettingsHint("正在读取文稿…")
        else if (failed) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 8.dp)) {
                SettingsHint("无法读取加密文稿。请检查本机存储空间后重试。")
                Action("重新读取文稿", Modifier.fillMaxWidth(), chosen = true) { refresh++ }
            }
        } else {
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list, contentPadding = PaddingValues(20.dp, 8.dp)) {
                item(key = "scope", contentType = "scope") {
                    Label("未配对", Modifier.padding(horizontal = 16.dp, vertical = 6.dp).semantics { heading() }, size = 17, strong = true)
                    if (status.isNotEmpty()) Label(status, Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite }, size = 15)
                    SettingsHint("在同一可信局域网上，电脑只能阅读和导出你选中的文稿，不能改动原稿。")
                    if (pages.size > 5 || filter.isNotEmpty()) Row(Modifier.padding(horizontal = 16.dp)) {
                        Entry(filter, "查找标题或书名", Modifier.weight(1f)) { filter = it.substringBefore('\n').take(80) }
                        if (filter.isNotEmpty()) Action("清空") { filter = "" }
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Label("共享文稿 · 已选 ${selected.size} 篇", Modifier.weight(1f).padding(start = 16.dp, top = 10.dp, bottom = 10.dp),
                            size = 14, strong = true, color = muted)
                        if (selected.isNotEmpty()) Action("清空选择") { selected = emptySet(); replies = false }
                    }
                    if (hidden > 0) SettingsHint("另有 $hidden 篇已选文稿不在搜索结果中，也将共享。")
                    if (visible.isEmpty()) SettingsHint(if (pages.isEmpty()) "还没有可共享的文稿。" else "没有匹配的文稿。")
                }
                items(visible, key = { "paper:${it.id}" }, contentType = { "paper" }) { paper ->
                    LeafSwitch(paper.nameForDesktop(), paper.id in selected, if (paper.privateEdits) "含独处内容" else "") { checked ->
                        selected = if (checked) selected + paper.id else selected - paper.id
                        if (checked && paper.privateEdits) chat = false
                        if (selected.isEmpty()) replies = false
                    }
                }
                item(key = "access", contentType = "access") {
                    SettingsGroup("本次授权") {
                        LeafSwitch("包含已有回答", replies, "同时共享相关提问。", enabled = selected.isNotEmpty()) { replies = it }
                        LeafSwitch("允许电脑对话", chat && !quiet && !privateSelection, enabled = !quiet && !privateSelection) { chat = it }
                        if (quiet || privateSelection) SettingsHint("独处中或所选文稿含独处内容时，只允许阅读和导出。")
                        else if (chat) SettingsHint("提问和引用会发给模型，可能产生费用。电脑不能调用手机工具。")
                        else SettingsHint("允许对话时，可以不共享文稿。")
                    }
                }
            }
            LeafButton(if (proposal == null) "选择文稿或允许对话" else if (selected.isEmpty()) "核对授权 · 仅对话" else "核对授权 · ${selected.size} 篇",
                Modifier.fillMaxWidth().padding(horizontal = 20.dp), enabled = proposal != null) {
                focus.clearFocus()
                review = proposal
            }
        }
    }
    LaunchedEffect(status) { if (status.isNotEmpty()) list.scrollToItem(0) }
    review?.takeIf { !offline && it == proposal }?.let { grant ->
        SettingsConfirmation("允许本次电脑连接？", grant.confirmation(), "仅本次，开始配对", { review = null }) { begin(grant) }
    }
}

private fun Paper.nameForDesktop() = title.ifBlank { text.lineSequence().firstOrNull { it.isNotBlank() }?.take(42) ?: "无标题" }
