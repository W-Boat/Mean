package io.github.mangi.eta.mean.engine

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.mangi.eta.data.model.ReasoningEffort
import io.github.mangi.eta.mean.mind.Presence
import io.github.mangi.eta.mean.shell.Desk
import io.github.mangi.eta.mean.shell.Entry
import io.github.mangi.eta.mean.shell.Ink
import io.github.mangi.eta.mean.shell.LeafButton
import io.github.mangi.eta.mean.shell.LeafGroup
import io.github.mangi.eta.mean.shell.LeafIcon
import io.github.mangi.eta.mean.shell.LeafMenu
import io.github.mangi.eta.mean.shell.LeafSwitch
import io.github.mangi.eta.mean.shell.NativeTasks
import io.github.mangi.eta.mean.shell.Page
import io.github.mangi.eta.mean.shell.Setting
import io.github.mangi.eta.ui.components.ModelPickerSheetContent
import io.github.mangi.eta.ui.components.SettingsTextField
import io.github.mangi.eta.ui.model.AgentModelPickerProjector
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
private fun Note(label: String) {
    Text(label, style = MiuixTheme.textStyles.footnote1.copy(fontSize = 13.sp, lineHeight = 20.sp), color = Ink.current.muted)
}

@Composable
private fun Action(label: String, active: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    io.github.mangi.eta.mean.shell.Action(label, chosen = active, enabled = enabled, click = onClick)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ModelActions(content: @Composable () -> Unit) {
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { content() }
}

@Composable
internal fun MeanToolApprovals(engine: MeanEngine) {
    val queue by engine.approvals.collectAsState()
    val pending = queue.firstOrNull() ?: return
    key(pending) {
        Dialog(onDismissRequest = { pending.decision.complete(false) }) {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(MiuixTheme.colorScheme.surface)
                    .verticalScroll(rememberScrollState()).padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("允许这一次调用？", Modifier.semantics { heading() })
                Text(pending.title.visibleArgument())
                Note("请核对地址、命令和文件范围。返回的文字将发给 ${pending.destination.visibleArgument()}，继续回答可能产生模型费用。")
                Text(pending.arguments.visibleArgument(), Modifier.fillMaxWidth()
                    .background(Ink.current.field, RoundedCornerShape(18.dp)).padding(16.dp))
                Note("拒绝或 90 秒内未确认，本轮将停止调用工具。")
                ModelActions {
                    LeafButton("拒绝", soft = true) { pending.decision.complete(false) }
                    LeafButton("仅允许这次") { pending.decision.complete(true) }
                }
            }
        }
    }
}

private val invisibleDirection = Regex("[\\u202A-\\u202E\\u2066-\\u2069]")
private fun String.visibleArgument() = replace(invisibleDirection, "�")

internal data class ModelPanelData(val options: EngineOptions, val catalog: ModelCatalog, val charges: List<Charge>,
                                 val ledgerUnavailable: Boolean = false) {
    override fun toString() = "ModelPanelData(${catalog.providers.size} providers, ${charges.size} records)"
}

/** A read-only snapshot allows rendering the real page without touching the user's encrypted settings. */
internal val LocalModelPanelData = staticCompositionLocalOf<ModelPanelData?> { null }

private suspend fun MeanEngine.panelData(ledger: Boolean, edit: ((EngineOptions) -> EngineOptions)?): ModelPanelData = withContext(Dispatchers.IO) {
    val options = if (edit != null) MeanSettings.change(vault, edit) else MeanSettings.read(vault)
    val charges = if (ledger) try {
        MeanLedger.read(vault).map { it.repriceIfUnknown(options.prices) }
    } catch (e: CancellationException) { throw e } catch (_: Exception) { null } else emptyList()
    ModelPanelData(options, availableModels(options), charges.orEmpty(), ledgerUnavailable = charges == null)
}

private enum class Section { PICK, ROUTES, LENGTH, CONNECT, PERMISSIONS, PRICE, BUDGET, LEDGER, TASK, EFFORT, REMOVE }

