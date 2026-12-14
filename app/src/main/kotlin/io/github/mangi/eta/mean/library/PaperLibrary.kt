package io.github.mangi.eta.mean.library

import io.github.mangi.eta.mean.MeanVault
import io.github.mangi.eta.mean.Paper
import java.lang.ref.SoftReference
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

internal val libraryJson = Json { encodeDefaults = true; ignoreUnknownKeys = true }
internal const val PAPER_PREFIX = "library/paper/"
internal const val IMPORT_LOG = "library/import-transaction"
internal val libraryLock = Any()
internal var libraryEpoch = 0L

@Serializable
private data class LibraryHead(val head: Paper, val trashedAt: Long = 0, val archived: Boolean = false)

internal data class LibraryIndex(val papers: List<Paper>, val archived: Set<String> = emptySet()) {
    fun visible(archive: Boolean): List<Paper> = papers.filter { (it.id in archived) == archive }
}

internal fun JsonObject.string(key: String) = get(key)?.jsonPrimitive?.content.orEmpty()

/** The UI and alarm worker may instantiate separate libraries. Serialize read-modify-writes. */
internal class PaperLibrary(internal val vault: LibraryStorage) {
    constructor(vault: MeanVault) : this(EncryptedLibraryStorage(vault))

    // The next autosave can reuse the journal just written. Other readers retain only the head,
    // and only while memory permits. Any write via another library invalidates both views.
    private var epoch = -1L
    private var recent: SoftReference<PaperJournal>? = null
    private val heads = mutableMapOf<String, SoftReference<LibraryHead>>()

    private inline fun <T> locked(action: () -> T): T = synchronized(libraryLock) {
        rollbackInterruptedImport(vault)
        if (epoch != libraryEpoch) {
            recent = null
            heads.clear()
            epoch = libraryEpoch
        }
        action()
    }

    private fun key(id: String): String {
        require(id.matches(PAPER_ID))
        return PAPER_PREFIX + id
    }

    private fun journal(id: String): PaperJournal? = recent?.get()?.takeIf { it.head.id == id } ?: vault.read(key(id))?.let {
        libraryJson.decodeFromString<PaperJournal>(it).also { record ->
            require(record.head.id == id)
            recent = SoftReference(record)
        }
    }

    private fun readHead(id: String): LibraryHead? = heads[id]?.get() ?: vault.read(key(id))?.let {
        libraryJson.decodeFromString<LibraryHead>(it).also { record ->
            require(record.head.id == id)
            heads[id] = SoftReference(record)
        }
    }

    private fun put(entry: PaperJournal) {
        vault.write(key(entry.head.id), libraryJson.encodeToString(entry))
        epoch = ++libraryEpoch
        recent = SoftReference(entry)
        heads[entry.head.id] = SoftReference(LibraryHead(entry.head, entry.trashedAt, entry.archived))
    }

    fun load(id: String): Paper? = locked {
        if (!id.matches(PAPER_ID)) null else readHead(id)?.takeIf { it.trashedAt == 0L }?.head?.interrupted()
    }

    fun save(paper: Paper, force: Boolean = false): Paper = locked {
        val previous = journal(paper.id)
        if (previous == null && !force && paper.text.isBlank() && paper.replies.isEmpty() &&
            paper.book.isBlank() && paper.title.isBlank() && paper.tags.isEmpty()) return@locked paper
        val next = previous?.append(paper, System.currentTimeMillis()) ?: PaperJournal(
            paper.copy(selection = paper.selection.coerceIn(0, paper.text.length)),
        )
        if (next != previous) put(next)
        next.head
    }

    fun all(): List<Paper> = list(false)

    fun list(trash: Boolean): List<Paper> = index(trash).papers

