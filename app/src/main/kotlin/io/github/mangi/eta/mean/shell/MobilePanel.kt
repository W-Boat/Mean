package io.github.mangi.eta.mean.shell

import android.content.Context
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebMessage
import android.webkit.WebMessagePort
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import io.github.mangi.eta.mean.time.MeanTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.io.ByteArrayInputStream

private const val ORIGIN = "https://mean.invalid"
private const val ENTRY = "$ORIGIN/mobile/index.html"

// This origin belongs only to this WebView. Neither the LAN server nor a remote page gets a port.
internal fun mobileAsset(url: String): String? = when (url) {
    ENTRY -> "mobile/index.html"
    "$ORIGIN/mobile/mobile.css" -> "mobile/mobile.css"
    "$ORIGIN/mobile/mobile.js" -> "mobile/mobile.js"
    else -> null
}

private class PanelHost(context: Context) : FrameLayout(context) {
    private var web: WebView? = null
    private var pipe: WebMessagePort? = null
    private var snapshot = ""
    private var gone = false
    var receive: (String) -> Unit = {}
    var failed: () -> Unit = {}

    private val client = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true

        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
            val path = mobileAsset(request.url.toString())
            val content = if (request.method == "GET" && path != null && request.isForMainFrame == (request.url.toString() == ENTRY)) {
                runCatching { context.assets.open(path) }.getOrNull()
            } else null
            if (content == null) return WebResourceResponse("text/plain", "UTF-8", 403, "Forbidden", emptyMap(), ByteArrayInputStream(byteArrayOf()))
            val mime = when (path) {
                "mobile/mobile.js" -> "text/javascript"
                "mobile/mobile.css" -> "text/css"
                else -> "text/html"
            }
            return WebResourceResponse(mime, "UTF-8", 200, "OK", mapOf(
                "Cache-Control" to "no-store", "X-Content-Type-Options" to "nosniff",
                "Content-Security-Policy" to "default-src 'none'; script-src 'self'; style-src 'self'; connect-src 'none'; base-uri 'none'; frame-ancestors 'none'; form-action 'none'"
            ), content)
        }

        override fun onPageFinished(view: WebView, url: String) {
            if (view !== web || url != ENTRY || view.url != ENTRY || pipe != null || gone) return
            runCatching {
                val ports = view.createWebMessageChannel()
                pipe = ports[0]
                ports[0].setWebMessageCallback(object : WebMessagePort.WebMessageCallback() {
                    override fun onMessage(port: WebMessagePort, message: WebMessage) {
                        if (ports[0] === pipe && !gone && view.url == ENTRY) message.data?.let(receive)
                    }
                })
                view.postWebMessage(WebMessage("mean:bind", arrayOf(ports[1])), ORIGIN.toUri())
                send(snapshot)
            }.onFailure { failed() }
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            if (view === web) {
                release()
                failed()
            }
            return true
        }
    }

    fun start(background: Int) {
        runCatching {
            val browser = WebView(context)
            web = browser
            browser.setBackgroundColor(background)
            browser.isSaveEnabled = false
            browser.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            browser.importantForContentCapture = View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS
            browser.settings.apply {
                allowFileAccess = false
                allowContentAccess = false
                blockNetworkLoads = true
                domStorageEnabled = false
                cacheMode = WebSettings.LOAD_NO_CACHE
                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                javaScriptCanOpenWindowsAutomatically = false
                setGeolocationEnabled(false)
                // Only the packaged script runs, with no Java object exposed to JavaScript.
                javaScriptEnabled = true
            }
            browser.webViewClient = client
            addView(browser, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            browser.loadUrl(ENTRY)
        }.onFailure { post { if (!gone) failed() } }
    }

    fun display(json: String, background: Int) {
        if (json == snapshot || gone) return
        web?.setBackgroundColor(background)
        snapshot = json
        if (pipe != null) send(json)
    }

    fun send(text: String) {
        if (!gone && text.isNotEmpty()) runCatching { pipe?.postMessage(WebMessage(text)) }.onFailure { failed() }
    }

    fun showKeyboard() {
        web?.let { browser ->
            browser.requestFocus()
            browser.post { if (web === browser) context.getSystemService(InputMethodManager::class.java)?.showSoftInput(browser, 0) }
        }
    }

    fun release() {
        gone = true
        receive = {}
        snapshot = ""
        runCatching { pipe?.close() }
        pipe = null
        val browser = web ?: return
        web = null
        removeView(browser)
        browser.destroy()
    }
}