@Composable
private fun SearchModels(catalog: ModelCatalog, lane: Lane, id: String?, enabled: Boolean,
                         choose: (String) -> Unit, browse: () -> Unit) {
    var query by remember { mutableStateOf("") }
    val colors = Ink.current
    Entry(query, "查找模型", Modifier.fillMaxWidth()) { query = it.take(120).replace('\n', ' ') }
    val matches = remember(catalog, query, id) {
        val term = query.trim()
        catalog.providers.filter { it.isEnabled }.flatMap { provider ->
            provider.models.filter { model -> model.isEnabled && (model.modelId.contains(term, true) ||
                model.displayName.contains(term, true) || provider.name.contains(term, true)) }.map { provider.name to it }
        }.sortedByDescending { it.second.id == id }
    }
    if (matches.isEmpty()) Note(if (query.isBlank()) "尚未连接模型。可从右上角添加，继续写作无需联网。" else "没有找到这个模型。")
    else LeafGroup(Modifier.selectableGroup()) {
        matches.take(5).forEach { (provider, model) ->
            val selected = model.id == id
            Row(Modifier.fillMaxWidth().heightIn(min = 53.dp).selectable(selected, enabled = enabled, role = Role.RadioButton) {
                if (!selected) choose(model.id)
            }.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(model.displayName.ifBlank { model.modelId }.visibleArgument(), fontSize = 16.sp,
                        color = if (selected) colors.blue else colors.ink, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    Note(provider.visibleArgument() + if (selected) " · ${lane.label}" else "")
                }
                if (selected) LeafIcon("yes", color = colors.blue)
            }
        }
        if (matches.size > 5) LeafMenu("全部模型", "search", "按服务商选择") { if (enabled) browse() }
    }
}

@Composable
private fun <T> Segments(items: List<T>, selected: T?, enabled: Boolean, label: (T) -> String, choose: (T) -> Unit) {
    val colors = Ink.current
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val compact = maxWidth.value / LocalDensity.current.fontScale < items.size * 78
        if (compact || items.size > 4) Options(items, selected, enabled, label, choose)
        else Row(Modifier.fillMaxWidth().selectableGroup().background(colors.field, RoundedCornerShape(17.dp))
            .padding(4.dp), horizontalArrangement = Arrangement.spacedBy(1.dp)) {
            items.forEach { item ->
                val chosen = item == selected
                Box(Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(13.dp))
                    .background(if (chosen) colors.paper else Color.Transparent)
                    .selectable(chosen, enabled = enabled, role = Role.RadioButton) { if (!chosen) choose(item) }
                    .padding(4.dp), contentAlignment = Alignment.Center) {
                    Text(label(item), color = if (chosen) colors.ink else colors.muted,
                        fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Normal, fontSize = 14.sp)
                }
            }
        }
    }
}

@Composable
private fun ModelColumns(models: @Composable () -> Unit, preferences: @Composable () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth.value / LocalDensity.current.fontScale >= 570f) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(23.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) { models() }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) { preferences() }
            }
        } else Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            models()
            preferences()
        }
    }
}

@Composable
private fun CompanionPreferences(desk: Desk, active: Boolean) {
    val state by desk.mind.state.collectAsState()
    val chosen = if (desk.options.quiet) null else state.presence
    LeafMenu("我的伙伴", "moon", if (state.ready) chosen?.label ?: "独处" else "查看陪伴设置") { desk.openCompanion() }
    val modes = listOf(null, Presence.PARTNER, Presence.ACTIVE)
    if (state.ready) Segments(if (chosen in modes) modes else modes + chosen, chosen, active && !state.saving,
        { it?.label ?: "独处" }) { next ->
        if (next != null) desk.mind.update { it.copy(presence = next) }
        if (desk.options.quiet != (next == null)) desk.configure(desk.options.copy(quiet = next == null))
    }
}

