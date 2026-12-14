package io.github.mangi.eta.mean.editor

import io.github.mangi.eta.mean.MeanVault
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** One writer survives navigation between settings and the paper. Never queue an Editable or a document. */
internal object ShortcutStore {
    private const val KEY = "editor/shortcuts/v1"
    private val codec = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val opening = Mutex()
    private val changes = Channel<Unit>(Channel.CONFLATED)
    private val current = MutableStateFlow<ShortcutConfig?>(null)
    val state = current.asStateFlow()
    private val problem = MutableStateFlow(false)
    val failed = problem.asStateFlow()

    fun open(provider: () -> MeanVault) {
        if (current.value != null) return
        scope.launch {
            opening.withLock {
                if (current.value != null) return@withLock
                try {
                    val vault = provider()
                    val loaded = vault.read(KEY)?.let { codec.decodeFromString<ShortcutConfig>(it) } ?: ShortcutConfig()
                    require(loaded.pinned.size <= ShortcutConfig.LIMIT && loaded.pinned.all { it.valid })
                    require(loaded.templates.size <= ShortcutConfig.LIMIT && loaded.templates.all { it.tool == null && it.valid })
                    require(loaded.catalog.size <= ShortcutConfig.LIMIT)
                    val ids = WritingContext.entries.flatMap { context ->
                        Tool.entries.filter { it.learnable }.map { "${context.name}.${it.name}" }
                    }.toSet()
                    current.value = loaded.currentLayout().copy(
                        counts = loaded.counts.filter { it.key in ids && it.value in 1..1_000_000 },
                        recent = loaded.recent.takeLast(ShortcutConfig.RECENT_LIMIT).filter { it in ids },
                    )
                    problem.value = false
                    launch { persist(vault) }
                } catch (cancelled: CancellationException) { throw cancelled }
                  catch (_: Exception) { problem.value = true }
            }
        }
    }

    private suspend fun persist(vault: MeanVault) {
        var written: ShortcutConfig? = null
        for (ignored in changes) {
            val snapshot = current.value ?: continue
            if (written == snapshot && !problem.value) continue
            try {
                vault.write(KEY, codec.encodeToString(snapshot))
                written = snapshot
                problem.value = false
            } catch (cancelled: CancellationException) { throw cancelled }
              catch (_: Exception) { problem.value = true }
            // Coalesce punctuation bursts without starving a continuous writing session.
            delay(350)
        }
    }

    fun retry(vault: MeanVault) {
        if (current.value == null) open { vault } else changes.trySend(Unit)
    }

    // Mutations come exclusively from the editor and settings on the UI thread.
    fun change(transform: (ShortcutConfig) -> ShortcutConfig) {
        val before = current.value ?: return
        val next = transform(before)
        if (before == next) return
        current.value = next
        changes.trySend(Unit)
    }
}
