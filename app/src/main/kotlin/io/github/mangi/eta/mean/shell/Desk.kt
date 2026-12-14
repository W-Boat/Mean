package io.github.mangi.eta.mean.shell

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.mangi.eta.mean.MeanVault
import io.github.mangi.eta.mean.Paper
import io.github.mangi.eta.mean.Reply
import io.github.mangi.eta.mean.editor.Departure
import io.github.mangi.eta.mean.editor.EditorController
import io.github.mangi.eta.mean.editor.EditorEdit
import io.github.mangi.eta.mean.editor.ReplyGesture
import io.github.mangi.eta.mean.engine.MeanEngine
import io.github.mangi.eta.mean.files.AttachmentStore
import io.github.mangi.eta.mean.engine.inlineCaption
import kotlinx.coroutines.flow.first
import io.github.mangi.eta.mean.library.PaperLibrary
import io.github.mangi.eta.mean.mind.*
import io.github.mangi.eta.mean.time.MeanTime
import io.github.mangi.eta.ui.IncomingShareRequest
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString

internal enum class Page { WRITE, LIBRARY, TASKS, PERSONALITY, APPEARANCE, FEEDBACK, REPLACE, PERMISSION, ECHOES, SETUP, DESKTOP,
    UTILITIES, EXAMPLES, TYPING, GESTURES, ABOUT, READER, ANSWER_MENU }

@Serializable
internal data class PaperOptions(
    val theme: Int = 1,
    val autoFocus: Boolean = true,
    val quiet: Boolean = false,
    val hide: Boolean = false,
    val motion: Boolean = true,
    val breathing: Boolean = true,
    val shortcuts: Boolean = true,
    val font: Float = 18f,
    val spacing: Float = 1.75f,
    val margins: Float = 24f,
    val serif: Boolean = true,
    val indent: Int = 0,
    val gap: Float = 0f,
    val focus: Boolean = false,
    val typewriter: Boolean = false,
    val markdown: Boolean = true,
    val autoPairs: Boolean = true,
    val dialogueEnter: Boolean = true,
    val dragKeyboard: Boolean = true,
    val departure: String = "",
    val autoBook: Boolean = false,
    val fixedColor: Boolean = true,
    val contextBook: Boolean = true,
    val contextHistory: Boolean = true,
    val contextLocal: Boolean = true,
    val retainInstructions: Boolean = false,
    val family: String = "",
    val discovered: Boolean = false,
    val automaticSend: Boolean = false,
    val notificationAsked: Boolean = false,
    val webPanel: Boolean = false,
    val markdownPairs: Boolean = true,
    val paperHeader: Boolean = false,
    val speed: Int = 1,
    val pauseSeconds: Int = 3,
    val haptic: Boolean = true,
    val glass: Boolean = true,
    val literal: Boolean = false,
    @kotlinx.serialization.Transient val fullPaper: Boolean = false,
)

internal data class ReferenceScope(val local: Boolean, val history: Boolean, val book: Boolean, val fullPaper: Boolean = false) {
    constructor(p: PaperOptions) : this(p.contextLocal, p.contextHistory, p.contextBook, p.fullPaper)
    fun applyTo(p: PaperOptions) = p.copy(contextLocal = local, contextHistory = history, contextBook = book, fullPaper = fullPaper)
}

internal data class SelectedSource(val id: String, val version: Int, val fingerprint: String, val vision: Boolean)

internal data class Call(val paper: Paper, val decision: MindDecision, val question: String,
    val instruction: String = "", val chat: Boolean = false, val start: Int = -1, val end: Int = -1,
    val deep: Boolean = false, val tools: Boolean = false, val once: Boolean = false,
    val referenceScope: ReferenceScope? = null, val fromComposer: Boolean = false,
    val parentId: String? = null, val submitted: Boolean = false, val confirmedLocal: Boolean = false,
    val references: Set<SelectedSource> = emptySet()) {
    val directCommand get() = submitted && decision.explicit && decision.approvedInstruction &&
        start < 0 && instruction.isBlank() && !chat && parentId.isNullOrEmpty()
}

internal data class PromptLine(val start: Int, val symbol: String, val base: Paper,
    val input: String = "", val cursor: Int = start,
    val waiting: Reply = Reply(anchor = start, waiting = true, reason = "等待你的指令"))
internal class Undo(val title: String, val action: () -> Unit, val button: String? = null)

/** Serial application-scoped writer. A closing activity cannot cancel a committed edit. */
private object JournalWriter {
    val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    val mutex = Mutex()
    private val queue = kotlinx.coroutines.channels.Channel<suspend () -> Unit>(kotlinx.coroutines.channels.Channel.UNLIMITED)
    init { scope.launch { for (op in queue) mutex.withLock { op() } } }
    fun submit(op: suspend () -> Unit) { check(queue.trySend(op).isSuccess) }
}

internal class Desk @JvmOverloads constructor(val app: Application, val mind: MeanMind = MeanMind(app)) : AndroidViewModel(app) {
    val vault = MeanVault(app)
    val library = PaperLibrary(vault)
    val engine = MeanEngine(app)
    val files = AttachmentStore(app, viewModelScope)
    val editor = EditorController()
    var provenance = ProvenanceHistory()
        private set
    private val histories = linkedMapOf<String, Pair<Long, ProvenanceHistory>>()

