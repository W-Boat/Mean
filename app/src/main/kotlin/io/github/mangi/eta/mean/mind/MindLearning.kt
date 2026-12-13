package io.github.mangi.eta.mean.mind

import io.github.mangi.eta.mean.Paper
import java.time.Instant
import java.time.ZoneId
import java.util.UUID
import kotlin.math.exp
import kotlinx.serialization.Serializable

@Serializable
internal enum class Presence(val label: String) {
    MANUAL("仅召唤"), QUIET("自动陪伴 · 克制"), PARTNER("自动陪伴"), ACTIVE("全时段陪伴"),
}

@Serializable
internal data class Voice(
    val sentence: Int = 0,
    val firstPerson: Boolean = false,
    val ellipsis: Boolean = false,
    val questioning: Boolean = false,
    val spare: Boolean = false,
)

/** Only counts and coarse choices leave the current editor window. Externally
 * originated paragraphs are excluded even if the user accepted them verbatim. */
internal fun voiceOf(paper: Paper): Voice? {
    if (!paper.learning || paper.privateEdits) return null
    val end = paper.selection.coerceIn(0, paper.text.length)
    val begin = maxOf(0, end - 1800)
    if (begin > 0 && protectedAt(paper.text, begin)) return null
    // A fenced region requires per-line provenance. Skip this mixed sample instead
    // of rescanning an entire book for every line in the trailing window.
    if (paper.text.substring(begin, end).let { "```" in it || "~~~" in it }) return null
    val lines = paper.text.substring(begin, end).split('\n')
    var start = begin
    val mine = buildString {
        lines.forEachIndexed { i, line ->
            val stop = start + line.length
            if ((i > 0 || begin == 0) && line.isNotBlank() && line.none { it in "“”‘’「」『』\"`" } &&
                commandOf(line, manual = true) == null && !asksForListening(line) && !followsSpeech(paper.text, start) &&
                !line.trimStart().startsWith('>') && !line.contains("://") &&
                paper.origins.none { it.start < stop && it.end > start } && !line.startsWith("    ") && !line.startsWith('\t')
            ) appendLine(line.trim())
            start = stop + 1
        }
    }
    if (mine.length < 32) return null
    val lengths = mine.split('。', '！', '？', '!', '?', '.', '\n').map { it.trim().length }.filter { it > 0 }
    if (lengths.isEmpty()) return null
    return Voice(
        sentence = (lengths.sum() / lengths.size).coerceIn(1, 100),
        firstPerson = mine.count { it == '我' } >= 2,
        ellipsis = '…' in mine || "..." in mine,
        questioning = '？' in mine || '?' in mine,
        spare = mine.count { it in "，、；：,;:" } * 35 < mine.length,
    )
}

@Serializable
internal data class Features(
    val scene: Scene,
    val book: String,
    val branch: String,
    val short: Boolean,
    val question: Boolean,
    val complete: Boolean,
    val files: Boolean,
    val pause: Int,
    val pace: Int,
    val chapter: Int = 0,
)

/** One opportunity per run, even when the reader opens it multiple times. */
@Serializable
internal data class Encounter(
    val id: String,
    val paper: String,
    val at: Long,
    val day: Long,
    val features: Features,
    val explicit: Boolean,
    val intent: MindIntent,
    val action: MindAction,
    val probability: Double,
    val voice: Voice? = null,
    val policyVersion: Int = 1,
    val timingEligible: Boolean = true,
)

@Serializable
internal data class FeedbackEvent(
    val decisionId: String,
    val kind: MindFeedback,
    val at: Long,
    val id: String = UUID.randomUUID().toString(),
    val change: String = "",
) {
    // Keep the v1 enum on disk so rolling back can still open the vault.
    val meaning: MindFeedback get() = when (change) {
        "wrong-intent" -> MindFeedback.WRONG_INTENT
        "wrong-fact" -> MindFeedback.WRONG_FACT
        else -> kind
    }
}

internal data class MindDecision(
    val action: MindAction,
    val intent: MindIntent,
    val explicit: Boolean,
    val reason: String,
    val prompt: String,
    val id: String = UUID.randomUUID().toString(),
    val sample: Encounter? = null,
    val subject: String = "",
    val paperId: String = "",
    val book: String = "",
    val branch: String = "",
    val chapter: Int = 0,
    val learning: Boolean = false,
    val memoryIds: List<String> = emptyList(),
    val stamp: String = "",
    val usesLearnedStyle: Boolean = false,
    val scene: Scene = Scene.NOTE,
    val approvedInstruction: Boolean = false,
    val descriptionIds: Set<String> = emptySet(),
)

internal data class Prediction(
    val probability: Double = 0.0,
    val threshold: Double = 0.8,
    val examples: Int = 0,
    val days: Int = 0,
    val calibrated: Boolean = false,
    val restrained: String = "",
    val preferredIntent: MindIntent? = null,
    val cursorAfterMs: Long = 8000L,
) {
    val high get() = calibrated && probability >= threshold
    val medium get() = calibrated && probability >= 0.55
}

