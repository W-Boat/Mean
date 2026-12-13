package io.github.mangi.eta.mean.time

import android.content.Context
import android.content.Intent
import android.os.PowerManager
import io.github.mangi.eta.agent.runtime.AgentExecutionService
import io.github.mangi.eta.agent.scheduler.ScheduledTaskRunner
import io.github.mangi.eta.mean.MeanVault
import io.github.mangi.eta.mean.Paper
import io.github.mangi.eta.mean.engine.EngineOptions
import io.github.mangi.eta.mean.engine.Lane
import io.github.mangi.eta.mean.engine.MeanEngine
import io.github.mangi.eta.mean.engine.MeanRequest
import io.github.mangi.eta.mean.engine.MeanSettings
import io.github.mangi.eta.mean.engine.ModelCatalog
import io.github.mangi.eta.mean.engine.PermissionGroup
import io.github.mangi.eta.mean.engine.availableModels
import io.github.mangi.eta.mean.library.PaperLibrary
import java.security.MessageDigest
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Encrypted task index. A single owner in the main process serializes all alarm / UI mutations. */
internal object MeanTime {
    private const val KEY = "time-entries"
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }
    private val gate = Mutex()
    private val active = ConcurrentHashMap<String, Job>()
    private val inFlight = ConcurrentHashMap.newKeySet<String>()
    private val background = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val changes = MutableStateFlow<List<TimeEntry>>(emptyList())
    val entries = changes.asStateFlow()
    private val schedule = MutableStateFlow(MeanNotice.Registration.EMPTY)
    val registration = schedule.asStateFlow()

    private fun snapshot(id: String) = "time-snapshot-$id"
    private fun result(id: String) = "time-result-$id"

    private class Store(val context: Context) {
        val vault = MeanVault(context)
        val stored = vault.read(KEY)?.let { json.decodeFromString<List<TimeEntry>>(it) }.orEmpty()
        val tasks = stored.toMutableList()
        fun byId(id: String) = tasks.find { it.id == id }
        fun replace(item: TimeEntry) {
            val index = tasks.indexOfFirst { it.id == item.id }
            if (index != -1) tasks[index] = item else tasks.add(0, item)
        }
        fun save(rearm: Boolean) {
            if (stored != tasks) {
                vault.write(KEY, json.encodeToString(tasks.toList()))
                // The queue keeps the latest 50 receipts. Remove superseded encrypted payloads too.
                val previous = stored.associateBy { it.id }
                tasks.forEach { item ->
                    val old = previous[item.id] ?: return@forEach
                    if (old.history.size >= 50 && old.history != item.history) {
                        val retained = item.history.mapTo(hashSetOf()) { it.id }
                        old.history.filterNot { it.id in retained }.forEach { record ->
                            MeanNotice.cancel(context, record.id)
                            vault.remove(result(record.id))
                        }
                    }
                }
            }
            changes.value = tasks.toList()
            if (rearm) schedule.value = runCatching { MeanNotice.arm(context, tasks.mapNotNull { it.due }.minOrNull()) }
                .getOrDefault(MeanNotice.Registration.DENIED)
        }
    }

    private suspend fun <T> update(context: Context, rearm: Boolean = true, block: Store.() -> T): T =
        withContext(Dispatchers.IO) {
            gate.withLock {
                val store = Store(context.applicationContext)
                val value = store.block()
                store.save(rearm)
                value
            }
        }

    fun consumeTarget(intent: Intent): String? {
        if (intent.action != MeanNotice.OPEN) return null
        val id = intent.getStringExtra(MeanNotice.TASK) ?: return null
        val run = intent.getStringExtra(MeanNotice.RUN)
        intent.removeExtra(MeanNotice.TASK)
        intent.removeExtra(MeanNotice.RUN)
        val valid = Regex("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}")
        if (!valid.matches(id) || run != null && !valid.matches(run)) return null
        return if (run != null) "$id:$run" else id
    }

    /** A recognized sentence is a proposal. Only the native task editor commits it. */
    suspend fun submit(context: Context, text: String, paper: Paper): String? =
        when (val proposed = TimeLanguage.parse(text)) {
            TimeIntent.None -> null
            is TimeIntent.Clarify -> proposed.message
            is TimeIntent.Plan -> "尚未创建，请在任务中核对时间和关联文稿后保存。"
        }

    suspend fun create(context: Context, text: String, paper: Paper, replacing: String?): String? {
        val draft = when (val parsed = TimeLanguage.parse(text)) {
            TimeIntent.None -> return null
            is TimeIntent.Clarify -> return parsed.message
            is TimeIntent.Plan -> parsed
        }
        return savePlan(context, text, paper, replacing, draft).message
    }

    internal data class SavedTask(val message: String, val id: String? = null)

    /** Commit exactly the time shown, even if a midnight or time-zone change occurred during editing. */
    suspend fun savePlan(context: Context, text: String, paper: Paper, replacing: String?, draft: TimeIntent.Plan,
                         requestId: UUID = UUID.randomUUID()): SavedTask {
        val now = System.currentTimeMillis()
        val next = draft.timing.next(now) ?: return SavedTask("所选时间已过，请重新选择。")
        val entry = TimeEntry(id = requestId.toString(), paperId = paper.id, revision = paper.revision, book = paper.book, original = text.trim(),
            words = draft.words, timing = draft.timing, agent = draft.agent, idleDays = draft.idleDays,
            onlyChanges = draft.onlyChanges, created = now, next = next, snapshotAllowed = paper.learning && !paper.privateEdits,
            branch = paper.branch, chapter = paper.chapter)
        return try {
            val added = update(context) {
                if (byId(entry.id) != null) return@update false
                val old = replacing?.let { byId(it) }
                if (replacing != null && (old == null || old.aborted)) return@update false
                if (tasks.any { it.id != replacing && it.paperId == (old?.paperId ?: entry.paperId) && it.original == entry.original &&
                        !it.done && !it.aborted }) return@update false
                val source = if (old != null) requireNotNull(vault.read(snapshot(old.id))) else paper.text
                vault.write(snapshot(entry.id), source)
                if (old != null) {
                    active[old.id]?.cancel()
                    old.history.forEach { MeanNotice.cancel(context, it.id) }
                    replace(old.copy(next = null, paused = true, snoozeAt = null, aborted = true, approved = false, approvalKey = "", grantId = "",
                        history = old.history.map { if (it.running) it.copy(running = false, message = "已修改") else it }))
                }
                replace(if (old == null) entry else entry.copy(paperId = old.paperId, revision = old.revision,
                    book = old.book, branch = old.branch, chapter = old.chapter, snapshotAllowed = old.snapshotAllowed))
                true
            }
            if (!added) SavedTask("已有相同约定或原任务已变更，请在任务中心核对。")
            else SavedTask(if (entry.agent) "待授权 · ${entry.timing.display(next)}。确认模型、费用和资料范围后才会执行。"
                else describe(context, entry), entry.id)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            SavedTask("无法确认保存与调度状态，请打开任务中心核对。")
        }
    }

    private fun describe(context: Context, item: TimeEntry): String = buildString {
        append(when (schedule.value) {
            MeanNotice.Registration.EXACT -> "已安排"
            MeanNotice.Registration.APPROXIMATE -> "已安排，系统可能延迟提醒"
            MeanNotice.Registration.DENIED -> "已保存，系统未接受闹钟，请在任务中心重试"
            MeanNotice.Registration.EMPTY -> "已保存"
        })
        item.due?.let { append(" · ${item.timing.display(it)}") }
        if (item.timing.repeated) append(" · 重复")
        if (!MeanNotice.available(context)) append("。通知未开启，只能在任务中心查看。")
    }

    suspend fun readSnapshot(context: Context, item: TimeEntry): String? = withContext(Dispatchers.IO) {
        MeanVault(context).read(snapshot(item.id))
    }

    suspend fun readResult(context: Context, run: TimeRecord): String? = withContext(Dispatchers.IO) {
        MeanVault(context).read(result(run.id))
    }

    /** The foreground editor updates the shared gate before invoking this hook. */
    suspend fun setOffline(context: Context, offline: Boolean) = withContext(Dispatchers.IO) {
        if (offline) {
            active.values.toList().forEach { it.cancel() }
            ScheduledTaskRunner.activeTaskIds.value.forEach { ScheduledTaskRunner.cancelRunningTask(context, it) }
        }
    }

    fun offline(context: Context): Boolean = runCatching {
        MeanEngine(context.applicationContext).offline.value
    }.getOrDefault(true)

    suspend fun restore(context: Context, clockChange: Boolean = false) {
        val now = System.currentTimeMillis()
        update(context) {
            tasks.indices.forEach { index ->
                val item = tasks[index].resync(now, ZoneId.systemDefault(), clockChange)
                tasks[index] = if (item.running) item.copy(history = item.history.map { run ->
                    if (!run.running || run.id in inFlight) run else run.copy(running = false, message = "上次运行被中断，未自动重做")
                }) else item
            }
        }
    }

    private fun digest(text: String): String = MessageDigest.getInstance("SHA-256").digest(text.toByteArray())
        .joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }

    /** Bind unattended access to this specific model, provider, permissions and spending settings. */
    suspend fun modelIdentity(context: Context): Pair<String, String>? = withContext(Dispatchers.IO) {
        val options = MeanSettings.read(MeanVault(context))
        identity(options, availableModels(options))
    }

    fun identity(options: EngineOptions, catalog: ModelCatalog): Pair<String, String>? {
        val id = catalog.idFor(options, Lane.TIMED) ?: return null
        val (provider, model) = catalog.find(id) ?: return null
        val label = "${provider.name} · ${model.displayName.ifBlank { model.modelId }} · ${options.lengths.detail.label} · 单次上限 ${options.limits.request?.let { "¥$it" } ?: "未设"}"
        val fingerprint = digest(listOf(id, label, provider.id, provider.baseUrl, provider.authMode, model.baseUrlOverride, model.modelId, options.limits,
            options.prices[id], options.searchDepth, options.lengths, options.permissions.sortedBy { it.name },
            options.contextBudget, options.effort).joinToString("\n"))
        return (label + if (options.prices[id] == null) " · 价格未知" else "") to fingerprint
    }

    suspend fun approve(context: Context, id: String, identity: String, query: String, source: TimeSource): String {
        val options = withContext(Dispatchers.IO) { MeanSettings.read(MeanVault(context)) }
        if (query.isNotBlank() && (PermissionGroup.WEB !in options.permissions || options.searchDepth <= 0)) {
            return "搜索已关闭。请清空关键词，或先在模型设置里开启搜索。"
        }
        if (modelIdentity(context)?.second != identity) return "模型或预算已变更，请重新查看并确认。"
        val item = update(context) {
            val current = byId(id)?.takeIf { it.agent && !it.approved && !it.aborted } ?: return@update null
            val now = System.currentTimeMillis()
            val next = current.nextAfter(now) ?: return@update null
            if (source == TimeSource.SNAPSHOT && !current.snapshotAllowed) return@update null
            if (source == TimeSource.WEEK && current.book.isBlank()) return@update null
            current.copy(next = next, approved = true, failures = 0, approvalKey = identity, source = source, grantId = UUID.randomUUID().toString(),
                query = query.trim().take(256), paused = false).also { replace(it) }
        } ?: return "原时间已过或任务已变更，请修改时间。"
        return describe(context, item)
    }

    suspend fun pause(context: Context, id: String, pause: Boolean): String {
        val task = update(context) {
            val item = byId(id)?.takeUnless { it.aborted || it.done || it.paused == pause || it.agent && !it.approved } ?: return@update null
            if (pause) active[item.id]?.cancel()
            val future = if (pause) item.next else item.nextAfter(System.currentTimeMillis()) ?: return@update null
            item.copy(paused = pause, next = future, failures = 0, snoozeAt = null,
                history = item.history.map { if (it.running && pause) it.copy(running = false, message = "已暂停") else it })
                .also { replace(it) }
        } ?: return "约定已过期，请修改时间。"
        return if (pause) "已暂停" else describe(context, task)
    }

    suspend fun remove(context: Context, id: String) {
        val item = update(context) {
            val old = byId(id) ?: return@update null
            active[id]?.cancel()
            tasks.remove(old)
            old
        } ?: return
        withContext(Dispatchers.IO) {
            val vault = MeanVault(context)
            vault.remove(snapshot(id))
            item.history.forEach { record ->
                MeanNotice.cancel(context, record.id)
                vault.remove(result(record.id))
            }
        }
    }

    suspend fun cancel(context: Context, id: String): String {
        val prior = update(context) {
            val task = byId(id)?.takeUnless { it.aborted || it.done } ?: return@update null
            replace(task.cancel())
            task
        } ?: return "任务已结束，请核对记录。"
        active[id]?.cancel()
        prior.history.forEach { MeanNotice.cancel(context, it.id) }
        return "已取消后续执行，已保存的结果和快照仍可查看。"
    }

    suspend fun changeCatchUp(context: Context, id: String, allow: Boolean) {
        update(context, rearm = false) { byId(id)?.let { replace(it.copy(catchUp = allow)) } }
    }

    suspend fun revoke(context: Context, id: String) {
        update(context) {
            val item = byId(id)?.takeIf { it.agent && it.approved } ?: return@update
            active[id]?.cancel()
            replace(item.copy(approvalKey = "", approved = false, snoozeAt = null, grantId = "",
                query = "", source = TimeSource.NONE, history = item.history.map {
                    if (it.running) it.copy(running = false, message = "已撤销授权") else it
                }))
        }
    }

    suspend fun action(context: Context, intent: Intent) {
        if (intent.action != MeanNotice.SNOOZE && intent.action != MeanNotice.DONE) return
        val id = intent.getStringExtra(MeanNotice.TASK) ?: return
        val run = intent.getStringExtra(MeanNotice.RUN) ?: return
        respond(context, id, run, intent.action == MeanNotice.SNOOZE)
    }

    suspend fun respond(context: Context, id: String, run: String, snooze: Boolean) {
        respondToReceipt(context, id, run, snooze)
    }

    suspend fun respondToReceipt(context: Context, id: String, run: String, snooze: Boolean): String {
        val changed = update(context) {
            val responded = byId(id)?.respond(run, snooze, System.currentTimeMillis()) ?: return@update false
            replace(responded)
            true
        }
        if (!changed) return "任务或记录已变化，未重复处理。"
        MeanNotice.cancel(context, run)
        return when {
            !snooze -> "已处理本次结果。"
            schedule.value == MeanNotice.Registration.DENIED -> "已保存，系统未接受闹钟，请检查提醒权限。"
            !MeanNotice.available(context) -> "已保存，通知未开启，请稍后到任务中查看。"
            schedule.value == MeanNotice.Registration.APPROXIMATE -> "已延后，系统可能延迟提醒。"
            else -> "已延后十分钟，不会重新发起研究。"
        }
    }

    /** An Agent receives a foreground lease, local notifications complete inside the broadcast lifetime. */
    suspend fun onDue(context: Context) = coroutineScope {
        val app = context.applicationContext
        val now = System.currentTimeMillis()
        val jobs = mutableListOf<Job>()
        val claimed = update(app) {
            tasks.toList().mapNotNull { item ->
                val ready = if (!item.running) item else item.copy(history = item.history.map { record ->
                    if (record.running && record.id !in inFlight) record.copy(running = false, message = "上次已中断") else record
                })
                val claim = ready.claim(now) ?: return@mapNotNull null
                replace(claim)
                if (claim.history.firstOrNull()?.id == ready.history.firstOrNull()?.id || !claim.history.first().running) return@mapNotNull null
                inFlight.add(claim.history.first().id)
                claim
            }
        }
        for (task in claimed) {
            val run = task.history.first()
            val fromSnooze = run.snoozed
            if (task.agent && !fromSnooze) {
                val lease = "mean-time:${run.id}"
                if (offline(app)) {
                    try { finish(app, task, run, "离线模式，已跳过。恢复联网后不会补发。", alert = false) }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { /* The next restore reconciles the claimed occurrence. */ }
                    finally { inFlight.remove(run.id) }
                    continue
                }
                if (!AgentExecutionService.acquire(app, lease) { active[task.id]?.cancel() }) {
                    try { finish(app, task, run, "系统限制了后台执行，请调整时间。", failed = true) }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { /* Keep dispatching the other claimed occurrences. */ }
                    finally { inFlight.remove(run.id) }
                    continue
                }
                val work = background.launch(start = CoroutineStart.LAZY) {
                    val hold = runCatching {
                        val pm = app.getSystemService(PowerManager::class.java)
                        pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Mean:TimedReading")?.apply {
                            setReferenceCounted(false)
                            acquire(165_000L)
                        }
                    }.getOrNull()
                    try { execute(app, task, run, false) } catch (failure: Exception) {
                        if (failure is CancellationException) throw failure
                        // Vault unavailable. A future restore marks this receipt interrupted, never replaying effects.
                    } finally {
                        runCatching { if (hold?.isHeld == true) hold.release() }
                    }
                }
                active[task.id] = work
                work.invokeOnCompletion {
                    active.remove(task.id, work)
                    inFlight.remove(run.id)
                    AgentExecutionService.release(lease)
                }
                work.start()
            } else {
                jobs += launch(Dispatchers.IO) {
                    try { execute(app, task, run, fromSnooze) }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { /* Recoverable storage failure for one receipt. */ }
                    finally { inFlight.remove(run.id) }
                }
            }
        }
        jobs.joinAll()
    }

    private suspend fun execute(context: Context, task: TimeEntry, run: TimeRecord, snooze: Boolean) {
        try {
            if (!isCurrent(task.id, run.id, true)) return
            val vault = MeanVault(context)
            when {
                snooze -> {
                    val original = vault.read(result(task.snoozeSource))
                    finish(context, task, run, original ?: "原结果已不可用，未重新执行。", failed = original == null)
                }
                task.idleDays > 0 -> {
                    val library = PaperLibrary(vault)
                    val latest = if (task.book.isBlank()) library.load(task.paperId)?.updatedAt else {
                        library.all().filter { it.book == task.book && it.branch == task.branch }.maxOfOrNull { it.updatedAt }
                    }
                    if (latest == null || !task.inactiveSince(latest, System.currentTimeMillis())) {
                        finish(context, task, run, "尚未满足未写作条件", alert = false)
                    } else finish(context, task, run, task.words, idleSource = latest)
                }
                !task.agent -> finish(context, task, run, task.words)
                !task.approved || task.approvalKey != modelIdentity(context)?.second -> {
                    finish(context, task, run, "模型、服务或预算已变更，任务需要再次授权。", revoke = true)
                }
                offline(context) -> finish(context, task, run, "离线模式，已跳过。", alert = false)
                else -> {
                    val engine = MeanEngine(context)
                    val inputs = mutableListOf<String>()
                    val references = mutableListOf<TimeReference>()
                    if (task.source != TimeSource.NONE) {
                        val library = PaperLibrary(vault)
                        val candidates = when (task.source) {
                            TimeSource.WEEK, TimeSource.MONTH -> library.all()
                            else -> listOfNotNull(library.load(task.paperId))
                        }
                        val selected = TimeMaterial.selected(task, candidates, System.currentTimeMillis())
                        val frozen = if (task.source == TimeSource.SNAPSHOT) vault.read(snapshot(task.id)) else null
                        inputs.addAll(TimeMaterial.excerpts(task, selected, frozen))
                        references.addAll(TimeMaterial.references(task, selected, frozen))
                        if (inputs.isEmpty()) {
                            finish(context, task, run, "授权范围内无可用正文，未发起模型请求。", alert = false)
                            return
                        }
                    }
                    val previous = TimeMaterial.previous(task, references)
                    if (previous != null) inputs.add("上次摘要\n${previous.message}")
                    if (!isCurrent(task.id, run.id, true)) return
                    if (offline(context)) {
                        finish(context, task, run, "离线模式，已跳过。", alert = false)
                        return
                    }
                    val request = MeanRequest(
                        id = run.id, taskId = task.id, question = task.original, context = inputs,
                        instruction = "现在是已授权的只读定时任务。仅撰写本次结果，不创建任务，不执行其他操作。没有证据时说明限制。" +
                            if (previous != null) "如与上次相比没有重要变化，只返回 NO_CHANGE。" else "",
                        automatic = true, deep = false, toolsConfirmed = false, documentId = task.paperId,
                        scheduled = true, scheduledSearch = task.query.ifBlank { null }, scheduledApproval = task.approvalKey,
                    )
                    val reply = withTimeout(150_000L) { engine.stream(request).last() }
                    val answer = reply.detail.ifBlank { reply.quick }.trim()
                    if (reply.error != null || answer.isBlank()) {
                        finish(context, task, run, reply.error?.take(150) ?: "任务未取得结果。", failed = true)
                    } else {
                        val hash = digest(answer)
                        val changed = !task.onlyChanges || (answer != "NO_CHANGE" && hash != previous?.digest)
                        val text = if (!changed) "本次没有重要变化" else buildString {
                            append(answer)
                            if (reply.sources.isNotEmpty()) append("\n\n" + reply.sources.joinToString("\n"))
                        }
                        finish(context, task, run, text, alert = changed, hash = if (changed) hash else "", references = references)
                    }
                }
            }
        } catch (_: TimeoutCancellationException) {
            finish(context, task, run, "本次执行超时。", failed = true)
        } catch (cancelled: CancellationException) {
            withContext(NonCancellable) { finish(context, task, run, "已停止运行", alert = false) }
            throw cancelled
        } catch (_: Exception) {
            finish(context, task, run, "本次执行未完成，请检查设置与资料权限。", failed = true)
        }
    }

    private fun isCurrent(id: String, run: String, requireRunning: Boolean): Boolean = entries.value.any { item ->
        item.id == id && !item.aborted && !item.paused && item.history.any {
            it.id == run && !it.dismissed && (!requireRunning || it.running)
        }
    }

    private suspend fun finish(
        context: Context, task: TimeEntry, run: TimeRecord, text: String, alert: Boolean = true,
        failed: Boolean = false, revoke: Boolean = false, idleSource: Long? = null, hash: String = "",
        references: List<TimeReference> = run.references,
    ) {
        val valid = update(context) {
            val item = byId(task.id) ?: return@update false
            if (item.paused || item.history.none { it.id == run.id && it.running }) return@update false
            vault.write(result(run.id), text)
            val failures = if (failed) item.failures + 1 else 0
            val done = item.updateRun(run.id) { it.copy(message = text.take(320), running = false, saved = true,
                digest = hash, failed = failed, references = references) }
            replace(done.copy(failures = failures, paused = failures >= 3, approved = !revoke && done.approved,
                approvalKey = if (revoke) "" else done.approvalKey,
                grantId = if (revoke) "" else done.grantId,
                snoozeAt = if (revoke) null else done.snoozeAt,
                lastIdleSource = idleSource ?: done.lastIdleSource))
            true
        }
        if (!valid || !alert) return
        val accepted = try {
            MeanNotice.post(context, task.id, run.id, text) { isCurrent(task.id, run.id, false) }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { false }
        if (accepted) update(context, false) {
            byId(task.id)?.let { item -> replace(item.updateRun(run.id) { it.copy(posted = true) }) }
        }
    }
}