    fun forgetPaper(id: String) {
        histories.remove(id)
        editor.forgetPosition(id)
        if (paper.id == id) provenance.clear()
        mind.forgetPaper(id)
        files.removePaper(id)
    }
    val runs = mutableMapOf<String, Job>()
    val startedCalls = LinkedHashSet<String>()
    val automatic = mutableSetOf<String>()
    var paper by mutableStateOf(Paper())
    var options by mutableStateOf(PaperOptions())
        private set
    var ready by mutableStateOf(false)
    var foreground by mutableStateOf(false)
    var page by mutableStateOf(Page.WRITE)
    private val parents = ArrayDeque<Page>()
    var modelSettingsRequested by mutableStateOf(false)
    var addModelRequested by mutableStateOf(false)
    var showCleanup by mutableStateOf(false)
    var toolboxPending by mutableStateOf(false)
    var answerRoute by mutableStateOf("")
    val answerDraftMode = AnswerDraftMode()
    val rootPage: Page get() = parents.firstOrNull { it != Page.WRITE } ?: page
    fun openAnswerMenu(route: String) { answerRoute = route; openPage(Page.ANSWER_MENU) }
    fun openUtilities() = openPage(Page.UTILITIES)
    fun openCompanion() = openPage(Page.PERSONALITY)
    fun openGestures() = openPage(Page.GESTURES)
    fun openExamples() = openPage(Page.EXAMPLES)
    fun openTyping() = openPage(Page.TYPING)
    fun openReader() = openPage(Page.READER)
    fun openAbout() = openPage(Page.ABOUT)
    fun openCleanup() { showCleanup = true }
    fun closePages() {
        taskId = null
        taskDraft = ""
        writingSettingsRequested = ""
        modelSettingsRequested = false
        addModelRequested = false
        pending = null
        openPage(Page.WRITE)
        closeSheet()
    }
    fun setPaperPrivate(value: Boolean) {
        if (paper.privateEdits == value) return
        debounce?.cancel()
        bookJob?.cancel()
        pending = null
        stopAll()
        discardTransient()
        resetScope()
        paper = paper.copy(privateEdits = value, revision = paper.revision + 1)
        flush(force = true)
    }
    fun keepInstruction(text: String) {
        if (text.isBlank() || composing || editor.busy || pending != null) return
        cancelPrompt()
        val before = paper
        val at = before.selection.coerceIn(0, before.text.length)
        val next = before.retireInline().insert(at, at, text)
        paper = next.copy(privateEdits = next.privateEdits || options.quiet)
        provenance.record(before, paper)
        questionDraft.value = ""
        questionParent = null
        closePages()
        editor.sync(paper)
        changed()
    }
    var writingSettingsRequested by mutableStateOf("")
    val questionDraft = mutableStateOf("")
    var questionParent by mutableStateOf<String?>(null)
    val readingDraft = mutableStateOf("")
    private var nextScope by mutableStateOf<ReferenceScope?>(null)
    val questionOptions get() = nextScope?.applyTo(options) ?: options
    fun updateQuestionOptions(p: PaperOptions) { nextScope = ReferenceScope(p) }
    fun resetScope() { nextScope = null }

    fun openPage(destination: Page) {
        if (destination == page) return
        if (page == Page.PERMISSION || page == Page.REPLACE || page == Page.FEEDBACK) {
            pending = null
            feedbackInput = ""
            page = Page.WRITE
            if (destination == Page.WRITE) return
        }
        if (page == Page.WRITE && draft != null) cancelPrompt()
        if (destination != Page.WRITE) {
            debounce?.cancel()
            bookJob?.cancel()
            automatic.toList().forEach(::cancel)
        }
        editor.hideKeyboard()
        if (page == Page.WRITE || destination == Page.WRITE) parents.clear()
        if (destination in parents) {
            while (parents.isNotEmpty() && parents.removeLast() != destination) Unit
        } else if (destination != Page.WRITE) parents.addLast(page)
        page = destination
    }

    fun openModelSettings() {
        modelSettingsRequested = true
        openPage(Page.APPEARANCE)
    }

    fun backToSource() {
        if (page == Page.TASKS) { taskId = null; taskDraft = "" }
        if (page == Page.APPEARANCE) {
            writingSettingsRequested = ""
            modelSettingsRequested = false
            addModelRequested = false
        }
        page = parents.removeLastOrNull() ?: Page.WRITE
    }
    var route by mutableStateOf(CardRoute())
        private set
    var pane: Int
        get() = route.current.code
        set(value) { route = route.select(PaperCard.from(value)) }
    var height by mutableStateOf(0f)
    var focused by mutableStateOf("")
    var taskId by mutableStateOf<String?>(null)
    var taskDraft by mutableStateOf("")
    var focusChat by mutableStateOf(false)
    var quote by mutableStateOf<Reply?>(null)
    var toolsHome by mutableStateOf(false)
    fun openPaperMenu() {
        openUtilities()
    }
    var listening by mutableStateOf(false)
        private set
    var savedRevision by mutableStateOf(-1L)
        private set
    var transient by mutableStateOf<Reply?>(null)
    var pending by mutableStateOf<Call?>(null)
    var incoming by mutableStateOf<IncomingShareRequest?>(null)
    var draft by mutableStateOf<PromptLine?>(null)
    var message by mutableStateOf<Undo?>(null)
    var failure by mutableStateOf(false)
    var previous by mutableStateOf<String?>(null)
    var echoes by mutableStateOf<List<Paper>>(emptyList())
    var feedbackInput by mutableStateOf("")
    var sheetCommand by mutableStateOf(0)
    var mobileRoute by mutableStateOf("chat")
    var classicPanel by mutableStateOf(false)
    var mobileView = MobileViewState()
    var mobileDraft: String
        get() = questionDraft.value
        set(value) { questionDraft.value = value }
    var wantNotification by mutableStateOf(false)
    private var debounce: Job? = null
    private var bookJob: Job? = null
    private var persist: Job? = null
    var composing by mutableStateOf(false)
        private set
    private var disabledBookFor = ""
    private var restoreOnce = false
    private var loadSerial = 0L
    private var lastObservation: Pair<String, Long>? = null
    private var optionWrite = 0L
    internal val cleanupAllowed get() = ready && !composing && !editor.busy && draft == null
    internal fun prepareCleanup() {
        debounce?.cancel()
        bookJob?.cancel()
        pending = null
        discardTransient()
        stopAll()
        closePages()
        focused = ""
    }

