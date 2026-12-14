package io.github.mangi.eta.mean

import java.util.UUID
import kotlinx.serialization.Serializable

/** UTF-16 offsets match Android input connections. Suggestions are not part of [text]. */
@Serializable
internal data class Paper(
    val id: String = UUID.randomUUID().toString(),
    val text: String = "",
    val selection: Int = 0,
    val replies: List<Reply> = emptyList(),
    val book: String = "",
    val chapter: Int = 0,
    val title: String = "",
    val tags: List<String> = emptyList(),
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = createdAt,
    val revision: Long = 0,
    val branch: String = "",
    val parentId: String = "",
    val favorite: Boolean = false,
    val learning: Boolean = true,
    val privateEdits: Boolean = false,
    val origins: List<Origin> = emptyList(),
    val blocks: List<PaperBlock> = emptyList(),
)

@Serializable
internal data class PaperBlock(
    val id: String = UUID.randomUUID().toString(),
    val start: Int,
    val end: Int,
    val kind: String = "paragraph",
)

/** Half-open UTF-16 range. An empty adoptionId is a legacy or external mark, never proof of AI authorship. */
@Serializable
internal data class Origin(
    val start: Int,
    val end: Int,
    val source: String,
    val adoptionId: String = "",
    val fingerprint: String = "",
    val originalText: String = "",
    val mixed: Boolean = false,
    val originalMarks: List<OriginalMark> = emptyList(),
)

/** Relative to originalText. A nested replacement restores attribution without recursively copying history. */
@Serializable
internal data class OriginalMark(val start: Int, val end: Int, val source: String)

@Serializable
internal data class Reply(
    val id: String = UUID.randomUUID().toString(),
    val anchor: Int = 0,
    val text: String = "",
    val question: String = "",
    val streaming: Boolean = false,
    val chat: Boolean = false,
    val suggestion: Boolean = false,
    val waiting: Boolean = false,
    val decisionId: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val blockId: String = "",
    val baseRevision: Long = 0,
    val instruction: String = "",
    val preview: String = "",
    val model: String = "",
    val details: String = "",
    val sources: List<String> = emptyList(),
    val memoryIds: List<String> = emptyList(),
    val favorite: Boolean = false,
    val accepted: Boolean = false,
    val stale: Boolean = false,
    val error: String = "",
    val start: Int = -1,
    val end: Int = -1,
    val sequence: Long = 0,
    val reason: String = "",
    val folded: Boolean = false,
    val replyingTo: String = "",
    val quickAnswer: String = "",
    @kotlinx.serialization.Transient val inkChoice: Int = -1,
)