internal fun localDay(now: Long): Long = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate().toEpochDay()

private data class Label(val event: Encounter, val weight: Double, val time: Long)

/** The implicit target is *wanted an intervention*. Silence, deletion and dislike
 * contain no supervision on timing and therefore never turn into negative labels. */
private fun label(event: Encounter, votes: List<FeedbackEvent>): Label? {
    if (!event.timingEligible) return null
    val rejection = votes.lastOrNull { it.kind == MindFeedback.DISMISS }
    if (rejection != null) return Label(event, -2.5, rejection.at)
    if (event.explicit) return Label(event, 1.0, event.at)
    val evidence = votes.mapNotNull {
        val weight = when (it.kind) {
            MindFeedback.ACCEPT, MindFeedback.MORE -> .75
            MindFeedback.OPEN -> .35
            else -> 0.0
        }
        if (weight == 0.0) null else Label(event, weight, maxOf(event.at, it.at))
    }
    return evidence.maxByOrNull { it.weight }
}

internal fun Features.inScope(book: String, branch: String, chapter: Int): Boolean =
    this.book == book && this.branch == branch && (this.chapter == 0 || this.chapter <= chapter)

/** Chronological holdout. Inference sees neither the control key nor the requested
 * command. A prior from other *genres* can move the estimate by at most one vote. */
internal fun MindState.predict(features: Features, now: Long): Prediction {
    if (quiet || !learn) return Prediction()
    val votes = feedback.filter { it.at <= now }.groupBy { it.decisionId }
    val scoped = encounters.filter {
        it.features.inScope(features.book, features.branch, features.chapter) && it.paper !in blockedPapers && it.at <= now
    }.mapNotNull { label(it, votes[it.id].orEmpty()) }.sortedBy { it.time }
    val group = scoped.filter { it.event.features.scene == features.scene }
    if (group.isEmpty()) return Prediction()
    val lastSummons = group.lastOrNull { it.event.explicit && it.weight > 0 }?.time ?: Long.MIN_VALUE
    val sinceSummons = group.filter { it.time > lastSummons }
    val lastRejection = sinceSummons.lastOrNull { it.weight < 0 }
    val restrained = when {
        sinceSummons.windowed(2).any { (a, b) -> a.weight < 0 && b.weight < 0 } -> "你连续两次选择了安静，等下一次主动召唤"
        lastRejection != null && now - lastRejection.time < 90_000 -> "刚才你希望安静，暂不打扰"
        else -> ""
    }
    val days = group.map { it.event.day }.distinct().size
    val count = group.size
    val calibration = count >= 20 && days >= 3 && group.any { it.weight < 0 } && group.any { it.weight > 0 }
    if (!calibration) return Prediction(examples = count, days = days, restrained = restrained)
    val pauses = group.filter { it.weight > 0 }.map { it.event.features.pause }.filter { it > 0 }.sorted()
    val cursorMs = if (pauses.size < 6) 8000L else (pauses[pauses.size / 2] * 1000L).coerceIn(5000L, 30000L)
    val prior = scoped.filter { it.event.features.scene != features.scene }.takeLast(20)
    val priorRate = (prior.count { it.weight > 0 } + 1.0) / (prior.size + 2.0)
    val cut = count - (count / 5).coerceAtMost(24)
    fun estimate(input: Features, history: List<Label>, at: Long, priorValue: Double): Double {
        var positive = 1.0 + priorValue
        var total = 3.0
        history.forEach { (observation, likelihood, time) ->
            val x = observation.features
            var match = 1.0
            if (x.short != input.short) match *= .6
            if (x.complete != input.complete) match *= .4
            if (x.question != input.question) match *= .25
            if (x.files != input.files) match *= .35
            if (x.pace > 0 && input.pace > 0 && x.pace != input.pace) match *= .75
            if (x.pause > 0 && input.pause > 0 && kotlin.math.abs(input.pause - x.pause) >= 6) match *= .65
            val value = match * kotlin.math.abs(likelihood) * exp(-((at - time).coerceAtLeast(0) / 7_776_000_000.0))
            if (likelihood > 0) positive += value
            total += value
        }
        return positive / total
    }
    // A false positive on recent data raises the intervention threshold. A quiet
    // prior avoids seeing labels after the chronological cutoff during calibration.
    val heldOut = group.drop(cut)
    var threshold = .76
    heldOut.forEachIndexed { i, label ->
        if (label.weight < 0) {
            val history = group.take(cut + i).filter { it.time < label.event.at }
            threshold = maxOf(threshold, estimate(label.event.features, history, label.event.at, .5) + .03)
        }
    }
    val safeIntent = setOf(MindIntent.CONTINUE, MindIntent.CHALLENGE, MindIntent.MIRROR, MindIntent.COMPANION, MindIntent.DISCUSS)
    val positive = group.filter { it.weight > 0 && it.event.explicit &&
        votes[it.event.id].orEmpty().none { vote -> vote.meaning == MindFeedback.WRONG_INTENT } }.takeLast(12)
    val preference = positive.filter { it.event.intent in safeIntent }.groupingBy { it.event.intent }.eachCount()
        .maxByOrNull { it.value }?.takeIf { it.value >= 4 && it.value * 3 >= positive.size * 2 }?.key
    return Prediction(estimate(features, group, now, priorRate), threshold, count, days, true, restrained, preference, cursorMs)
}

