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
private class MindStore(private val readRecord: () -> String?, private val writeRecord: (String) -> Unit) {
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val dirty = Channel<Unit>(Channel.CONFLATED)
    private val snapshot = MutableStateFlow(MindState())
    private val pendingRemoval = mutableSetOf<String>()
    val state = snapshot.asStateFlow()

    init {
        io.launch {
            for (ignored in dirty) {
                val value = snapshot.value
                if (!value.ready) {
                    load()
                    continue
                }
                try {
                    writeRecord(mindJson.encodeToString(value))
                    synchronized(this@MindStore) {
                        if (snapshot.value === value) snapshot.value = value.copy(saving = false,
                            error = if (value.error == SAVE_ERROR) "" else value.error)
                    }
                } catch (_: Exception) {
                    synchronized(this@MindStore) { snapshot.value = snapshot.value.copy(error = SAVE_ERROR, saving = false) }
                }
            }
        }
        dirty.trySend(Unit)
    }

    private fun load() {
        try {
            val read = readRecord()?.let { mindJson.decodeFromString<MindState>(it).validated() } ?: MindState()
            synchronized(this) {
                if (snapshot.value.ready) return
                val restored = pendingRemoval.fold(read) { s, id -> s.forgetPage(id) }
                    .today(localDay(System.currentTimeMillis()))
                pendingRemoval.clear()
                snapshot.value = restored.copy(ready = true, quiet = snapshot.value.quiet, moodStart = snapshot.value.moodStart,
                    mood = if (restored.fixed) restored.mood else "平静", saving = restored != read)
                if (restored != read) dirty.trySend(Unit)
            }
        } catch (_: Exception) {
            synchronized(this) {
                if (!snapshot.value.ready) snapshot.value = snapshot.value.copy(saving = false,
                    error = "无法读取加密记忆。原文件已保留，学习已暂停。请在设备解锁后重试。")
            }
        }
    }

    @Synchronized
    fun retry() {
        val value = snapshot.value
        if (value.error.isEmpty() || value.saving) return
        snapshot.value = value.copy(saving = true)
        dirty.trySend(Unit)
    }

    @Synchronized
    fun session(quiet: Boolean, now: Long) {
        val value = snapshot.value
        snapshot.value = value.copy(quiet = quiet, moodStart = now, mood = if (value.fixed) value.mood else "平静")
        if (value.ready && value.saving) dirty.trySend(Unit)
    }

    @Synchronized
    fun update(transform: (MindState) -> MindState) {
        val old = snapshot.value
        if (!old.ready) return
        val next = transform(old)
        if (old != next) {
            snapshot.value = next.copy(quiet = old.quiet, moodStart = old.moodStart, saving = true)
            dirty.trySend(Unit)
        }
    }

    @Synchronized
    fun forgetPaper(id: String) {
        if (state.value.ready) update { it.forgetPage(id) } else pendingRemoval.add(id)
    }

    companion object {
        private const val SAVE_ERROR = "记忆尚未写入。请腾出设备空间后重试，退出应用可能丢失这些修改。"
        private var instance: MindStore? = null
        @Synchronized fun obtain(context: Context): MindStore {
            instance?.let { return it }
            val vault = MeanVault(context.applicationContext)
            return MindStore({ vault.read(KEY) }, { vault.write(KEY, it) }).also { instance = it }
        }
    }
}

internal class MeanMind private constructor(private val store: MindStore) {
    constructor(context: Context) : this(MindStore.obtain(context))
    internal constructor(read: () -> String?, write: (String) -> Unit) : this(MindStore(read, write))
    val state: StateFlow<MindState> = store.state
    private val shown = linkedSetOf<String>()
    private var previousKeyAt = 0L
    private var typingPaper = ""
    private var averageGap = 0.0
    private var activePaper = ""
    private var wake: Pair<Long, Int>? = null
    private var removalGeneration = 0L

    @Synchronized
    fun update(transform: (MindState) -> MindState) = store.update { old ->
        val next = transform(old)
        if (old.learn && !next.learn || old.memory && !next.memory || old.blockedPapers != next.blockedPapers ||
            next.memories.size < old.memories.size || next.encounters.size < old.encounters.size) removalGeneration++
        next
    }
    fun retry() = store.retry()