@Composable
internal fun MobilePanel(desk: Desk, modifier: Modifier, dark: Boolean, motion: Boolean,
                         pickImage: () -> Unit, insertLink: () -> Unit, onClassic: () -> Unit) {
    val route = desk.mobileRoute
    val paperId = desk.paper.id
    val command = desk.sheetCommand
    val offline by desk.engine.offline.collectAsState()
    val files by desk.files.items.collectAsState()
    val tasks = if (route == "tasks") MeanTime.entries.collectAsState().value else null
    val colors = Ink.current
    val visible = desk.page == Page.WRITE && desk.pane == 1 && desk.height > .18f && !desk.classicPanel
    var ready by remember(paperId) { mutableStateOf(false) }
    var rendererFailed by remember(paperId) { mutableStateOf(false) }
    var showLoading by remember(paperId) { mutableStateOf(false) }
    var rows by remember(paperId, route, command) { mutableStateOf(emptyList<MobileRow>()) }
    var listStatus by remember(paperId, route, command) { mutableStateOf("loading") }
    LaunchedEffect(paperId, route, command, tasks) {
        if (route == "library" || route == "tasks") {
            try {
                rows = desk.mobileList(route)
                listStatus = "ready"
            }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { rows = emptyList(); listStatus = "error" }
        }
    }
    fun navigate(to: String) {
        desk.mobileRoute = to
        desk.sheetCommand++
        if (to !in answerRoutes) desk.height = .94f
        desk.focusChat = false
    }
    fun classic(pane: Int) {
        desk.focusChat = false
        desk.show(pane, .94f)
        if (pane == 1) {
            onClassic()
            desk.classicPanel = true
        }
    }
    val back = mobileBack(route)
    BackHandler(visible && back != null && desk.pending == null && desk.incoming == null) {
        if (back != null) navigate(back)
    }
    LaunchedEffect(paperId, ready, rendererFailed, visible) {
        if (!visible) return@LaunchedEffect
        if (!rendererFailed && !ready) {
            delay(300)
            showLoading = true
            delay(5700)
            rendererFailed = true
        }
        if (rendererFailed && desk.paper.id == paperId && desk.pane == 1 && !desk.classicPanel) {
            // Do not change the saved preference or discard a pending question on a transient failure.
            onClassic()
            desk.classicPanel = true
            desk.notice("网页面板无法加载，已回到原生回答卡")
        }
    }
    // The page consumes the restore value only on entry. Do not rebuild the answer for each IME edit.
    val fileCount = files.count { it.paperId == paperId }
    val current = desk.active
    val snapshot = remember(paperId, route, command, dark, motion, rows, listStatus, offline, fileCount, desk.focusChat,
        desk.options, desk.questionOptions, desk.questionParent, desk.paper.title, desk.paper.text.length, desk.paper.replies, current,
        desk.paper.privateEdits, desk.paper.book, ready, visible) {
        desk.mobileJson(route, command, dark, motion, desk.mobileDraft, rows, offline, fileCount, listStatus,
            allowFocus = visible)
    }
    val onEvent by rememberUpdatedState<(PanelHost, String) -> Unit>(fun(host, raw) {
        if (desk.paper.id != paperId || rendererFailed) return
        val cmd = mobileCommand(raw, paperId) ?: return
        if (cmd.action == "ready") { ready = true; return }
        if (!ready || desk.page != Page.WRITE || desk.height <= .18f || desk.pane != 1 || desk.classicPanel ||
            desk.mobileRoute != route || desk.sheetCommand != command || desk.pending != null || desk.incoming != null ||
            !cmd.availableOn(route)) {
            if (cmd.action == "ask") host.send("{\"retry\":\"ask\"}")
            return
        }
        when (cmd.action) {
            "route" -> navigate(cmd.value)
            "focused" -> if (desk.focusChat) {
                desk.focusChat = false
                host.showKeyboard()
            }
            "position" -> desk.mobileView.rememberPosition(route, current?.id, cmd.value.toInt())
            "search" -> desk.mobileView.search = cmd.value
            "reload" -> desk.sheetCommand++
            "target" -> if (cmd.value.isEmpty() || cmd.value == desk.mobileTarget()) desk.questionParent = cmd.value
            "draft" -> {
                if (cmd.value.isEmpty()) desk.questionParent = null
                else if (desk.questionParent == null) desk.questionParent = desk.mobileTarget()
                desk.mobileDraft = cmd.value
            }
            "ask" -> {
                val reply = desk.active
                val target = desk.mobileTarget()
                val parent = desk.questionParent ?: target
                if (!desk.ready || desk.quote != null || reply?.streaming == true || reply?.id != current?.id ||
                    parent.isNotEmpty() && parent != target || desk.mobileDraft != cmd.value) {
                    host.send("{\"retry\":\"ask\"}")
                    return
                }
                val follow = parent.isNotEmpty()
                if (!follow && desk.questionParent == "" && reply != null) {
                    desk.updateQuestionOptions(desk.questionOptions.copy(contextHistory = false))
                }
                val id = desk.ask(cmd.value.trim(), action = if (follow) CONTINUE_DISCUSSION else "",
                    parentId = parent.takeIf { follow }, submitted = !follow)
                val approval = desk.pending
                if (desk.page == Page.TASKS) {
                    host.send("{\"retry\":\"ask\"}")
                } else if (id != null && approval != null && approval.decision.id == id) {
                    desk.pending = approval.copy(fromComposer = true)
                    host.send("{\"retry\":\"ask\"}")
                } else if (id != null) {
                    desk.mobileDraft = ""
                    desk.questionParent = null
                    host.send("{\"ack\":\"ask\"}")
                } else host.send("{\"retry\":\"ask\"}")
            }
            "new" -> desk.quickEntry(QuickEntry.WRITE)
            "close" -> desk.closeSheet()
            "link" -> insertLink()
            "image" -> pickImage()
            "advancedReply" -> classic(1)
            "advancedContext" -> classic(2)
            "files" -> classic(3)
            "model" -> classic(0)
            "setup" -> desk.openPage(Page.SETUP)
            "desktop" -> desk.openPage(Page.DESKTOP)
            "personality" -> desk.openPage(Page.PERSONALITY)
            "advancedSettings" -> desk.openPage(Page.APPEARANCE)
            "advancedLibrary" -> desk.leave {
                if (desk.sheetCommand == command && desk.page == Page.WRITE) desk.openPage(Page.LIBRARY)
            }
            "advancedTasks" -> { desk.taskId = null; desk.openPage(Page.TASKS) }
            "classic" -> { desk.configure(desk.options.copy(webPanel = false)); classic(1) }
            else -> {
                if (!desk.applyMobile(cmd, rows)) desk.notice("内容已更新，请重新选择")
            }
        }
    })
    Box(if (ready) modifier.testTag("mean_mobile_ready") else modifier, contentAlignment = Alignment.Center) {
        AndroidView(modifier = Modifier.fillMaxSize().alpha(if (ready) 1f else 0f), factory = { context ->
            PanelHost(context).apply {
                failed = { rendererFailed = true }
                receive = { raw -> onEvent(this, raw) }
                start(colors.sheet.toArgb())
            }
        }, onReset = null, onRelease = { it.release() }, update = { it.display(snapshot, colors.sheet.toArgb()) })
        if (!ready && showLoading) Label("正在打开…", size = 14, color = colors.muted)
    }
}
