package io.github.mangi.eta.mean.mind

import android.content.Context
import io.github.mangi.eta.mean.MeanVault
import io.github.mangi.eta.mean.Paper
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private const val KEY = "mind-v1"
internal val mindJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

/** Single writer per process, including after Activity recreation. Queue deletion
 * requests received during vault startup. Never write a default state over unreadable data. */
private class MindStore(context: Context) {
    private val vault = MeanVault(context.applicationContext)
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val dirty = Channel<Unit>(Channel.CONFLATED)
    private val snapshot = MutableStateFlow(MindState())
    private val pendingRemoval = mutableSetOf<String>()
    val state = snapshot.asStateFlow()

    init {
        io.launch {
            load()
            for (ignored in dirty) {
                val value = snapshot.value
                if (!value.ready) continue
                try {
                    vault.write(KEY, mindJson.encodeToString(value))
                    synchronized(this@MindStore) {
                        if (snapshot.value === value && value.error == SAVE_ERROR) snapshot.value = value.copy(error = "")
                    }
                } catch (_: Exception) {
                    synchronized(this@MindStore) { snapshot.value = snapshot.value.copy(error = SAVE_ERROR) }
                }
            }
        }
    }

    private fun load() {
        try {
            val read = vault.read(KEY)?.let { mindJson.decodeFromString<MindState>(it) } ?: MindState()
            require(read.schema == 1)
            read.warm()
            synchronized(this) {
                if (snapshot.value.ready) return
                val restored = pendingRemoval.fold(read) { s, id -> s.forgetPage(id) }
                    .today(localDay(System.currentTimeMillis()))
                pendingRemoval.clear()
                snapshot.value = restored.copy(ready = true)
                if (restored != read) dirty.trySend(Unit)
            }
        } catch (_: Exception) {
            synchronized(this) {
                if (!snapshot.value.ready) snapshot.value = MindState(error = "加密记忆暂时无法读取。已停用学习并保留原文件。")
            }
        }
    }

    fun retry() {
        if (!state.value.ready) io.launch { load() } else dirty.trySend(Unit)
    }

    @Synchronized
    fun update(transform: (MindState) -> MindState) {
        val old = snapshot.value
        if (!old.ready) return
        val next = transform(old)
        if (old != next) {
            snapshot.value = next
            dirty.trySend(Unit)
        }
    }

    @Synchronized
    fun forgetPaper(id: String) {
        if (state.value.ready) update { it.forgetPage(id) } else pendingRemoval.add(id)
    }

    companion object {
        private const val SAVE_ERROR = "记忆尚未写入，请检查可用空间并重试。"
        private var instance: MindStore? = null
        @Synchronized fun obtain(context: Context) = instance ?: MindStore(context).also { instance = it }
    }
}

internal class MeanMind(context: Context) {
    private val store = MindStore.obtain(context)
    val state: StateFlow<MindState> = store.state
    private val shown = LinkedHashMap<String, Pair<String, String>>()
    private var previousKeyAt = 0L
    private var lastGap = 0L
    private var typingPaper = ""
    private var averageGap = 0.0

    fun update(transform: (MindState) -> MindState) = store.update(transform)
    fun retry() = store.retry()

    @Synchronized
    fun observeTyping(paperId: String) {
        if (!state.value.ready || !state.value.learn || paperId in state.value.blockedPapers) return
        val now = android.os.SystemClock.elapsedRealtime()
        val gap = now - previousKeyAt
        lastGap = if (typingPaper != paperId) 0 else gap.coerceIn(0L, 60_000L)
        if (typingPaper != paperId) averageGap = 0.0
        else if (gap in 12..1800) averageGap = if (averageGap == 0.0) gap.toDouble() else averageGap * .8 + gap * .2
        typingPaper = paperId
        previousKeyAt = now
    }

    fun refreshDay() {
        val day = localDay(System.currentTimeMillis())
        if (state.value.day != day) update { it.today(day) }
    }