    @Synchronized
    fun switchPaper(paperId: String, quiet: Boolean) {
        if (activePaper == paperId && state.value.quiet == quiet) return
        activePaper = paperId
        typingPaper = ""
        previousKeyAt = 0L
        averageGap = 0.0
        wake = null
        store.session(quiet, System.currentTimeMillis())
    }

    private fun pace(paperId: String) = when {
        typingPaper != paperId || averageGap == 0.0 -> 0
        averageGap < 140 -> 1
        averageGap < 380 -> 2
        else -> 3
    }

    @Synchronized
    fun captureWake(paperId: String) {
        wake = if (typingPaper == paperId && !state.value.quiet && state.value.learn)
            (android.os.SystemClock.elapsedRealtime() - previousKeyAt).coerceIn(0L, 60_000L) to pace(paperId) else null
    }

    @Synchronized
    fun observeTyping(paperId: String) {
        if (state.value.quiet || !state.value.ready || !state.value.learn || paperId in state.value.blockedPapers) return
        val now = android.os.SystemClock.elapsedRealtime()
        val gap = now - previousKeyAt
        wake = null
        if (typingPaper != paperId) averageGap = 0.0
        else if (gap in 12..1800) averageGap = if (averageGap == 0.0) gap.toDouble() else averageGap * .8 + gap * .2
        typingPaper = paperId
        previousKeyAt = now
    }

    fun refreshDay() {
        val now = System.currentTimeMillis()
        val day = localDay(now)
        if (state.value.day != day || state.value.mood != "平静" && !state.value.fixed)
            update { it.today(day).withMood(activePaper, now) }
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
        allowCommands: Boolean = false,
        submitted: Boolean = false,
    ): MindDecision {
        refreshDay()
        val recorded = wake?.takeIf { submitted && typingPaper == paper.id }
        if (submitted) wake = null
        val stamp = paper.attemptStamp()
        return inferMind(state.value, paper, recorded?.first ?: pauseMs, symbol, instruction, hasFiles, manual,
            System.currentTimeMillis(), recorded?.second ?: pace(paper.id), stamp.takeIf { it in shown }, learnTiming,
            allowCommands, submitted)
    }

    @Synchronized
    fun started(decision: MindDecision) {
        if (decision.action != MindAction.ANSWER && decision.action != MindAction.SUGGEST) return
        if (state.value.quiet || activePaper.isNotEmpty() && activePaper != decision.paperId) return
        shown.add(decision.stamp)
        if (shown.size > 256) shown.remove(shown.first())
        val sample = decision.sample ?: return
        update { it.append(sample).echoFor(sample.paper, sample.features).withMood(sample.paper, sample.at) }
    }

    fun feedback(decisionId: String, feedback: MindFeedback, text: String = "") {
        val event = FeedbackEvent(decisionId, feedback, System.currentTimeMillis())
        update { it.vote(event, text).withMood(activePaper, event.at) }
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
        s.feedback.findLast { it.decisionId == decisionId }?.let { s.retract(it.id).withMood(activePaper, System.currentTimeMillis()) } ?: s
    }

    @Synchronized
    fun cancel(decisionId: String) {
        // A failed or cancelled attempt is still an attempt on this version.
        update { it.cancelRun(decisionId).withMood(activePaper, System.currentTimeMillis()) }
    }

    @Synchronized
    fun forgetPaper(id: String) {
        removalGeneration++
        shown.removeAll { it.startsWith("$id:") }
        store.forgetPaper(id)
        if (id == activePaper) store.session(state.value.quiet, System.currentTimeMillis())
    }

    @Synchronized
    fun clearContributions(paperId: String, replyIds: Set<String>): () -> Unit {
        val before = state.value
        if (!before.ready || replyIds.isEmpty()) return {}
        val after = before.withoutContributions(paperId, replyIds).withMood(activePaper, System.currentTimeMillis())
        if (after == before) return {}
        update { after }
        val generation = removalGeneration
        val restore = before.removedSince(after)
        var used = false
        return {
            update { current ->
                if (used || generation != removalGeneration || current.quiet || !current.learn || paperId in current.blockedPapers) current
                else {
                    used = true
                    current.undoRemoval(restore).withMood(activePaper, System.currentTimeMillis())
                }
            }
        }
    }