@Composable
private fun UsageSummary(state: ModelPanelData) {
    val charges = state.charges
    val total = remember(charges) { charges.sumOf { it.prompt + it.reply } }
    val amount = remember(charges) { charges.sumOf { it.price ?: 0.0 } }
    val known = !state.ledgerUnavailable && remember(charges) { charges.all { it.price != null } }
    val cap = state.options.limits.monthly
    val colors = Ink.current
    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        listOf("本月用量" to if (state.ledgerUnavailable) "未知" else total.toString(),
            "估算" to if (known) String.format(Locale.ROOT, "¥%.2f", amount) else "未知",
            "实际" to "未知").forEach { (label, value) ->
            Column(Modifier.weight(1f)) {
                Note(label)
                Text(value, color = colors.ink, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
    if (cap != null && cap > 0 && known) {
        Box(Modifier.fillMaxWidth().height(9.dp).clip(RoundedCornerShape(10.dp)).background(colors.field)) {
            Spacer(Modifier.fillMaxWidth((amount / cap).coerceIn(0.0, 1.0).toFloat()).height(9.dp).background(colors.blue))
        }
    }
    Note(when {
        state.ledgerUnavailable -> "无法读取本月用量。请打开请求摘要重试。"
        !known -> "有未定价请求，费用未知。实际以服务商账单为准。"
        else -> "用量按 Token 统计，含预留。实际金额以服务商账单为准。"
    })
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> Options(items: List<T>, selected: T?, enabled: Boolean, title: (T) -> String, choose: (T) -> Unit) {
    val colors = Ink.current
    FlowRow(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        items.forEach { item ->
            val chosen = item == selected
            Box(Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).clip(RoundedCornerShape(12.dp))
                .selectable(chosen, enabled = enabled, role = Role.RadioButton) { choose(item) }
                .padding(vertical = 5.dp).background(if (chosen) colors.tint else Color.Transparent, RoundedCornerShape(10.dp))
                .padding(horizontal = 10.dp, vertical = 7.dp), contentAlignment = Alignment.Center) {
                Text(title(item), color = if (chosen) colors.accent else colors.muted, fontSize = 14.sp,
                    fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Normal)
            }
        }
    }
}

@Composable
private fun SettingRow(label: String, summary: String, open: Boolean, onClick: () -> Unit) {
    val muted = Ink.current.muted
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(10.dp))
        .semantics { stateDescription = if (open) "已展开" else "已收起" }
        .clickable(role = Role.Button, onClick = onClick).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        val ink = if (open) Ink.current.blue else Ink.current.ink
        if (summary.isEmpty()) {
            Text(label, Modifier.weight(1f), color = ink, style = MiuixTheme.textStyles.body1.copy(fontSize = 16.sp))
        } else if (summary.length > 8 || LocalDensity.current.fontScale > 1.2f) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(label, color = ink)
                Text(summary, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    color = MiuixTheme.colorScheme.onSurfaceSecondary, style = MiuixTheme.textStyles.footnote1)
            }
        } else {
            Text(label, color = ink)
            Text(summary, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis,
                color = MiuixTheme.colorScheme.onSurfaceSecondary, style = MiuixTheme.textStyles.footnote1,
                textAlign = androidx.compose.ui.text.style.TextAlign.End)
        }
        LeafIcon(if (open) "down" else "next", color = muted, size = 16.dp)
    }
}