    internal fun reconcileCards(hasFiles: Boolean) {
        val next = route.files(hasFiles)
        if (next.current != route.current) sheetCommand++
        route = next
    }

    init {
        viewModelScope.launch {
            mind.state.collect { policy ->
                if (policy.waitingForSummons(System.currentTimeMillis())) {
                    automatic.toList().forEach(::cancel)
                    if (draft == null && !listening && transient?.waiting == true) discardTransient()
                }
            }
        }
    }
    val active get() = paper.replies.find { it.id == focused } ?: transient?.takeIf { it.id == focused }
        ?: paper.replies.lastOrNull { !it.chat }
    val withAttachments get() = files.items.value.any { it.paperId == paper.id }
    fun referenceSelection(id: String) = files.items.value.asSequence().filter { it.paperId == id && it.selected }
        .map { SelectedSource(it.id, it.indexVersion, it.fingerprint, it.vision) }.toSet()
    private val canLearn get() = !options.quiet && mind.state.value.learn && mind.state.value.enabled(paper)

    private var restoreId: String? = null
    private var returnPoint: PaperReturn? = null
    fun retryRestore() = restore(restoreId, returnPoint)
    fun restore(id: String?, position: PaperReturn? = null) {
        if (restoreOnce) return
        restoreId = id
        returnPoint = position
        restoreOnce = true
        viewModelScope.launch {
            val result = CompletableDeferred<Pair<PaperOptions, Paper?>>()
            JournalWriter.submit {
                runCatching {
                    val prefs = readPaperOptions(vault.read("desk/options"))
                    val last = id ?: vault.read("desk/last")
                    prefs to last?.let(library::load)
                }.fold({ result.complete(it) }, { result.completeExceptionally(it) })
            }
            try {
                val (prefs, saved) = result.await()
                val restored = saved ?: position?.takeIf { it.id == id && it.blank && it.revision == 0L }?.let { Paper(id = it.id) }
                applyRestored(prefs, restored, resume = id != null)
                if (id != null && restored?.id == id) position?.applyTo(this@Desk)
                returnPoint = null
            } catch (err: Exception) {
                if (err is CancellationException) throw err
                failure = true
                restoreOnce = false
            }
        }
        viewModelScope.launch(Dispatchers.IO) { runCatching { MeanTime.restore(app) } }
    }

    internal fun applyRestored(prefs: PaperOptions, saved: Paper?, resume: Boolean) {
        persist?.cancel()
        if (failure) message = null
        failure = false
        options = prefs
        if (resume && saved != null) {
            paper = saved.stoppedOnLoad().indexed()
            savedRevision = saved.revision
        } else previous = saved?.id
        mind.switchPaper(paper.id, options.quiet)
        ready = true
    }

    fun configure(value: PaperOptions) {
        if (value.quiet != options.quiet) mind.switchPaper(paper.id, value.quiet)
        if (value.quiet && !options.quiet) {
            nextScope = null
            debounce?.cancel()
            bookJob?.cancel()
            discardTransient(Departure.INK)
            pending = null
            listening = false
            quote = null
            stopAll()
            paper = paper.retireInline()
            closeSheet()
            cancelPrompt()
        }
        if (options.automaticSend && !value.automaticSend) automatic.toList().forEach(::cancel)
        if (value.hide && !options.hide) {
            debounce?.cancel()
            automatic.toList().forEach(::cancel)
            if (draft == null && transient?.waiting == true) discardTransient()
        }
        options = value
        val ticket = ++optionWrite
        JournalWriter.submit {
            runCatching { vault.write("desk/options", deskJson.encodeToString(value)) }
                .onFailure { viewModelScope.launch {
                    if (ticket == optionWrite) notice("设置未保存，请检查存储空间 · 重试") { configure(options) }
                } }
        }
    }

    fun offline(value: Boolean) {
        if (value) stopAll()
        engine.setOffline(value)
        viewModelScope.launch(Dispatchers.IO) { MeanTime.setOffline(app, value) }
    }

    fun notice(text: String, action: (() -> Unit)? = null) {
        message = if (action == null) Undo(text, {}) else Undo(text.substringBeforeLast(" · ", text), action,
            text.substringAfterLast(" · ", "查看").removePrefix("点此"))
    }
    fun show(which: Int = 1, fraction: Float = .56f) {
        debounce?.cancel()
        bookJob?.cancel()
        toolsHome = false
        visitedEdge = true
        if (height == 0f || which == PaperCard.ANSWER.code && focusChat) mobileRoute = "chat"
        if (height == 0f && which == PaperCard.ANSWER.code && quote == null) classicPanel = false
        pane = which
        height = fraction.coerceIn(0f, .94f)
        sheetCommand++
    }

    var visitedEdge = false
        private set

    fun openTools() {
        show(PaperCard.ANSWER.code, .56f)
    }

    fun closeSheet() {
        toolsHome = false
        if (questionDraft.value.isBlank()) { questionParent = null; resetScope(); answerDraftMode.reset() }
        sheetCommand++
        height = 0f
        focusChat = false
        quote = null
    }

    fun changed() {
        persist?.cancel()
        persist = viewModelScope.launch { delay(360); flush() }
    }