    fun index(trash: Boolean): LibraryIndex = locked {
        val archived = mutableSetOf<String>()
        val papers = vault.keys(PAPER_PREFIX).mapNotNull { key ->
            val record = readHead(key.removePrefix(PAPER_PREFIX)) ?: return@mapNotNull null
            if ((record.trashedAt != 0L) != trash) return@mapNotNull null
            if (record.archived && !trash) archived.add(record.head.id)
            record.head.interrupted()
        }.sortedByDescending { it.updatedAt }
        LibraryIndex(papers, archived)
    }

    /** Archiving changes placement only. Chapters, links, versions and selection keep their IDs. */
    fun archive(id: String, enabled: Boolean) = locked {
        val record = requireNotNull(journal(id))
        require(record.trashedAt == 0L)
        if (record.archived != enabled) put(record.copy(archived = enabled))
    }

    fun saveIfCurrent(expected: Paper, next: Paper): Paper = locked {
        require(expected.id == next.id && load(expected.id) == expected)
        save(next, force = true)
    }

    fun saveNew(next: Paper): Paper = locked {
        require(journal(next.id) == null)
        save(next, force = true)
    }

    fun versionCopy(source: Paper, prior: Paper): Paper = locked {
        require(source.id == prior.id && load(source.id) == source)
        val now = System.currentTimeMillis()
        saveNew(prior.copy(id = UUID.randomUUID().toString(), title = "${prior.printTitle()} · 第 ${prior.revision} 版副本",
            createdAt = now, updatedAt = now, revision = 0L, favorite = false, parentId = "",
            learning = source.learning && prior.learning, privateEdits = source.privateEdits || prior.privateEdits))
    }

    fun history(id: String): PaperJournal = locked { requireNotNull(journal(id)) }

    fun trash(id: String, enabled: Boolean) = locked {
        val entry = requireNotNull(journal(id))
        put(entry.copy(trashedAt = if (enabled) System.currentTimeMillis() else 0L))
    }

    fun purge(id: String): Unit = locked {
        require(requireNotNull(journal(id)).trashedAt != 0L)
        vault.remove(key(id))
        epoch = ++libraryEpoch
        recent = null
        heads.remove(id)
    }

    fun search(query: String): List<Paper> = lookup(all(), LibraryFilter(query = query, approximate = true)).map { it.paper }

    fun lookup(rows: List<Paper>, filter: LibraryFilter): List<LibraryMatch> {
        if (filter.approximate && filter.query.isNotBlank() && filter.source != Source.FILE && filter.source != Source.TASK) {
            val parsed = recallQuery(filter.query, java.time.LocalDate.now())
            if (parsed != null && (parsed.start != null || parsed.chapter != null || parsed.filter.book != null)) {
                val zone = java.time.ZoneId.systemDefault()
                // Manual browsing still includes private pages. Assistant recall uses the stricter accepts() check.
                val candidates = rows.filter { parsed.inRange(it, zone) }
                return findPapers(candidates, filter.copy(query = parsed.filter.query,
                    book = filter.book ?: parsed.filter.book,
                    source = if (filter.source == Source.ALL) parsed.filter.source else filter.source))
            }
        }
        if (filter.source != Source.TASK && filter.source != Source.FILE &&
            (filter.source != Source.ALL || filter.query.isBlank())) return findPapers(rows, filter)
        val extras = mutableMapOf<String, MutableMap<Source, String>>()
        if (filter.source != Source.FILE) {
            vault.read("time-entries")?.let { tasks ->
                for (entry in libraryJson.parseToJsonElement(tasks).jsonArray) {
                    val task = entry.jsonObject
                    val map = extras.getOrPut(task.string("paperId")) { mutableMapOf() }
                    map[Source.TASK] = listOf(map[Source.TASK].orEmpty(), task.string("words"), task.string("original"),
                        task["history"]?.jsonArray?.joinToString("\n") { it.jsonObject.string("message") }.orEmpty(),
                    ).joinToString("\n")
                }
            }
        }
        if (filter.source != Source.TASK) {
            val ids = rows.map { it.id }.toSet()
            val query = filter.query.trim()
            for (key in vault.keys("files/").filter { it.endsWith("/meta") }) {
                val id = key.removePrefix("files/").substringBefore('/')
                if (id !in ids) continue
                val meta = vault.read(key) ?: continue
                val name = libraryJson.parseToJsonElement(meta).jsonObject.string("name")
                val map = extras.getOrPut(id) { mutableMapOf() }
                val passage = if (query.isNotEmpty()) vault.read(key.removeSuffix("meta") + "index")?.let { payload ->
                    val chunks = libraryJson.parseToJsonElement(payload).jsonArray
                    chunks.firstNotNullOfOrNull { chunk ->
                        val s = chunk.jsonObject.string("text")
                        val start = s.indexOf(query, ignoreCase = true)
                        if (start < 0) null else s.drop((start - 24).coerceAtLeast(0)).take(query.length + 120)
                    }
                } else null
                map[Source.FILE] = map[Source.FILE].orEmpty() + "\n$name\n${passage.orEmpty()}"
            }
        }
        return findPapers(rows, filter, extras)
    }