/** The parent owns vertical scrolling. Only the bounded Eta picker has its own list. */
@Composable
internal fun MeanModelPanel(
    engine: MeanEngine,
    modifier: Modifier = Modifier,
    active: Boolean = true,
    onManage: (() -> Unit)? = null,
    desk: Desk? = null,
) {
    val scope = rememberCoroutineScope()
    val snapshot = LocalModelPanelData.current
    val offline = engine.offline.collectAsState().value
    var data by remember(engine, snapshot) { mutableStateOf(snapshot) }
    var error by remember(engine) { mutableStateOf<String?>(null) }
    var operation by remember(engine) { mutableStateOf<Job?>(null) }
    val busy = operation != null
    var section by rememberSaveable { mutableStateOf<Section?>(null) }
    var route by rememberSaveable { mutableStateOf(Lane.PRIMARY) }
    if (onManage == null && desk != null && desk.addModelRequested) LaunchedEffect(desk) {
        route = Lane.PRIMARY
        section = Section.CONNECT
        desk.addModelRequested = false
    }
    fun reload(keep: Boolean = false, change: ((EngineOptions) -> EngineOptions)? = null): Job? {
        if (operation != null || !active || snapshot != null) return null
        error = null
        val ledger = onManage == null
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val loaded = engine.panelData(ledger, change)
                if (operation !== coroutineContext[Job]) return@launch
                data = loaded
                if (!keep && change != null) section = null
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (operation === coroutineContext[Job]) error = (e as? MeanFailure)?.hint ?: "未能读写模型设置，请检查可用存储"
            } finally {
                if (operation === coroutineContext[Job]) operation = null
            }
        }
        operation = job
        job.start()
        return job
    }
    fun toggle(item: Section) {
        if (active && operation == null) {
            error = null
            section = if (section == item) null else item
        }
    }
    if (active) {
        LifecycleResumeEffect(engine, snapshot) {
            val read = reload(keep = true)
            onPauseOrDispose {
                if (operation === read) operation = null
                read?.cancel()
            }
        }
        // A blocked provider store may ignore cancellation. Free the retry action independently.
        val load = operation
        if (load != null && data == null) LaunchedEffect(load) {
            delay(10_000)
            if (operation === load && data == null) {
                operation = null
                load.cancel()
                error = "读取模型超时，请检查本机存储后重试。"
            }
        }
        BackHandler(section != null && section != Section.PICK && section != Section.CONNECT) { section = null; error = null }
    }
    Column(modifier.fillMaxWidth().padding(bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (!active && data == null) return@Column
        if (offline) Note("完全离线，联网回答已暂停。仍可调整模型设置。")
        error?.let {
            Note(it)
            if (data != null) Action("重新读取", enabled = !busy) { reload(keep = true) }
        }
        val state = data
        if (state == null) {
            if (busy || error == null) Note("正在读取模型…") else Action("重新读取") { reload() }
            if (onManage != null) LeafGroup { LeafMenu("模型分工与预算", "layers", click = onManage) }
            return@Column
        }
        val options = state.options
        val catalog = state.catalog
        val primary = catalog.find(catalog.idFor(options, Lane.PRIMARY))
        val lane = when {
            onManage == null || section == Section.PICK -> route
            primary == null || !options.forceResearch -> Lane.PRIMARY
            else -> Lane.RESEARCH
        }
        val id = catalog.idFor(options, lane)
        val current = catalog.find(id)
        val modelName = current?.second?.let { it.displayName.ifBlank { it.modelId } }
        val config = remember(catalog, id) { current?.let { runCatching { catalog.config(id) }.getOrNull() } }
        val selectable = catalog.providers.any { provider -> provider.isEnabled && provider.models.any { it.isEnabled } }
        val efforts = config?.reasoningCapabilities?.selectableEfforts.orEmpty()
        val preferred = config?.reasoningCapabilities?.normalize(ReasoningEffort.fromWireValue(options.effort) ?: ReasoningEffort.DEFAULT)
        if (onManage != null) ModelColumns(models = {
            SearchModels(catalog, lane, id, active && !busy, choose = { model ->
                reload { it.copy(routes = it.routes + (lane to model)) }
            }, browse = { route = lane; toggle(Section.PICK) })
            if (selectable && current == null) Note("原连接不可用，请重新选择。")
            else if (current != null && config == null) Note("请检查服务地址和密钥。")
            else if (config != null) Note(if (config.supportsImageInput) "可读图" else "仅文字，可用本机识别结果提问。")
            if (primary != null) Segments(listOf(false, true), options.forceResearch, active && !busy,
                { if (it) "深度思考" else "日常" }) { deep ->
                if (deep && catalog.find(catalog.idFor(options, Lane.RESEARCH)) == null) {
                    route = Lane.RESEARCH
                    toggle(Section.PICK)
                } else reload { it.copy(forceResearch = deep) }
            }
            if (desk != null) NativeTasks(desk)
        }, preferences = {
            if (desk != null) CompanionPreferences(desk, active)
            if (efforts.isNotEmpty()) {
                Note("思考强度")
                Segments(efforts, preferred, active && !busy, ReasoningEffort::displayName) { effort ->
                    reload { it.copy(effort = effort.wireValue) }
                }
            }
            Note("搜索深度")
            Segments(listOf(0, 2, 6), options.searchDepth, active && !busy,
                { when (it) { 0 -> "不搜索"; 2 -> "快速"; else -> "深研" } }) { depth ->
                if (depth == 0 && snapshot == null) engine.cancelAll()
                reload { it.copy(searchDepth = depth) }
            }
            if (options.searchDepth !in setOf(0, 2, 6)) Note("自定 · 最多 ${options.searchDepth} 次")
            if (PermissionGroup.WEB !in options.permissions) Note("网页工具已关闭，调整深度不会授予权限。")
            LeafGroup {
                if (desk != null) LeafMenu("人格与记忆", "person") {
                    desk.writingSettingsRequested = Setting.PERSONA.name
                    desk.openPage(Page.APPEARANCE)
                }
                LeafMenu("模型分工与预算", "layers") { if (active && !busy) onManage() }
                if (desk != null) LeafMenu("工具与权限", "shield") {
                    desk.writingSettingsRequested = Setting.TOOLS.name
                    desk.openPage(Page.APPEARANCE)
                }
                SettingRow("回答长度", options.lengths.label, section == Section.LENGTH) { toggle(Section.LENGTH) }
            }
        }) else {
            UsageSummary(state)
            LeafGroup {
                SettingRow("每月上限与预算", options.limits.monthly?.let { "¥$it" } ?: "未设上限", section == Section.BUDGET) { toggle(Section.BUDGET) }
                SettingRow("请求摘要", "本月用量", section == Section.LEDGER) {
                    toggle(Section.LEDGER)
                    if (section == Section.LEDGER) reload(keep = true)
                }
                SettingRow("分配模型", lane.label, section == Section.ROUTES) { toggle(Section.ROUTES) }
                LeafMenu("添加模型", "add", "分配到${lane.label}") { toggle(Section.CONNECT) }
                SettingRow("回答长度", options.lengths.label, section == Section.LENGTH) { toggle(Section.LENGTH) }
            }
            when (section) {
                Section.BUDGET -> BudgetEditor(options, busy) { limits, amount -> reload { it.copy(limits = limits, contextBudget = amount) } }
                Section.LEDGER -> {
                    if (busy) Note("正在读取用量…") else if (!state.ledgerUnavailable && error == null) UsageHistory(catalog, state.charges)
                    Action("刷新", enabled = !busy) { reload(keep = true) }
                }
                Section.ROUTES -> {
                    Note("图片由日常模型处理。未单独分配的用途跟随日常模型。")
                    LeafGroup {
                        Lane.entries.forEach { target ->
                            val item = catalog.find(catalog.idFor(options, target))?.second
                            LeafMenu(target.label, detail = item?.displayName?.ifBlank { item.modelId } ?: "未配置") {
                                route = target
                                toggle(if (selectable) Section.PICK else Section.CONNECT)
                            }
                        }
                    }
                }
                else -> Unit
            }
            if (selectable) LeafMenu("${lane.label}模型", "layers", modelName ?: "重新选择") { toggle(Section.PICK) }
            else Note("未找到已启用的模型。请添加连接，或在服务商设置中启用已有模型。")
        }
        if (selectable) {
            if (active && section == Section.PICK) key(lane) {
                Dialog(onDismissRequest = { section = null }) {
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Ink.current.sheet)) {
                        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("${lane.label}模型", Modifier.weight(1f).semantics { heading() }, fontWeight = FontWeight.Medium)
                            Action("取消") { section = null }
                        }
                        val picker = remember(catalog, id) { AgentModelPickerProjector.project(catalog.providers, current?.first?.id, id) }
                        ModelPickerSheetContent(picker, id, null) { selection ->
                            if (selection != null) {
                                section = null
                                reload { it.copy(routes = it.routes + (lane to selection),
                                    forceResearch = it.forceResearch || (onManage != null && lane == Lane.RESEARCH)) }
                            }
                        }
                    }
                }
            }
        }
        if (section == Section.LENGTH) {
            LengthEditor(options.lengths, busy || !active) { lengths -> reload { it.copy(lengths = lengths) } }
        }
        if (onManage != null) return@Column
        if (lane != Lane.PRIMARY && options.routes[lane] != null) {
            Action("改为跟随日常模型", enabled = !busy && primary != null) { reload { it.copy(routes = it.routes - lane) } }
        }
        if (section == Section.CONNECT) {
            Dialog(onDismissRequest = { if (!busy) { section = null; error = null } }) {
                Column(Modifier.fillMaxWidth().background(Ink.current.paper, RoundedCornerShape(22.dp))
                    .verticalScroll(rememberScrollState()).padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("添加模型", Modifier.weight(1f).semantics { heading() }, fontWeight = FontWeight.SemiBold)
                        Action("取消", enabled = !busy) { section = null; error = null }
                    }
                    Note("保存后用于${lane.label}。如尚未选择日常模型，将同时用作日常模型。")
                    ConnectionForm(busy) { model ->
                        reload { old ->
                            model.provider()
                            val assignments = if (old.routes[Lane.PRIMARY] == null && catalog.find(catalog.defaultId) == null) {
                                old.routes + (Lane.PRIMARY to model.id)
                            } else old.routes
                            old.copy(privateModels = old.privateModels + model, routes = assignments + (lane to model.id))
                        }
                    }
                    error?.let { Note(it) }
                }
            }
        }
        if (id != null && current != null) {
            if (config == null) Note("连接配置不可用，请检查服务地址和密钥。")
            else Note("${config.baseUrl.toHttpUrlOrNull()?.host.orEmpty()} · 窗口 ${config.knownContextWindow?.toString() ?: "未知"} · " +
                if (config.supportsImageInput) "可读图" else "仅文字，可用本机识别的文字提问")
            if (efforts.isNotEmpty()) {
                SettingRow("思考强度", preferred?.displayName.orEmpty(), section == Section.EFFORT) { toggle(Section.EFFORT) }
                if (section == Section.EFFORT) {
                    Note("所有连接共享偏好，快答优先低延迟。")
                    Segments(efforts, preferred, !busy, ReasoningEffort::displayName) { effort -> reload { it.copy(effort = effort.wireValue) } }
                }
            } else if (config != null) Note("此模型未提供可调整的推理强度。")
            val tariff = options.prices[id]
            SettingRow("本模型单价", if (tariff == null) "未设置" else "¥${tariff.input} 入 / ¥${tariff.output} 出",
                section == Section.PRICE) { toggle(Section.PRICE) }
            if (section == Section.PRICE) key(id) {
                PriceEditor(tariff, busy) { rate ->
                    reload { it.copy(prices = if (rate == null) it.prices - id else it.prices + (id to rate)) }
                }
            }
            if (options.privateModels.any { it.id == id }) key(id) {
                if (section != Section.REMOVE) Action("移除此连接", enabled = !busy) { toggle(Section.REMOVE) }
                else {
                    Note("将移除 $modelName 并删除本机密钥。关联的定时任务需要重新授权。")
                    ModelActions {
                        Action("取消") { section = null }
                        Action("确认移除", enabled = !busy) {
                            if (snapshot == null) engine.cancelAll()
                            reload { it.removeModel(id) }
                        }
                    }
                }
            }
        }
        LeafGroup {
            SettingRow("任务额度", options.taskBudget.title, section == Section.TASK) { toggle(Section.TASK) }
            SettingRow("工具权限与搜索深度", "", section == Section.PERMISSIONS) { toggle(Section.PERMISSIONS) }
        }
        if (section == Section.TASK) {
            TaskBudgetChoices(options, busy) { selection -> reload { it.copy(taskBudget = selection.taskBudget) } }
        }
        if (section == Section.PERMISSIONS) {
            Note("仅在明确授权的 Agent 请求中提供工具。每次调用再次核对参数。定时检索只发送安排时授权的固定关键词。")
            LeafGroup {
                PermissionGroup.entries.forEach { item ->
                    LeafSwitch(item.label, item in options.permissions, enabled = !busy) { next ->
                        if (!next && snapshot == null) engine.cancelAll()
                        reload(keep = true) { it.copy(permissions = if (next) it.permissions + item else it.permissions - item) }
                    }
                }
            }
            Note("每次研究最多检索或打开网页的次数")
            Options(listOf(0, 1, 2, 4, 6), options.searchDepth, !busy, { if (it == 0) "关" else it.toString() }) { depth ->
                if (depth == 0 && snapshot == null) engine.cancelAll()
                reload(keep = true) { it.copy(searchDepth = depth) }
            }
        }
        error?.let { if (section != null) Note(it) }
    }
}