    fun flush(force: Boolean = false, checkpoint: Paper? = null, then: (() -> Unit)? = null) {
        persist?.cancel()
        if (!ready || page == Page.LIBRARY) return
        val snapshot = paper
        val hasFile = force || withAttachments
        JournalWriter.submit {
            val saved = runCatching {
                checkpoint?.takeIf { it.id == snapshot.id }?.let { library.save(it, force = true) }
                library.save(snapshot, force = hasFile)
                if (snapshot.text.isNotBlank() || snapshot.replies.isNotEmpty() || hasFile) vault.write("desk/last", snapshot.id)
            }
            viewModelScope.launch {
                // Completion and retry belong to the document that initiated this write.
                if (snapshot.id != paper.id) return@launch
                if (saved.isFailure) {
                    failure = true
                    notice("保存未完成 · 点此重试") { flush(force, checkpoint, then) }
                } else {
                    savedRevision = snapshot.revision
                    if (failure) message = null
                    failure = false
                    if (paper.text == snapshot.text && paper.revision == snapshot.revision) then?.invoke()
                }
            }
        }
    }

    fun leave(next: () -> Unit) {
        debounce?.cancel()
        bookJob?.cancel()
        cancelPrompt()
        discardTransient()
        stopAll()
        val snapshot = paper
        flush { if (paper == snapshot) next() else notice("文稿已变化，请再次操作") }
    }

    fun switch(to: Paper) {
        loadSerial++
        cancelPrompt()
        if (paper.id != to.id) {
            histories[paper.id] = paper.revision to provenance
            editor.leaving(paper.id)
            provenance = histories.remove(to.id)?.takeIf { it.first == to.revision }?.second ?: ProvenanceHistory()
            if (histories.size > 3) histories.remove(histories.keys.first())
        } else if (paper.text != to.text || paper.origins != to.origins) provenance.clear()
        lastObservation = null
        route = CardRoute(hasFiles = files.items.value.any { it.paperId == to.id })
        sheetCommand++
        taskDraft = ""
        echoes = emptyList()
        feedbackInput = ""
        answerRoute = ""
        answerDraftMode.reset()
        addModelRequested = false
        toolboxPending = false
        showCleanup = false
        failure = false
        questionDraft.value = ""
        questionParent = null
        readingDraft.value = ""
        nextScope = null
        parents.clear()
        writingSettingsRequested = ""
        modelSettingsRequested = false
        savedRevision = if (to.text.isNotBlank() || to.replies.isNotEmpty()) to.revision else -1L
        quote = null
        listening = false
        toolsHome = false
        mobileView = MobileViewState()
        mobileRoute = "chat"
        classicPanel = false
        focusChat = false
        debounce?.cancel()
        persist?.cancel()
        bookJob?.cancel()
        stopAll()
        previous = null
        message = null
        draft = null
        page = Page.WRITE
        height = 0f
        focused = ""
        pending = null
        transient = null
        composing = false
        paper = to.stoppedOnLoad().indexed()
        mind.switchPaper(paper.id, options.quiet)
    }

    fun load(id: String) = viewModelScope.launch {
        val ticket = ++loadSerial
        val from = paper
        val source = page
        val found = withContext(Dispatchers.IO) { runCatching { library.load(id) }.getOrNull() }
        if (ticket != loadSerial || from != paper || page != source) return@launch
        if (found != null) switch(found) else notice("未找到这份文稿")
    }

    fun attach(share: IncomingShareRequest) {
        incoming = null
        val uris = share.uris.mapNotNull { runCatching { Uri.parse(it) }.getOrNull() }
            .filter { it.scheme == "content" && it.authority != "${app.packageName}.fileprovider" }
        if (uris.isEmpty() && share.text.isNullOrBlank()) { notice("无法读取这份分享"); return }
        files.importShared(paper.id, uris, share.text)
        previous = null
        flush(force = true)
        show(PaperCard.READING.code, .56f)
    }

    fun selection(start: Int, end: Int) {
        draft?.let { line ->
            if (start in line.start..line.start + line.input.length && end in line.start..line.start + line.input.length) {
                if (line.cursor != end) draft = line.copy(cursor = end)
            } else if (!composing) {
                val mapped = if (end < line.start) end else end - line.input.length
                paper = paper.copy(selection = mapped.coerceIn(0, paper.text.length))
                cancelPrompt()
            }
            return
        }
        if (end !in 0..paper.text.length) return
        if (end != paper.selection || start != end) {
            debounce?.cancel()
            discardTransient()
            automatic.toList().forEach(::cancel)
            paper = paper.copy(selection = end)
        }
    }

    fun cancelPrompt() {
        if (draft == null) return
        draft = null
        discardTransient()
        editor.sync(paper, discardPrompt = true)
        composing = false
    }

    private fun editPrompt(line: PromptLine, edit: EditorEdit) {
        composing = edit.composing
        val next = line.editWithin(edit)
        if (next == null || line.base.text != paper.text || paper.id != line.base.id) {
            cancelPrompt()
            return
        }
        if (!edit.composing && !edit.history && !edit.pasted) {
            if (line.symbol == "@" && next.input.length == 1) {
                val merged = wakeAt("@${next.input}", 2, mind.state.value)?.takeIf { it.start == 0 }
                if (merged != null) {
                    editor.dissolveSymbol(line.start, line.start + 1)
                    editor.sync(paper)
                    draft = line.copy(symbol = merged.symbol, input = "", cursor = line.start)
                    if (merged.intent == MindIntent.COMPANION) listenOnly()
                    return
                }
            }
            if (next.input.endsWith('\n') && edit.selection == line.start + next.input.length &&
                (edit.committedInput == "\n" || edit.count == 1 && edit.text.getOrNull(edit.start) == '\n')) {
                val instruction = next.input.trim()
                cancelPrompt()
                if (instruction.isNotEmpty()) ask(instruction, symbol = line.symbol, submitted = true)
                return
            }
        }
        draft = next
        transient = line.waiting.copy(anchor = next.cursor)
    }

