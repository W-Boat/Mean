package io.github.mangi.eta.mean.mind

private val privateData = Regex(
    "密码|密钥|口令|验证码|身份证|护照|银行卡|信用卡|住址|家庭地址|病历|诊断|确诊|用药|手机号|电话|隐私|保密|" +
        "password|api[ _-]?key|bearer |token|sk-[a-z0-9_-]+|(?:\\d[ -]?){7,}|\\S+@\\S+\\.\\S+",
    RegexOption.IGNORE_CASE,
)

internal fun sensitiveMemory(text: String) = privateData.containsMatchIn(text)

/** Recompute from recent interactions. A feedback retraction, a paper change or
 * removing a source can therefore never leave an invisible mood contribution. */
internal fun MindState.withMood(paperId: String, now: Long): MindState {
    if (fixed) return this
    if (quiet || !learn || !expressive || paperId in blockedPapers || paperId.isEmpty()) return copy(mood = "平静")
    val since = maxOf(moodStart, now - 90 * 60_000L)
    val recent = encounters.asReversed().filter { it.paper == paperId && it.at in since..now }.take(6)
    if (recent.isEmpty()) return copy(mood = "平静")
    val votes = feedback.filter { it.at in since..now }.groupBy { it.decisionId }
    val scores = mutableMapOf<String, Double>()
    for (event in recent) {
        val signals = votes[event.id].orEmpty().map { it.meaning }
        if (MindFeedback.DISMISS in signals || MindFeedback.WRONG_INTENT in signals) continue
        val tone = when {
            MindFeedback.WRONG_FACT in signals || MindFeedback.VERIFY in signals -> "敏锐"
            MindFeedback.LIKE in signals || MindFeedback.ACCEPT in signals -> "轻快"
            !event.explicit -> continue
            event.intent == MindIntent.COMPANION -> "温柔"
            event.intent == MindIntent.CHALLENGE || event.intent == MindIntent.RESEARCH -> "敏锐"
            event.intent == MindIntent.QUESTION || event.intent == MindIntent.FILE -> "好奇"
            else -> "沉思"
        }
        val weight = 1.0 - (now - event.at) / 5_400_000.0
        scores[tone] = (scores[tone] ?: 0.0) + weight
    }
    val strongest = scores.maxByOrNull { it.value }
    val next = when {
        strongest == null -> "平静"
        strongest.value >= 2.25 && strongest.value > (scores[mood] ?: 0.0) + .5 -> strongest.key
        (scores[mood] ?: 0.0) >= 1.3 -> mood
        else -> "平静"
    }
    return if (mood == next) this else copy(mood = next)
}

internal data class RemovedContributions(
    val runs: List<Encounter>, val votes: List<FeedbackEvent>, val records: List<Memory>,
)

internal fun MindState.withoutContributions(paperId: String, replyIds: Set<String>): MindState {
    val ids = encounters.filter { it.paper == paperId && it.id in replyIds }.map { it.id }.toSet()
    val events = feedback.filter { it.decisionId in ids }.map { it.id }.toSet()
    val records = memories.filter { it.source == paperId && (it.originEvent in replyIds || it.originEvent in events) }
    val removed = forget(records.map { it.id }.toSet())
    return removed.copy(encounters = removed.encounters.filterNot { it.id in ids },
        feedback = removed.feedback.filterNot { it.id in events })
}

internal fun MindState.removedSince(after: MindState): RemovedContributions {
    val runs = after.encounters.map { it.id }.toSet()
    val votes = after.feedback.map { it.id }.toSet()
    val records = after.memories.map { it.id }.toSet()
    return RemovedContributions(encounters.filterNot { it.id in runs }, feedback.filterNot { it.id in votes },
        memories.filterNot { it.id in records })
}

internal fun MindState.undoRemoval(delta: RemovedContributions): MindState {
    if (quiet || !learn) return this
    val runs = (encounters + delta.runs.filter { it.paper !in blockedPapers }).distinctBy { it.id }.sortedBy { it.at }.takeLast(640)
    val ids = runs.map { it.id }.toSet()
    val votes = (feedback + delta.votes.filter { it.decisionId in ids }).distinctBy { it.id }.sortedBy { it.at }.takeLast(1200)
    val entries = if (!memory) memories else (memories + delta.records.filter {
        it.source !in blockedPapers && (it.expires == null || it.expires > day)
    }).distinctBy { it.id }.take(2000).sortedBy { it.day }
    return copy(encounters = runs, feedback = votes, memories = entries)
}