@Composable
private fun LengthEditor(lengths: OutputLengths, busy: Boolean, save: (OutputLengths) -> Unit) {
    val modes = remember(lengths) { androidx.compose.runtime.mutableStateListOf(lengths.quick.mode, lengths.detail.mode) }
    val values = remember(lengths) { androidx.compose.runtime.mutableStateListOf(
        lengths.quick.custom?.toString().orEmpty(), lengths.detail.custom?.toString().orEmpty(),
    ) }
    var invalid by remember { mutableStateOf(false) }
    listOf("快答与日常", "深研、工具与定时").forEachIndexed { index, label ->
        val selected = modes[index]
        Note(label + selected.cap?.let { "   ·   $it tokens" }.orEmpty())
        Options(LengthMode.entries, selected, !busy, LengthMode::title) { mode ->
            modes[index] = mode
            invalid = false
        }
        if (selected == LengthMode.CUSTOM) {
            SettingsTextField("输出上限，32 至 131072 tokens", values[index]) { values[index] = it; invalid = false }
        }
    }
    Note(if (invalid) "请输入 32 至 131072 之间的整数" else "上限受模型窗口和服务商限制。订阅不支持上限时，按本机估算停止接收。")
    ModelActions {
        Action("恢复默认", enabled = !busy) { save(OutputLengths()) }
        Action("保存长度", active = true, enabled = !busy) {
            fun read(index: Int): OutputLength {
                val mode = modes[index]
                return OutputLength(mode, if (mode == LengthMode.CUSTOM) values[index].trim().toIntOrNull() else null)
            }
            val value = runCatching { OutputLengths(read(0), read(1)) }.getOrNull()
            if (value == null) invalid = true else save(value)
        }
    }
}