    fun edit(e: EditorEdit) {
        debounce?.cancel()
        bookJob?.cancel()
        draft?.let { line ->
            // Undoing the wake itself restores the literal prefix on the author stack.
            if (editor.promptActive || !e.history || line.input.isNotEmpty() || e.text == paper.text) {
                editPrompt(line, e)
                return
            }
            draft = null
            editor.setPrompt(false)
        }
        discardTransient()
        if (quote != null) quote = null
        if (height > 0f && page == Page.WRITE) closeSheet()
        automatic.toList().forEach { id ->
            val auto = paper.replies.find { it.id == id } ?: return@forEach
            cancel(id)
            if (auto.text.isBlank()) {
                mind.cancel(id)
                paper = paper.copy(replies = paper.replies.filterNot { it.id == id })
            }
        }
        previous = null
        if (!failure) message = null
        composing = e.composing
        // Keep completed exchanges available below the paper, but make room on the first keystroke.
        val old = paper.retireInline()
        paper = provenance.edit(old, e)
        if (options.quiet && old.text != e.text) paper = paper.copy(privateEdits = true)
        if (canLearn && !e.composing && !e.history && !e.pasted && e.before > 0 && e.count > 0) {
            old.origins.find { it.adoptionId.isNotBlank() && it.start <= e.start && it.end >= e.start + e.before }?.let { origin ->
                mind.edited(origin.source, old.text.substring(e.start, e.start + e.before), e.text.substring(e.start, e.start + e.count))
            }
        }
        old.replies.filter { it.streaming && paper.replies.none { r -> r.id == it.id && r.streaming } }
            .forEach { cancel(it.id) }
        changed()
        if (e.history || e.pasted || e.selectionStart != e.selection) {
            if (e.history) listening = false
            return
        }
        if (composing) return
        val alias = mind.state.value.alias
        val committed = e.committedInput
        val typedPrefix = (committed?.length ?: e.count) in 1..maxOf(2, alias.length + 1) && e.selection > 0 &&
            (committed == null || e.text.regionMatches(e.selection - committed.length, committed, 0, committed.length))
        val wake = if (typedPrefix && !options.literal) wakeAt(e.text, e.selection, mind.state.value) else null
        if (wake != null) {
            consume(wake)
            return
        }
        if (options.quiet || e.before > 0 && e.count == 0) return
        if (canLearn) mind.observeTyping(paper.id)
        observePause()
    }

    /** Samples share the paragraph and dialogue checks but can only offer a local cue. */
    fun observePause(rehearsal: Boolean = false) {
        if (options.quiet || composing) return
        val captured = paper
        if (listening) {
            debounce = viewModelScope.launch {
                delay(1700)
                if (listening && !options.quiet && !composing && paper.id == captured.id && page == Page.WRITE &&
                    paper.revision == captured.revision && paper.selection == captured.selection && height == 0f) {
                    transient = listeningCursor(captured.selection)
                }
            }
            return
        }
        if (!foreground || captured.privateEdits || lastObservation == (captured.id to captured.revision)) return
        debounce = viewModelScope.launch {
            if (options.hide) return@launch
            var last = 0L
            val minimum = options.pauseSeconds.coerceIn(3, 15) * 1000L
            for (ms in (mind.state.value.rhythm.checkpoints().toList() + minimum).distinct().sorted()) {
                if (ms < minimum) continue
                delay(ms - last)
                last = ms
                if (!foreground || composing || page != Page.WRITE || options.quiet || options.hide || height > 0f || captured.id != paper.id ||
                    captured.selection != paper.selection || captured.revision != paper.revision || runs.isNotEmpty()) return@launch
                val decision = mind.decide(captured, pauseMs = ms, hasFiles = withAttachments, learnTiming = !rehearsal)
                if (rehearsal && decision.action != MindAction.SILENT) {
                    transient = Reply(id = "trial-${captured.id}", anchor = captured.selection, waiting = true,
                        reason = "试写停笔，点按打开问题，确认后才发送。")
                    return@launch
                }
                when (decision.action) {
                    MindAction.SILENT -> Unit
                    MindAction.CURSOR -> if (transient?.waiting != true) {
                        if (decision.intent == MindIntent.COMPANION && asksForListening(currentLine(captured))) {
                            listenOnly()
                            return@launch
                        }
                        transient = Reply(anchor = captured.selection, waiting = true, reason = decision.reason)
                    }
                    MindAction.SUGGEST, MindAction.ANSWER -> {
                        val query = currentLine(captured)
                        if (query.isNotBlank()) {
                            lastObservation = captured.id to captured.revision
                            request(Call(captured, decision, query))
                        }
                        return@launch
                    }
                }
            }
        }
        if (!rehearsal && canLearn && options.autoBook && captured.book.isBlank() && captured.id != disabledBookFor && captured.text.length >= 12) {
            bookJob?.cancel()
            bookJob = viewModelScope.launch {
                delay(2400)
                val book = withContext(Dispatchers.IO) { runCatching { library.suggestBook(captured) }.getOrNull() }
                if (book != null && captured.id == paper.id && captured.revision == paper.revision && !options.quiet && page == Page.WRITE) {
                    paper = paper.copy(book = book)
                    changed()
                    notice("已关联《$book》 · 撤销") {
                        disabledBookFor = paper.id
                        paper = paper.copy(book = "")
                        changed()
                    }
                }
            }
        }
    }