    @Synchronized
    fun decide(
        paper: Paper,
        pauseMs: Long = 0L,
        symbol: String = "",
        instruction: String = "",
        hasFiles: Boolean = false,
        manual: Boolean = false,
        learnTiming: Boolean = true,
    ): MindDecision {
        refreshDay()
        val pace = when {
            typingPaper != paper.id || averageGap == 0.0 -> 0
            averageGap < 140 -> 1
            averageGap < 380 -> 2
            else -> 3
        }
        val observed = if (symbol.isNotBlank() && typingPaper == paper.id && pauseMs == 0L) lastGap else pauseMs
        return inferMind(state.value, paper, observed, symbol, instruction, hasFiles, manual,
            System.currentTimeMillis(), pace, shown[paper.id]?.first, learnTiming)
    }

    @Synchronized
    fun started(decision: MindDecision) {
        if (decision.action != MindAction.ANSWER && decision.action != MindAction.SUGGEST) return
        shown[decision.paperId] = decision.stamp to decision.id
        if (shown.size > 64) shown.remove(shown.keys.first())
        val sample = decision.sample ?: return
        update { it.append(sample).echoFor(sample.paper) }
    }

    fun feedback(decisionId: String, feedback: MindFeedback, text: String = "") {
        val event = FeedbackEvent(decisionId, feedback, System.currentTimeMillis())
        update { it.vote(event, text) }
    }

    /** Keep only the direction of a substantial edit. Never persist either text. */
    fun edited(decisionId: String, before: String, after: String) {
        if (before.length < 20 || after.isBlank()) return
        val change = when {
            after.length < before.length * .65 -> "shorter"
            after.length > before.length * 1.55 -> "longer"
            else -> return
        }
        update { it.vote(FeedbackEvent(decisionId, MindFeedback.REWRITE, System.currentTimeMillis(), change = change), "") }
    }

    fun undoFeedback(decisionId: String) = update { s ->
        s.feedback.findLast { it.decisionId == decisionId }?.let { s.retract(it.id) } ?: s
    }

    @Synchronized
    fun cancel(decisionId: String) {
        shown.entries.removeAll { it.value.second == decisionId }
        update { it.cancelRun(decisionId) }
    }

    @Synchronized
    fun forgetPaper(id: String) {
        shown.remove(id)
        store.forgetPaper(id)
    }

    fun pauseMemory(id: String) = update { s -> s.copy(memories = s.memories.map { if (it.id == id) it.copy(paused = true) else it }) }

    fun permits(decision: MindDecision, paper: Paper): Boolean =
        state.value.permitsDecision(decision, paper, System.currentTimeMillis())

    /** Return a local result instead of routing memory commands to a provider. */
    fun localReply(decision: MindDecision): String? {
        if (!decision.explicit || decision.intent !in setOf(MindIntent.REMEMBER, MindIntent.RECALL, MindIntent.FORGET)) return null
        if (!state.value.ready) return "记忆库还未就绪，请稍后重试。"
        var result = ""
        update { current ->
            val reply = applyLocalCommand(current, decision)
            result = reply.second
            reply.first
        }
        return result
    }
}

/** Recheck at dispatch and while streaming. A cursor alone never grants permission. */
internal fun MindState.permitsDecision(decision: MindDecision, paper: Paper, now: Long): Boolean {
    if (decision.action != MindAction.ANSWER && decision.action != MindAction.SUGGEST) return false
    if (paper.id != decision.paperId) return false
    if (!decision.explicit) {
        if (!ready || waitingForSummons(now) || paper.privateEdits || decision.scene in muted) return false
        if (decision.sample != null && !learn) return false
    }
    if (decision.learning && !enabled(paper)) return false
    if (decision.usesLearnedStyle && !learn) return false
    if (decision.memoryIds.isEmpty()) return true
    val allowed = inScope(paper, localDay(now)).map { it.id }.toSet()
    return allowed.containsAll(decision.memoryIds)
}