@Composable
private fun ConnectionForm(busy: Boolean, save: (PrivateModel) -> Unit) {
    var wire by remember { mutableStateOf(Wire.CHAT) }
    var url by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var window by remember { mutableStateOf("") }
    var secret by remember { mutableStateOf("") }
    Options(Wire.entries, wire, !busy, Wire::label) { wire = it }
    Note("使用服务商提供的基础地址，保留版本路径。密钥仅存于本机加密库。")
    SettingsTextField("模型 ID", name, enabled = !busy) { name = it }
    SettingsTextField("服务地址 · HTTPS", url, enabled = !busy) { url = it }
    SettingsTextField("API 密钥", secret, secret = true, enabled = !busy) { secret = it }
    SettingsTextField("上下文窗口，可留空", window, enabled = !busy) { window = it }
    LeafButton("保存并选择", Modifier.fillMaxWidth(), enabled = !busy && name.isNotBlank() && url.isNotBlank() && secret.isNotBlank()) {
        save(PrivateModel(url = url.trim(), name = name.trim(), secret = secret.trim(), wire = wire,
            window = if (window.isBlank()) null else window.toIntOrNull() ?: -1))
    }
}

private fun String.money(): Double? {
    if (isBlank()) return null
    return toDoubleOrNull()?.takeIf { it.isFinite() && it in 0.0..1.0e9 } ?: throw MeanFailure("请输入有效的非负金额")
}