    private fun consume(wake: Wake) {
        if (wake.end > paper.text.length || composing) return
        if (canLearn) mind.captureWake(paper.id)
        editor.dissolveSymbol(wake.start, wake.end)
        paper = paper.insert(wake.start, wake.end, "").copy(selection = wake.start)
        editor.sync(paper)
        listening = false
        if (wake.intent == MindIntent.COMPANION) {
            listenOnly()
            return
        }
        val entry = PromptLine(wake.start, wake.symbol, paper)
        draft = entry
        editor.setPrompt(true)
        transient = entry.waiting
    }

    private fun listeningCursor(at: Int) = Reply(anchor = at, waiting = true, reason = "只在这里陪你，不主动回应。")

    fun listenOnly() {
        debounce?.cancel()
        automatic.toList().forEach(::cancel)
        discardTransient(Departure.INK)
        cancelPrompt()
        closeSheet()
        if (options.quiet) {
            notice("独处中 · 恢复后只留光标") { configure(options.copy(quiet = false)); listenOnly() }
            return
        }
        listening = true
        paper = paper.retireInline()
        transient = listeningCursor(paper.selection).copy(preview = "好。")
    }

    fun resumeListeningMode() {
        listening = false
        if (transient?.waiting == true) discardTransient(Departure.INK)
    }

    fun ask(query: String, symbol: String = "@", base: Paper = paper, chat: Boolean = false,
            action: String = "", start: Int = -1, end: Int = -1, deep: Boolean = false,
            parentId: String? = null, submitted: Boolean = false): String? {
        if (query.isBlank() || draft != null || pending != null || paper.id != base.id || paper.text != base.text) return null
        debounce?.cancel()
        val follow = start < 0 && action == CONTINUE_DISCUSSION
        val instruction = if (follow && symbol == "@" && asksForListening(query)) query else action.ifBlank { query }
        val decision = mind.decide(if (options.quiet) base.copy(learning = false, privateEdits = true) else base,
            symbol = symbol, instruction = instruction, hasFiles = withAttachments, manual = true,
            learnTiming = submitted && start < 0 && !chat && !follow && parentId.isNullOrEmpty() && canLearn,
            allowCommands = submitted && start < 0 && action.isBlank() && !chat && parentId.isNullOrEmpty(),
            submitted = true)
        if (decision.action == MindAction.SILENT) return null
        if (decision.action == MindAction.CURSOR) {
            listenOnly()
            if (questionDraft.value.trim() == query) { questionDraft.value = ""; questionParent = null }
            return null
        }
        listening = false
        toolsHome = false
        request(Call(base, decision, query, action, chat, start, end, deep, referenceScope = ReferenceScope(questionOptions),
            parentId = parentId ?: active?.id?.takeIf { follow }, submitted = submitted, references = referenceSelection(base.id)))
        return decision.id.takeIf { it in startedCalls || pending?.decision?.id == it }
    }

    fun selectionAction(action: String, a: Int, b: Int) {
        if (draft != null || composing) return
        val from = minOf(a, b).coerceIn(0, paper.text.length)
        val to = maxOf(a, b).coerceIn(from, paper.text.length)
        if (from == to) {
            editor.focus()
            if (action == "唤醒" || currentLine(paper).isBlank()) editor.insert(mind.state.value.alias) else ask(currentLine(paper))
            return
        }
        if (action == "询问" || action == "讨论" || action == "唤醒") {
            debounce?.cancel()
            discardTransient()
            quote = Reply(question = paper.text.substring(from, to), start = from, end = to,
                anchor = to, baseRevision = paper.revision, waiting = true)
            focusChat = true
            show(1, .56f)
            classicPanel = true
            return
        }
        val symbol = when (action) { "查证" -> "@?"; "反驳" -> "@!"; "续写" -> "@+"; else -> "@" }
        show(1, .56f)
        editor.hideKeyboard()
        classicPanel = true
        ask(paper.text.substring(from, to), symbol, paper.copy(selection = to),
            action = "$action 选中的文字", start = from, end = to)
    }

    fun cancel(id: String) {
        runs.remove(id)?.cancel()
        automatic.remove(id)
        engine.cancel(id)
        if (transient?.id == id) transient = null
        if (paper.replies.any { it.id == id && it.streaming }) {
            update(id) { it.copy(streaming = false, error = "已停止") }
        }
    }

    fun stopAll() { runs.keys.toList().forEach(::cancel) }
    fun discardTransient(effect: Departure = Departure.INK) {
        transient?.let {
            if (it.id in runs) cancel(it.id)
            transient = null
            editor.depart(it.id, effect)
        }
    }

    fun update(id: String, change: (Reply) -> Reply) {
        if (transient?.id == id) transient = transient?.let(change) else if (paper.replies.any { it.id == id }) {
            paper = paper.copy(replies = paper.replies.map { if (it.id == id) change(it) else it },
                updatedAt = System.currentTimeMillis(), revision = paper.revision + 1)
            changed()
        }
    }

    private var pickingImage: Paper? = null
    fun chooseImage(): Boolean {
        if (draft != null || composing) { notice("请先结束组词或指令输入"); return false }
        debounce?.cancel()
        pickingImage = paper
        return true
    }

    fun importImage(uri: Uri?) {
        val target = pickingImage ?: return
        pickingImage = null
        if (uri == null) return
        if (target.id != paper.id) { notice("已切换文稿，未插入图片"); return }
        files.importShared(target.id, listOf(uri), null) { id ->
            if (id == null) { notice("图片未能插入 · 查看附件") { show(3, .9f) }; return@importShared }
            if (target.id != paper.id) return@importShared
            if (paper.text != target.text || target.selection != paper.selection || composing || draft != null) {
                notice("图片已保存 · 插入当前位置") {
                    if (paper.id == target.id && draft == null && !composing && files.items.value.any { it.id == id }) {
                        insertPicture(id)
                    }
                }
            } else insertPicture(id)
        }
    }