/** Pure entry point for chronological replay. The current instruction does not enter
 * the feature vector or the style corpus, and no reference to Paper is retained. */
internal fun inferMind(
    policy: MindState,
    paper: Paper,
    pauseMs: Long = 0,
    symbol: String = "",
    instruction: String = "",
    hasFiles: Boolean = false,
    manual: Boolean = false,
    now: Long = System.currentTimeMillis(),
    pace: Int = 0,
    shownStamp: String? = null,
    learnTiming: Boolean = true,
): MindDecision {
    val hand = manual || symbol.isNotBlank()
    if (!hand && policy.waitingForSummons(now)) return MindDecision(MindAction.SILENT, MindIntent.NOTE, false,
        "等待主动召唤", "", paperId = paper.id)
    if (!hand && paper.privateEdits) return MindDecision(MindAction.SILENT, MindIntent.NOTE, false, "本稿包含独写内容", "", paperId = paper.id)
    val context = readContext(paper, instruction, symbol, hasFiles, manual)
    if (context.listening) {
        // Listening has no provider request, learning sample or memory lookup.
        val result = chooseAction(context, policy, Prediction(), pauseMs, alreadyHandled = false)
        return MindDecision(result.action, MindIntent.COMPANION, context.explicit, result.why, "", paperId = paper.id)
    }
    // A command typed on the next line belongs to the preceding paragraph. Keep
    // the command itself out of all prediction inputs, including the genre.
    val before = if (hand && context.line.isBlank() && paper.selection > 0) {
        var end = paper.selection.coerceAtMost(paper.text.length)
        while (end > 0 && paper.text[end - 1].isWhitespace()) end--
        if (end > 0) readContext(paper.copy(selection = end), "", "", hasFiles, false) else context
    } else context
    val stamp = "${paper.selection}:${context.line.hashCode()}:$hasFiles"
    val same = shownStamp == stamp && !hand
    val allowed = policy.enabled(paper) && policy.learn && before.authored && before.scene != Scene.PROTECTED
    val feature = Features(before.scene, paper.book, paper.branch, before.line.length < 36, before.question,
        before.line.lastOrNull()?.let { it in "。！？!?.…" } == true, hasFiles,
        (pauseMs / 1000L).coerceIn(0, 60).toInt(), pace)
    val prediction = if (allowed) policy.predict(feature, now) else Prediction()
    val result = when {
        same -> Intervention(MindAction.SILENT, "同一段落已经回应过")
        !hand && context.explicit && (pauseMs < 900 || !policy.ready) ->
            Intervention(MindAction.SILENT, "等待明确指令提交")
        !hand && policy.rhythm != Rhythm.NATURAL && pauseMs < (if (context.question) policy.rhythm.question else policy.rhythm.cursor) ->
            Intervention(MindAction.SILENT, "给你留些思考时间")
        else -> chooseAction(context, policy, prediction, pauseMs, same)
    }
    val intent = when {
        context.explicit -> context.intent
        result.action == MindAction.SUGGEST -> MindIntent.CONTINUE
        context.scene == Scene.FEELING -> MindIntent.COMPANION
        prediction.high && !context.question && context.scene != Scene.FILE -> prediction.preferredIntent ?: when (context.intent) {
            MindIntent.NOTE -> MindIntent.DISCUSS
            else -> context.intent
        }
        context.scene == Scene.FILE -> MindIntent.FILE
        else -> context.intent
    }
    val deliver = result.action == MindAction.ANSWER || result.action == MindAction.SUGGEST
    val subject = context.instruction.ifBlank { context.line }
    val memoryIntent = intent in setOf(MindIntent.REMEMBER, MindIntent.FORGET, MindIntent.RECALL)
    val memories = if (deliver && !memoryIntent) policy.relevant(paper, subject, intent) else emptyList()
    val hints = if (deliver && !memoryIntent && allowed) policy.preferences(paper, before.scene) else emptyList()
    val prompt = if (deliver && !memoryIntent) policy.promptFor(paper, context, intent, memories, hints) else ""
    val id = UUID.randomUUID().toString()
    // Direct commands carry the label in the prose itself, so never learn timing
    // from them. They must remain deliberate even after months of examples.
    val sample = if (deliver && allowed && !memoryIntent) {
        // Another turn in the same conversation is feedback on the answer, not
        // a new example of *when* to approach the author at this cursor position.
        val eligible = learnTiming && commandOf(before.line) == null && before.line.isNotBlank()
        val style = if (eligible && before.scene !in setOf(Scene.FILE, Scene.QUESTION)) voiceOf(paper) else null
        Encounter(id, paper.id, now, localDay(now), feature, context.explicit, intent, result.action, prediction.probability, style,
            timingEligible = eligible && (!context.explicit || hand))
    } else null
    return MindDecision(result.action, intent, context.explicit, result.why, prompt, id, sample,
        if (memoryIntent) subject else "", paper.id, paper.book, paper.branch, paper.chapter,
        policy.enabled(paper), memories.map { it.id }, stamp, hints.isNotEmpty(), context.scene)
}