@Composable
private fun PriceEditor(rate: Price?, busy: Boolean, save: (Price?) -> Unit) {
    var input by remember { mutableStateOf(rate?.input?.toString().orEmpty()) }
    var output by remember { mutableStateOf(rate?.output?.toString().orEmpty()) }
    var cache by remember { mutableStateOf(rate?.cache?.toString().orEmpty()) }
    var write by remember { mutableStateOf(rate?.write?.toString().orEmpty()) }
    var error by remember { mutableStateOf<String?>(null) }
    Note("人民币 / 百万 Token。未设置缓存价时按输入价估算。")
    SettingsTextField("输入", input) { input = it }
    SettingsTextField("输出", output) { output = it }
    SettingsTextField("缓存命中", cache) { cache = it }
    SettingsTextField("缓存写入", write) { write = it }
    error?.let { Note(it) }
    ModelActions {
        Action("保存单价", true, !busy) {
            try {
                save(Price(input.money() ?: throw MeanFailure("请填写输入价"),
                    output.money() ?: throw MeanFailure("请填写输出价"), cache.money(), write.money()))
            } catch (e: MeanFailure) { error = e.hint }
        }
        if (rate != null) Action("清空单价", enabled = !busy) { save(null) }
    }
}

@Composable
private fun BudgetEditor(options: EngineOptions, busy: Boolean, save: (Limits, Int) -> Unit) {
    val limits = options.limits
    var day by remember { mutableStateOf(limits.daily?.toString().orEmpty()) }
    var month by remember { mutableStateOf(limits.monthly?.toString().orEmpty()) }
    var auto by remember { mutableStateOf(limits.autoDaily?.toString().orEmpty()) }
    var research by remember { mutableStateOf(limits.researchDaily?.toString().orEmpty()) }
    var scheduled by remember { mutableStateOf(limits.scheduledDaily?.toString().orEmpty()) }
    var request by remember { mutableStateOf(limits.request?.toString().orEmpty()) }
    var tokens by remember { mutableStateOf(limits.dayTokens?.toString().orEmpty()) }
    var amount by remember { mutableStateOf(options.contextBudget.toString()) }
    var error by remember { mutableStateOf<String?>(null) }
    Note("金额为人民币，留空不限。请求前按模型用量估算预留，实际以服务商账单为准。费用受限时未定价请求会被阻止。")
    SettingsTextField("每日费用", day) { day = it }
    SettingsTextField("每月费用", month) { month = it }
    SettingsTextField("每日陪写与定时费用", auto) { auto = it }
    SettingsTextField("每日研究与工具费用", research) { research = it }
    SettingsTextField("每日定时费用", scheduled) { scheduled = it }
    SettingsTextField("单次请求费用，含工具续答", request) { request = it }
    SettingsTextField("每日 Token", tokens) { tokens = it }
    SettingsTextField("单次参考资料 Token", amount) { amount = it }
    error?.let { Note(it) }
    Action("保存预算", true, !busy) {
        try {
            val cap = if (tokens.isBlank()) null else tokens.toLongOrNull()?.takeIf { it >= 0 } ?: throw MeanFailure("请输入非负整数")
            val context = amount.toIntOrNull()?.takeIf { it in 256..48000 } ?: throw MeanFailure("参考资料预算应在 256 到 48000 之间")
            save(Limits(day.money(), month.money(), auto.money(), request.money(), cap, research.money(), scheduled.money()), context)
        } catch (e: MeanFailure) { error = e.hint }
    }
}