    private fun insertPicture(id: String) {
        val document = paper.id
        insert(imageLine(paper, id))
        if ("(mean://$id)" !in paper.text) return
        notice("图片已插入 · 查看引用范围") { if (document == paper.id) show(PaperCard.READING.code, .94f) }
        viewModelScope.launch {
            val file = files.items.first { list -> list.none { it.id == id && it.busy } }.find { it.id == id } ?: return@launch
            if (!file.usable) return@launch
            val passage = try { files.preview(id).firstOrNull() } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
            val description = inlineCaption(passage?.text.orEmpty().substringBefore("，未识别"), "图片")
            if (document != paper.id || draft != null || composing || description == "图片") return@launch
            val next = paper.describeImage(id, description)
            if (next != paper) { paper = next; changed() }
        }
    }

    fun insert(value: String, source: String = "attachment") {
        val before = paper
        val origin = before.replies.find { it.id == source } ?: transient?.takeIf { it.id == source }
        if (origin == null && source != "attachment" || origin?.stale == true || origin?.streaming == true ||
            composing || editor.busy || draft != null || value.isBlank()) {
            notice("请先结束输入并确认当前文稿")
            return
        }
        val index = paper.selection
        val dialogue = origin != null && presentAnswer(origin.text, origin.streaming).card?.kind == "dialogue"
        val content = if (dialogue && index > 0 && before.text[index - 1] != '\n') "\n\n$value" else value
        val base = before.retireInline()
        val edited = if (origin == null) base.insert(index, index, content, source) else base.adopt(index, index, content, origin)
        if (edited.text == before.text) return
        paper = edited
        if (options.quiet) paper = paper.copy(privateEdits = true)
        provenance.record(before, paper)
        editor.sync(paper)
        closeSheet()
        changed()
        if (origin != null) {
            val after = paper
            notice("已写进正文 · 撤销") {
                if (paper.id == after.id && paper.text == after.text && cleanupAllowed) {
                    val snapshot = paper
                    paper = paper.restoreInsertion(before, index, content.length)
                    provenance.record(snapshot, paper)
                    editor.sync(paper)
                    changed()
                }
            }
        }
    }

    private fun isCurrent(reply: Reply): Boolean {
        val owner = transient?.takeIf { it.id == reply.id } ?: paper.replies.find { it.id == reply.id } ?: return false
        return (owner === reply || owner.copy(inkChoice = reply.inkChoice) == reply) &&
            (reply.inkChoice == -1 || reply.inkChoice in reply.answerChoices().indices)
    }

    fun accept(reply: Reply, replace: Boolean = false) {
        if (reply.streaming || reply.text.isBlank() || reply.accepted || reply.stale || reply.error.isNotEmpty() ||
            !cleanupAllowed || !isCurrent(reply)) return
        if (replace && !reply.matchesOriginal(paper)) {
            notice("选区已变化，原文已保留")
            return
        }
        val from = if (replace) reply.start else reply.anchor.coerceIn(0, paper.text.length)
        val to = if (replace) reply.end else from
        val presentation = presentAnswer(reply.text)
        if (presentation.card?.kind == "dialogue") {
            focused = reply.id
            show(1, .94f)
            classicPanel = true
            notice("挑一句，再写进正文")
            return
        }
        val readable = if (reply.start >= 0) reply.editCandidate() ?: run {
            notice("这段回答没有单独标出的替换文字")
            return
        } else reply.answerChoices().getOrNull(reply.inkChoice.coerceAtLeast(0)) ?: presentation.readable
        val content = if (replace || reply.suggestion || from == 0) readable else "\n\n$readable\n"
        val before = paper
        val adopted = paper.adopt(from, to, content, reply)
        if (adopted.text == before.text) return
        paper = adopted.let { next ->
            next.copy(privateEdits = next.privateEdits || options.quiet,
                replies = next.replies.map { if (it.id == reply.id) it.copy(accepted = true) else it })
        }
        val teach = canLearn
        if (teach) mind.feedback(reply.id, MindFeedback.ACCEPT, readable)
        provenance.record(before, paper, onUndo = { if (teach) mind.undoFeedback(reply.id) },
            onRedo = { if (teach && canLearn) mind.feedback(reply.id, MindFeedback.ACCEPT, readable) })
        transient = null
        editor.sync(paper)
        closeSheet()
        page = Page.WRITE
        changed()
        val newText = paper.text
        notice(if (replace) "已替换原句 · 撤销" else "已融入正文 · 撤销") {
            if (paper.text == newText && paper.id == before.id && cleanupAllowed) {
                val snapshot = paper
                paper = paper.insert(from, from + content.length, before.text.substring(from, to)).copy(
                    origins = before.origins, blocks = before.blocks,
                    replies = paper.replies.map { r -> before.replies.find { it.id == r.id }?.let { original ->
                        r.copy(anchor = original.anchor, start = original.start, end = original.end, accepted = original.accepted, stale = original.stale)
                    } ?: r }, selection = before.selection)
                if (teach) mind.undoFeedback(reply.id)
                provenance.record(snapshot, paper, onUndo = { if (teach && canLearn) mind.feedback(reply.id, MindFeedback.ACCEPT, readable) },
                    onRedo = { if (teach) mind.undoFeedback(reply.id) })
                editor.sync(paper)
                changed()
            }
        }
    }