internal data class Intervention(val action: MindAction, val why: String)

internal fun chooseAction(
    context: Reading,
    policy: MindState,
    prediction: Prediction,
    pause: Long,
    alreadyHandled: Boolean,
): Intervention {
    fun silent(reason: String) = Intervention(MindAction.SILENT, reason)
    fun show(action: MindAction, reason: String) = Intervention(action, reason)
    if (context.explicit) {
        if (context.listening) return show(MindAction.CURSOR, "你想先说完，只留光标")
        return if (context.line.isEmpty() && context.instruction.isEmpty()) show(MindAction.CURSOR, "等待你的指令")
        else show(MindAction.ANSWER, "你明确发出了请求")
    }
    if (!policy.ready || policy.presence == Presence.MANUAL) return silent("等待主动召唤")
    if (context.line.isBlank() || context.scene == Scene.PROTECTED || context.midSentence || context.commandLike) return silent("保留原文")
    if (alreadyHandled) return silent("同一段落已经回应过")
    if (context.scene in policy.muted) return silent("已关闭此类回应")
    if (prediction.restrained.isNotEmpty()) return silent(prediction.restrained)
    if (context.listening) return if (pause < policy.rhythm.question) silent("等你说完")
        else show(MindAction.CURSOR, "你想先说完，只留光标")
    if (prediction.calibrated && !prediction.medium) return silent("这次停顿把握不足")
    if (context.question) {
        if (pause < policy.rhythm.question) return silent("等待句子结束")
        return if (context.onlyCursor || prediction.calibrated && !prediction.high) show(MindAction.CURSOR, "不确定这是否是给我的问题")
        else show(MindAction.ANSWER, "独立的问句")
    }
    val cursorAt = maxOf(policy.rhythm.cursor, prediction.cursorAfterMs)
    if (pause < cursorAt) return silent("等待适合你的停顿长度")
    val cause = "根据同类情境下 ${prediction.examples} 次反馈，跨 ${prediction.days} 天"
    // A familiar pause should not immediately become a conversation. Give the
    // author another beat in which to keep writing without starting a request.
    if (context.scene == Scene.FEELING) {
        val answerAt = maxOf(policy.rhythm.suggestion, cursorAt + 3500L)
        val finished = context.line.lastOrNull()?.let { it in "。！.!…" } == true
        if (prediction.high && finished && pause >= answerAt) return show(MindAction.ANSWER, cause)
        return if (policy.presence == Presence.QUIET && !prediction.medium && '我' !in context.line) silent("克制模式下保留安静")
            else show(MindAction.CURSOR, "你在这一段停了片刻，现在只留光标。")
    }
    if (prediction.high) {
        val intent = prediction.preferredIntent ?: context.intent
        if (intent == MindIntent.NOTE || intent in guardedIntents) return show(MindAction.CURSOR, "还不确定你需要什么")
        if (intent == MindIntent.CONTINUE) {
            if (pause < maxOf(policy.rhythm.suggestion, cursorAt + 3500L)) return show(MindAction.CURSOR, cause)
            return show(MindAction.SUGGEST, cause)
        }
        return show(MindAction.ANSWER, cause)
    }
    if (prediction.medium) return show(MindAction.CURSOR, cause)
    if (policy.presence == Presence.QUIET) return silent("克制模式下保留安静")
    return when (context.scene) {
        Scene.OPEN, Scene.PROSE -> {
            val tail = context.line.lastOrNull()
            val unfinished = tail != null && tail !in "。？！.!?…」”"
            when {
                !unfinished -> silent("已写完的段落不主动续写")
                pause >= maxOf(policy.rhythm.suggestion, prediction.cursorAfterMs + 3500L) && context.line.length >= 8 &&
                    (tail != null && tail in "，、,：:" || context.line.endsWith("因为") ||
                        context.line.endsWith("所以")) ->
                    show(MindAction.SUGGEST, "句子还没写完，提供一条可忽略的补全")
                else -> show(MindAction.CURSOR, "你停在了半句话上")
            }
        }
        Scene.THOUGHT -> show(MindAction.CURSOR, "你在一个想法上停了片刻")
        else -> silent("把纸留给你")
    }
}