@Composable
private fun UsageHistory(catalog: ModelCatalog, charges: List<Charge>) {
    val format = remember { DateTimeFormatter.ofPattern("MM-dd HH:mm").withZone(ZoneId.systemDefault()) }
    val today = LocalDate.now().toString()
    val tokens = remember(charges, today) { charges.filter { it.date == today }.sumOf { it.prompt + it.reply } }
    Text("今日用量  $tokens tokens", fontWeight = FontWeight.Medium)
    val total = charges.sumOf { it.price ?: 0.0 }
    val known = charges.count { it.price != null }
    if (known > 0) Note("本月已定价部分约 ¥${String.format(Locale.ROOT, "%.5f", total)} · ${charges.size - known} 条费用未知")
    else Note(if (charges.isEmpty()) "本月暂无请求" else "本月费用未知")
    Note("最近 30 次调用，未取得服务商用量时保留估算值。")
    charges.takeLast(30).reversed().forEach { row ->
        val price = row.price?.let { String.format(Locale.ROOT, "约 ¥%.5f", it) } ?: "费用未知"
        val kind = when {
            row.provisional -> "已预留"
            row.interrupted -> "中断估算"
            row.estimated -> "估算"
            else -> "已计量"
        }
        Text("${format.format(Instant.ofEpochMilli(row.created))}   ${row.lane.label} · ${catalog.find(row.model)?.second?.modelId ?: "已移除"}")
        Note("$kind · ${row.prompt} 入 / ${row.reply} 出 / ${row.cached} 命中 / ${row.written} 写入 · $price · ${row.elapsedMs} ms")
        val source = if (row.taskId.isNotBlank()) "任务 ${row.taskId.take(8)}" else "文稿 ${row.documentId.take(8)}"
        Note("$source · 请求 ${row.requestId.take(8)} · 第 ${row.attempt} 次 · 预估 ${row.expectedInput} 入 / 预留 ${row.reservedOutput} 出")
    }
}