private val rememberCommand = Regex("^.*?(?:记住|记下我的偏好)[：:，,\\s]*")
private val forgetCommand = Regex("^.*?(?:忘记|忘掉)[：:，,\\s]*")

internal fun applyLocalCommand(state: MindState, d: MindDecision): Pair<MindState, String> {
    if (!d.explicit || d.action != MindAction.ANSWER) return state to "请明确说明要处理的记忆。"
    if (d.intent == MindIntent.FORGET && ("不要记" in d.subject)) {
        return state.copy(blockedPapers = state.blockedPapers + d.paperId) to
            "已暂停本稿的学习和记忆引用。需要删除旧记录时，请在记忆设置中选择「忘记本稿」。"
    }
    if (!d.learning || d.paperId in state.blockedPapers || !state.memory) return state to "本稿或个人记忆已关闭。"
    val paper = Paper(id = d.paperId, book = d.book, branch = d.branch, chapter = d.chapter)
    return when (d.intent) {
        MindIntent.REMEMBER -> {
            val text = d.subject.replaceFirst(rememberCommand, "").trim()
            if (text.isBlank() || text in listOf("这件事", "它", "这个", "这段话")) return state to "请写下要记住的具体内容，或在回答旁标记「记住」。"
            val kind = if (text.startsWith("我喜欢") || text.startsWith("我不喜欢") || "偏好" in text) Kind.PREFERENCE else Kind.FACT
            val scope = if (paper.book.isBlank()) Reach.PERSONAL else Reach.BOOK
            val item = memoryFrom(paper, text, kind, scope, state.day).copy(from = "明确的记忆指令", originEvent = d.id)
            val next = state.add(item)
            when {
                next.error.isNotBlank() -> next to next.error
                next == state -> state to "这条记忆已经在这里。"
                else -> next to "已加入${scope.label}记忆，可以在「记忆」中暂停或删除。"
            }
        }
        MindIntent.FORGET -> {
            val text = d.subject.replaceFirst(forgetCommand, "").trim().trimEnd('。', '！', '!')
            val matching = state.memories.filter { it.visible(paper) && text.length >= 2 && it.text.trimEnd('。', '！', '!') == text }
            if (matching.size != 1) state to "请在记忆设置中选定要忘记的条目，避免误删。"
            else state.forget(setOf(matching.single().id)) to "已删除这条记忆，原文仍在。"
        }
        MindIntent.RECALL -> {
            val preferences = state.preferences(paper)
            val entries = state.relevant(paper, d.subject, d.intent)
            val text = (preferences + entries.map { "${LocalDate.ofEpochDay(it.day)} · ${it.text.take(140)}" }).joinToString("\n")
            state to text.ifBlank { "当前授权范围内还没有足够的记忆。" }
        }
        else -> state to "没有可处理的记忆指令。"
    }
}