    fun remove(reply: Reply, effect: Departure = Departure.DISSOLVE, undoVote: Boolean = false) {
        val index = paper.replies.indexOfFirst { it.id == reply.id }
        if (index < 0 && transient?.id != reply.id) return
        if (reply.streaming) cancel(reply.id)
        if (transient?.id == reply.id) transient = null
        if (index >= 0) paper = paper.copy(replies = paper.replies.filterNot { it.id == reply.id }, revision = paper.revision + 1)
        editor.depart(reply.id, effect)
        focused = ""
        if (page == Page.FEEDBACK) page = Page.WRITE
        if (index < 0) {
            val source = paper
            notice("已略过 · 撤销") {
                if (paper == source && transient == null && !options.quiet) {
                    if (undoVote) mind.undoFeedback(reply.id)
                    transient = reply.copy(streaming = false)
                }
            }
        } else {
            changed()
            val before = paper
            notice("已移除 · 撤销") {
                if (before.id == paper.id && paper.replies.none { it.id == reply.id }) {
                    if (undoVote) mind.undoFeedback(reply.id)
                    paper = paper.copy(revision = paper.revision + 1, replies = paper.replies.toMutableList().apply {
                        add(index.coerceAtMost(size), reply.copy(streaming = false, stale = reply.stale || paper.text != before.text,
                            anchor = reply.anchor.coerceAtMost(paper.text.length)))
                    })
                    changed()
                }
            }
        }
    }

    fun gesture(reply: Reply, gesture: ReplyGesture) {
        if (!isCurrent(reply) &&
            !(reply.waiting && reply.id == "presence-${paper.id}" && reply.anchor == paper.selection && transient == null)) return
        focused = reply.id
        if (reply.waiting) {
            when (gesture) {
                ReplyGesture.DELETE, ReplyGesture.QUIET_END -> resumeListeningMode()
                ReplyGesture.OPEN -> when {
                    reply.id == "trial-${paper.id}" -> {
                        discardTransient()
                        if (questionDraft.value.isBlank()) questionDraft.value = currentLine(paper)
                        focusChat = true
                        show()
                    }
                    draft == null -> openCompanion()
                    else -> openQuestionIntent()
                }
                ReplyGesture.STOP -> cancel(reply.id)
                else -> show(2, .56f)
            }
            return
        }
        if (reply.inkChoice >= 0 && gesture in listOf(ReplyGesture.OPEN, ReplyGesture.FOLLOW)) {
            if (reply.id == transient?.id) transient = reply else update(reply.id) { it.copy(inkChoice = reply.inkChoice) }
        }
        when (gesture) {
            ReplyGesture.OPEN -> { if (canLearn) mind.feedback(reply.id, MindFeedback.OPEN); show() }
            ReplyGesture.FOLLOW -> {
                if (questionDraft.value.isBlank()) questionParent = null
                focusChat = true
                show()
                classicPanel = true
            }
            ReplyGesture.SKIP -> {
                if (reply.streaming) cancel(reply.id)
                if (transient?.id == reply.id) discardTransient(Departure.INK)
                else update(reply.id) { it.copy(folded = true) }
            }
            ReplyGesture.STOP -> cancel(reply.id)
            ReplyGesture.QUIET_END -> resumeListeningMode()
            ReplyGesture.MENU -> { feedbackInput = ""; page = Page.FEEDBACK }
            ReplyGesture.ACCEPT -> accept(reply)
            ReplyGesture.REPLACE -> accept(reply, replace = true)
            ReplyGesture.RETRY -> feedback(reply, MindFeedback.REWRITE)
            ReplyGesture.DELETE -> remove(reply)
            ReplyGesture.LIKE -> feedback(reply, MindFeedback.LIKE)
            ReplyGesture.COLLECT -> update(reply.id) { it.copy(favorite = !it.favorite) }
        }
    }

    fun feedback(reply: Reply, what: MindFeedback) {
        page = Page.WRITE
        if (reply.id != transient?.id && paper.replies.none { it.id == reply.id }) return
        val voted = canLearn && reply.error.isBlank()
        if (voted) mind.feedback(reply.id, what, presentAnswer(reply.text).readable)
        when (what) {
            MindFeedback.DELETE, MindFeedback.DISMISS -> remove(reply, undoVote = voted)
            MindFeedback.REWRITE, MindFeedback.MORE, MindFeedback.VERIFY -> {
                if (reply.streaming || reply.stale) return
                if (transient?.id == reply.id) {
                    transient = null
                    paper = paper.copy(replies = paper.replies + reply.copy(folded = true), revision = paper.revision + 1)
                    changed()
                }
                if (what == MindFeedback.REWRITE) {
                    update(reply.id) { it.copy(folded = true) }
                    editor.depart(reply.id, Departure.REWIND)
                }
                val action = when (what) {
                    MindFeedback.MORE -> "进一步解释"
                    MindFeedback.VERIFY -> "核对事实并给出处"
                    else -> "换一种表达"
                }
                ask(reply.question, if (what == MindFeedback.VERIFY) "@?" else "@", chat = reply.chat,
                    action = action,
                    deep = what != MindFeedback.REWRITE, parentId = reply.id)
            }
            else -> if (canLearn) notice("已记录反馈 · 撤销") { mind.undoFeedback(reply.id) }
        }
    }

    fun background() {
        foreground = false
        debounce?.cancel()
        bookJob?.cancel()
        automatic.toList().forEach(::cancel)
        if (draft == null) discardTransient()
        flush()
    }

    override fun onCleared() {
        runs.keys.toList().forEach(engine::cancel)
        super.onCleared()
    }

}

internal fun Paper.stoppedOnLoad(): Paper = if (replies.none { it.streaming }) this else copy(
    replies = replies.map { if (it.streaming) it.copy(streaming = false, error = "已中断，请确认后重试") else it })

internal fun currentLine(paper: Paper): String {
    val at = paper.selection.coerceIn(0, paper.text.length)
    return paper.text.substring(maxOf(0, at - 4096, paper.text.lastIndexOf('\n', at - 1) + 1), at).trim()
}
