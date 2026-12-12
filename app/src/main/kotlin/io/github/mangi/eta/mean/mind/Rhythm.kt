package io.github.mangi.eta.mean.mind

import kotlinx.serialization.Serializable

@Serializable
internal enum class Rhythm(val title: String, val question: Long, val cursor: Long, val suggestion: Long) {
    NATURAL("自然", 1000L, 8000L, 15000L),
    SLOW("多等一会", 2500L, 14000L, 24000L),
    FOCUS("沉浸写作", 4500L, 25000L, 45000L);

    // Learned timing can be longer than the default 15 s. Schedule the last two
    // opportunities sparsely so a long threshold is reachable without polling.
    fun checkpoints() = listOf(question, cursor, suggestion, 30000L, 33500L).filter {
        it <= question || it >= cursor
    }.distinct().sorted()
}