    fun recall(query: String): List<Paper> = recallMatches(query, all()).map { it.paper }

    fun bookContext(paper: Paper, limit: Int = 4000, query: String = ""): String =
        if (paper.book.isBlank() || !paper.canReference) "" else writingContext(paper, all(), limit, query)

    fun suggestBook(paper: Paper): String? = if (paper.book.isBlank() && paper.canReference) inferBook(paper, all()) else null

    fun echoes(paper: Paper, limit: Int = 3): List<Paper> {
        if (!paper.canReference || limit <= 0) return emptyList()
        val query = paper.authorText().takeLast(256).trim()
        if (query.length < 4) return emptyList()
        val rows = all().filter { it.id != paper.id && it.canReference && it.book == paper.book && it.branch == paper.branch &&
            (paper.book.isBlank() || it.chapter <= paper.chapter) }
        return findPapers(rows, LibraryFilter(query, Source.AUTHOR, true))
            .filter { it.score > 1.6 }.take(limit).map { it.paper }
    }

    fun nextChapter(paper: Paper): Paper = locked {
        val chapter = Math.addExact(paper.chapter, 1)
        val book = paper.book.ifBlank { paper.label() }
        if (paper.book.isBlank()) save(paper.copy(book = book))
        val existing = all().filter { it.book == book && it.branch == paper.branch && it.lore == null }
        // Repeated delivery of an instruction cannot create an additional chapter.
        existing.firstOrNull { it.chapter == chapter } ?: save(
            Paper(book = book, branch = paper.branch, chapter = chapter, title = "第 $chapter 章",
                tags = paper.tags.filter { it.startsWith("卷：") || it.startsWith("视角：") },
                learning = paper.learning, privateEdits = paper.privateEdits), force = true,
        )
    }

    fun fork(paper: Paper, branch: String): Paper = locked {
        require(branch.isNotBlank() && branch != paper.branch)
        require(all().none { it.book == paper.book && it.chapter == paper.chapter && it.branch == branch })
        val now = System.currentTimeMillis()
        save(paper.copy(id = UUID.randomUUID().toString(), parentId = paper.id, branch = branch,
            createdAt = now, updatedAt = now, revision = 0L, favorite = false), force = true)
    }

    fun merge(fork: Paper, expected: Paper): Paper = locked {
        require(fork.parentId == expected.id && expected == load(expected.id) && fork == load(fork.id))
        save(expected.copy(text = fork.text, origins = fork.origins, blocks = fork.blocks,
            privateEdits = expected.privateEdits || fork.privateEdits, learning = expected.learning && fork.learning,
            selection = fork.selection, replies = expected.replies.map { it.copy(stale = true, anchor = it.anchor.coerceIn(0, fork.text.length), start = -1, end = -1, blockId = "") }))
    }
}