    fun pauseMemory(id: String) = update { s -> s.copy(memories = s.memories.map { if (it.id == id) it.copy(paused = true) else it }) }

    /** A restore must never replace an unreadable vault. Keep the rollback only in
     * the current screen, and invalidate it after any subsequent content change. */
    @Synchronized
    fun restoreBackup(restored: MindState): (() -> Boolean)? {
        val previous = state.value
        if (!previous.ready || previous.saving || previous.error.isNotEmpty() || !restored.ready) return null
        val replacement = restored.today(previous.day).copy(learn = false, memory = false, echo = false,
            expressive = false, blockedPapers = previous.blockedPapers + restored.blockedPapers,
            presence = Presence.MANUAL, quiet = previous.quiet, moodStart = previous.moodStart)
        removalGeneration++
        update { replacement }
        val generation = removalGeneration
        return {
            var restoredPrevious = false
            update { current ->
                if (generation != removalGeneration || current.copy(saving = false, error = "") != replacement) current
                else {
                    removalGeneration++
                    restoredPrevious = true
                    previous
                }
            }
            restoredPrevious
        }
    }

    fun permits(decision: MindDecision, paper: Paper): Boolean =
        state.value.permitsDecision(decision, paper, System.currentTimeMillis())

    /** Return a local result instead of routing memory commands to a provider. */
    fun localReply(decision: MindDecision): String? {
        if (!decision.explicit || decision.intent !in setOf(MindIntent.REMEMBER, MindIntent.RECALL, MindIntent.FORGET)) return null
        if (!state.value.ready || state.value.error.isNotEmpty()) return state.value.error.ifBlank { "记忆库还未就绪，请稍后重试。" }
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
    if (paper.id != decision.paperId || paper.branch != decision.branch || paper.book != decision.book || paper.chapter != decision.chapter) return false
    if (decision.intent in guardedIntents && (!decision.explicit || !decision.approvedInstruction)) return false
    if (!decision.explicit) {
        if (!enabled(paper) || waitingForSummons(now) || decision.scene in muted) return false
        if (decision.sample != null && !learn) return false
    }
    if (decision.learning && !enabled(paper)) return false
    if (decision.usesLearnedStyle && !learn) return false
    if (decision.descriptionIds.isNotEmpty() && !descriptions(paper).map { it.id }.containsAll(decision.descriptionIds)) return false
    if (decision.memoryIds.isEmpty()) return true
    val allowed = inScope(paper, localDay(now)).map { it.id }.toSet()
    return allowed.containsAll(decision.memoryIds)
}

private fun Paper.attemptStamp(): String {
    val anchor = selection.coerceIn(0, text.length)
    val start = text.lastIndexOf('\n', anchor - 1) + 1
    return "$id:$revision:$start"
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
    allowCommands: Boolean = false,
    submitted: Boolean = manual || symbol.isNotEmpty() && instruction.isNotBlank(),
): MindDecision {
    val binding = policy.wakeIntent(symbol)
    val hand = manual || binding != null
    if (symbol.isNotEmpty() && binding == null) return MindDecision(MindAction.SILENT, MindIntent.NOTE, false, "保留原文", "", paperId = paper.id)
    if (hand && (!submitted || instruction.isBlank())) return MindDecision(MindAction.CURSOR, binding ?: MindIntent.DISCUSS,
        false, "等待你的指令", "", paperId = paper.id)
    if (!hand && (policy.waitingForSummons(now) || !policy.enabled(paper))) return MindDecision(MindAction.SILENT, MindIntent.NOTE, false,
        "等待主动召唤", "", paperId = paper.id)
    val context = readContext(paper, instruction, symbol, hasFiles, manual, allowCommands, submitted, binding)
    if (!hand && context.scene in policy.muted) {
        return MindDecision(MindAction.SILENT, MindIntent.NOTE, false, "已关闭此类回应", "",
            paperId = paper.id, scene = context.scene)
    }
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
    val stamp = paper.attemptStamp()
    val same = shownStamp == stamp && !hand
    val allowed = policy.enabled(paper) && policy.learn && before.authored && before.scene != Scene.PROTECTED
    val feature = Features(before.scene, paper.book, paper.branch, before.line.length < 36, before.question,
        before.line.lastOrNull()?.let { it in "。！？!?.…" } == true, hasFiles,
        (pauseMs / 1000L).coerceIn(0, 60).toInt(), pace, paper.chapter)
    val prediction = if (allowed) policy.predict(feature, now) else Prediction()
    val result = when {
        same -> Intervention(MindAction.SILENT, "同一段落已经回应过")
        !hand && policy.rhythm != Rhythm.NATURAL && pauseMs < (if (context.question) policy.rhythm.question else policy.rhythm.cursor) ->
            Intervention(MindAction.SILENT, "给你留些思考时间")
        else -> chooseAction(context, policy, prediction, pauseMs, same)
    }
    val intent = when {
        context.explicit && context.intent in guardedIntents && !allowCommands -> MindIntent.DISCUSS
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
    // Only the actual, submitted instruction may narrow the current request.
    // Never persist an exception or treat a character's dialogue as a preference.
    val once = if (context.explicit && allowCommands) context.instruction else ""
    val excludeMemory = noMemoryThisTurn.containsMatchIn(once)
    val excludeLearning = noLearningThisTurn.containsMatchIn(once)
    val memories = if (deliver && !memoryIntent && !excludeMemory) policy.relevant(paper, subject, intent, localDay(now)) else emptyList()
    val hints = if (deliver && !memoryIntent && allowed && !excludeLearning) policy.preferences(paper, before.scene, now) else emptyList()
    val prompt = if (deliver && !memoryIntent) policy.promptFor(paper, context, intent, memories, hints) else ""
    val id = UUID.randomUUID().toString()
    // Direct commands carry the label in the prose itself, so never learn timing
    // from them. They must remain deliberate even after months of examples.
    val sample = if (deliver && allowed && !memoryIntent && !excludeLearning) {
        // Another turn in the same conversation is feedback on the answer, not
        // a new example of *when* to approach the author at this cursor position.
        val eligible = learnTiming && commandOf(before.line, manual = true) == null && before.line.isNotBlank()
        val style = if (eligible && before.scene !in setOf(Scene.FILE, Scene.QUESTION)) voiceOf(paper) else null
        Encounter(id, paper.id, now, localDay(now), feature, context.explicit, intent, result.action, prediction.probability, style,
            timingEligible = eligible && (!context.explicit || hand))
    } else null
    return MindDecision(result.action, intent, context.explicit, result.why, prompt, id, sample,
        if (memoryIntent) subject else "", paper.id, paper.book, paper.branch, paper.chapter,
        policy.enabled(paper), memories.map { it.id }, stamp, hints.isNotEmpty(), context.scene,
        approvedInstruction = hand && submitted && allowCommands,
        descriptionIds = if (prompt.isBlank()) emptySet() else policy.descriptions(paper).map { it.id }.toSet())
}

private val noMemoryThisTurn = Regex("^(?:请)?(?:这次|本次|这一轮|这回)(?:请)?(?:别|不要|不用|不)(?:使用|用|引用|参考|读取|调取)(?:我的|个人|旧的)?记忆")
private val noLearningThisTurn = Regex("^(?:请)?(?:这次|本次|这一轮|这回)(?:请)?(?:别|不要|不用|不)(?:学习|采样|记录偏好)")
private val rememberCommand = Regex("^.*?(?:记住|记下我的偏好)[：:，,\\s]*")
private val forgetCommand = Regex("^.*?(?:忘记|忘掉)[：:，,\\s]*")

internal fun applyLocalCommand(state: MindState, d: MindDecision): Pair<MindState, String> {
    if (!state.ready || state.quiet || !d.explicit || !d.approvedInstruction || d.action != MindAction.ANSWER)
        return state to "请在允许记忆的文稿里明确提交记忆指令。"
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
            if (sensitiveMemory(text)) return state to "可能涉及隐私，尚未保存。请在「管理记忆」中确认内容和引用范围。"
            val kind = if (text.startsWith("我喜欢") || text.startsWith("我不喜欢") || "偏好" in text) Kind.PREFERENCE else Kind.FACT
            val scope = if (paper.book.isBlank()) Reach.PAGE else Reach.BOOK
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
