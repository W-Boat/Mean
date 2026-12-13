package io.github.mangi.eta.mean.engine

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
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
import io.github.mangi.eta.mean.shell.Chevron
import io.github.mangi.eta.mean.shell.Ink
import io.github.mangi.eta.mean.shell.PaperLink
import io.github.mangi.eta.mean.shell.PaperSection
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
                Text(pending.arguments.visibleArgument())
                Note("拒绝或 90 秒内未确认，本轮将停止调用工具。")
                ModelActions {
                    Action("拒绝") { pending.decision.complete(false) }
                    Action("仅允许这次", active = true) { pending.decision.complete(true) }
                }
            }
        }
    }
}

private val invisibleDirection = Regex("[\\u202A-\\u202E\\u2066-\\u2069]")
private fun String.visibleArgument() = replace(invisibleDirection, "�")

internal data class ModelPanelData(val options: EngineOptions, val catalog: ModelCatalog, val charges: List<Charge>) {
    override fun toString() = "ModelPanelData(${catalog.providers.size} providers, ${charges.size} records)"
}

/** A read-only snapshot allows rendering the real page without touching the user's encrypted settings. */
internal val LocalModelPanelData = staticCompositionLocalOf<ModelPanelData?> { null }

private suspend fun MeanEngine.panelData(ledger: Boolean, edit: ((EngineOptions) -> EngineOptions)?): ModelPanelData = withContext(Dispatchers.IO) {
    val options = if (edit != null) MeanSettings.change(vault, edit) else MeanSettings.read(vault)
    val charges = if (ledger) MeanLedger.read(vault).map { it.repriceIfUnknown(options.prices) } else emptyList()
    ModelPanelData(options, availableModels(options), charges)
}

private enum class Section { PICK, LENGTH, CONNECT, PERMISSIONS, PRICE, BUDGET, LEDGER, TASK, EFFORT, REMOVE }

@Composable
private fun Mark(checked: Boolean) {
    val tint = Ink.current.accent
    Box(Modifier.size(22.dp).drawBehind {
        if (checked) {
            val join = Offset(size.width * .40f, size.height * .73f)
            drawLine(tint, Offset(size.width * .16f, center.y), join, 2.dp.toPx(), StrokeCap.Round)
            drawLine(tint, join, Offset(size.width * .84f, size.height * .27f), 2.dp.toPx(), StrokeCap.Round)
        }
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
        val ink = Ink.current.accent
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
        Box(Modifier.size(16.dp).drawBehind {
            val d = 4.dp.toPx()
            val tip = if (open) center + Offset(0f, d / 2) else center + Offset(d / 2, 0f)
            val from = if (open) center + Offset(-d, -d / 2) else center + Offset(-d / 2, -d)
            val to = if (open) center + Offset(d, -d / 2) else center + Offset(-d / 2, d)
            drawLine(muted, from, tip, 1.4.dp.toPx(), StrokeCap.Round)
            drawLine(muted, tip, to, 1.4.dp.toPx(), StrokeCap.Round)
        })
    }
}

/** The parent owns vertical scrolling. Only the bounded Eta picker has its own list. */
@Composable
internal fun MeanModelPanel(
    engine: MeanEngine,
    modifier: Modifier = Modifier,
    active: Boolean = true,
    onManage: (() -> Unit)? = null,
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
    fun reload(keep: Boolean = false, change: ((EngineOptions) -> EngineOptions)? = null): Job? {
        if (operation != null || !active || snapshot != null) return null
        error = null
        val ledger = keep && section == Section.LEDGER
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val loaded = engine.panelData(ledger, change)
                if (operation !== coroutineContext[Job]) return@launch
                data = loaded
                if (!keep) section = null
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
        BackHandler(section != null && section != Section.PICK) { section = null; error = null }
    }
    Column(modifier.fillMaxWidth().padding(bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (!active && data == null) {
            Text("模型与服务", modifier = Modifier.padding(vertical = 16.dp))
            return@Column
        }
        if (offline) Note("完全离线，联网回答已暂停。仍可调整模型设置。")
        error?.let {
            Note(it)
            if (data != null) Action("重新读取", enabled = !busy) { reload(keep = true) }
        }
        val state = data
        if (state == null) {
            if (busy || error == null) Note("正在读取模型…") else Action("重新读取") { reload() }
            if (onManage != null) PaperLink("管理模型与用量", go = onManage)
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
        if (onManage != null) {
            Text(modelName ?: if (selectable) "尚未选择${lane.label}模型" else "尚未连接模型",
                modifier = Modifier.padding(vertical = 8.dp).semantics { heading() },
                style = MiuixTheme.textStyles.body1.copy(fontSize = 21.sp, lineHeight = 30.sp, fontWeight = FontWeight.SemiBold))
            Note(when {
                !selectable -> "添加服务商和密钥后即可提问。现在仍可写作。"
                current == null -> "原连接不可用，请重新选择。"
                config == null -> "配置无法读取，请检查服务地址和密钥。"
                else -> "${current.first.name} · ${lane.label} · 已配置" + if (config.supportsImageInput) " · 可读图" else " · 仅文字"
            })
            if (!selectable) {
                PaperLink("管理模型与用量", "添加模型", go = onManage)
                return@Column
            }
        }
        if (onManage != null && primary != null) {
            Row(Modifier.fillMaxWidth().selectableGroup().background(Ink.current.field, RoundedCornerShape(15.dp))
                .padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf(false, true).forEach { deep ->
                    val selected = deep == options.forceResearch
                    Box(Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
                        .background(if (selected) Ink.current.accent else Color.Transparent)
                        .selectable(selected, enabled = active && !busy, role = Role.RadioButton) {
                            if (!selected) {
                                if (deep && catalog.find(catalog.idFor(options, Lane.RESEARCH)) == null) {
                                    route = Lane.RESEARCH
                                    toggle(Section.PICK)
                                } else reload { it.copy(forceResearch = deep) }
                            }
                        }.padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                        Text(if (deep) "深度思考" else "日常", fontSize = 15.sp, fontWeight = FontWeight.Medium,
                            color = if (selected) MiuixTheme.colorScheme.onPrimary else Ink.current.muted)
                    }
                }
            }
        } else if (onManage == null) {
            Text("按用途选模型", modifier = Modifier.padding(vertical = 6.dp).semantics { heading() },
                fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Options(Lane.entries, route, !busy, Lane::label) { route = it; section = null; error = null }
        }
        if (selectable) {
            val follow = lane != Lane.PRIMARY && options.routes[lane] == null
            Row(Modifier.fillMaxWidth().heightIn(min = 58.dp).clip(RoundedCornerShape(12.dp))
                .clickable(enabled = active && !busy, role = Role.Button, onClickLabel = "选择${lane.label}模型") {
                    route = lane
                    toggle(Section.PICK)
                }
                .padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(if (onManage != null && modelName != null) "更换${lane.label}模型" else modelName ?: "选择${lane.label}模型", maxLines = 2, overflow = TextOverflow.Ellipsis,
                        color = Ink.current.accent, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                    if (current != null && onManage == null) Text((if (follow) "跟随日常模型  " else "") + current.first.name,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, color = Ink.current.muted, fontSize = 13.sp)
                }
                Chevron()
            }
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
        } else Note("未找到已启用的模型。请添加连接，或在服务商设置中启用已有模型。")
        Box(Modifier.fillMaxWidth().heightIn(min = 1.dp).background(Ink.current.line))
        SettingRow("回答长度", options.lengths.label, section == Section.LENGTH) { toggle(Section.LENGTH) }
        if (section == Section.LENGTH) {
            LengthEditor(options.lengths, busy || !active) { lengths -> reload { it.copy(lengths = lengths) } }
        }
        if (onManage != null) {
            PaperLink("管理模型与用量", "密钥、用途与权限") { if (active && !busy) onManage() }
            return@Column
        }
        if (lane != Lane.PRIMARY && options.routes[lane] != null) {
            Action("改为跟随日常模型", enabled = !busy && primary != null) { reload { it.copy(routes = it.routes - lane) } }
        }
        SettingRow("添加模型", "使用 API 密钥", section == Section.CONNECT) { toggle(Section.CONNECT) }
        if (section == Section.CONNECT) {
            ConnectionForm(busy) { model ->
                reload { old ->
                    model.provider()
                    val assignments = if (old.routes[Lane.PRIMARY] == null && catalog.find(catalog.defaultId) == null) {
                        old.routes + (Lane.PRIMARY to model.id)
                    } else old.routes
                    old.copy(privateModels = old.privateModels + model, routes = assignments + (lane to model.id))
                }
            }
        }
        if (id != null && current != null) {
            if (config == null) Note("连接配置不可用，请检查服务地址和密钥。")
            else Note("${config.baseUrl.toHttpUrlOrNull()?.host.orEmpty()} · 窗口 ${config.knownContextWindow?.toString() ?: "未知"} · " +
                if (config.supportsImageInput) "可读图" else "仅文字，可用本机识别的文字提问")
            val efforts = config?.reasoningCapabilities?.selectableEfforts.orEmpty()
            if (efforts.isNotEmpty()) {
                val selected = config?.reasoningCapabilities?.normalize(ReasoningEffort.fromWireValue(options.effort) ?: ReasoningEffort.DEFAULT)
                SettingRow("推理强度", selected?.displayName.orEmpty(), section == Section.EFFORT) { toggle(Section.EFFORT) }
                if (section == Section.EFFORT) {
                    Note("所有连接共享偏好，快答优先低延迟。")
                    Options(efforts, selected, !busy, ReasoningEffort::displayName) { effort -> reload { it.copy(effort = effort.wireValue) } }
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
        PaperSection("用量与支出")
        SettingRow("使用记录", "本月", section == Section.LEDGER) {
            toggle(Section.LEDGER)
            if (section == Section.LEDGER) reload(keep = true)
        }
        if (section == Section.LEDGER) {
            if (busy) Note("正在读取用量…") else if (error == null) UsageHistory(catalog, state.charges)
            Action("刷新", enabled = !busy) { reload(keep = true) }
        }
        SettingRow("参考资料与支出上限", "", section == Section.BUDGET) { toggle(Section.BUDGET) }
        if (section == Section.BUDGET) {
            BudgetEditor(options, busy) { limits, amount -> reload { it.copy(limits = limits, contextBudget = amount) } }
        }
        PaperSection("任务与工具")
        SettingRow("任务额度", options.taskBudget.title, section == Section.TASK) { toggle(Section.TASK) }
        if (section == Section.TASK) {
            TaskBudgetChoices(options, busy) { selection -> reload { it.copy(taskBudget = selection.taskBudget) } }
        }
        SettingRow("工具权限与搜索深度", "", section == Section.PERMISSIONS) { toggle(Section.PERMISSIONS) }
        if (section == Section.PERMISSIONS) {
            Note("仅在明确授权的 Agent 请求中提供工具。每次调用再次核对参数。定时检索只发送安排时授权的固定关键词。")
            PermissionGroup.entries.forEach { item ->
                val allowed = item in options.permissions
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .toggleable(allowed, enabled = !busy, role = Role.Checkbox) { next ->
                        if (!next && snapshot == null) engine.cancelAll()
                        reload(keep = true) { it.copy(permissions = if (next) it.permissions + item else it.permissions - item) }
                    }, verticalAlignment = Alignment.CenterVertically) {
                    Text(item.label, Modifier.weight(1f))
                    Mark(allowed)
                }
            }
            Note("每次研究最多检索或打开网页的次数")
            Options(listOf(0, 1, 2, 4, 6), options.searchDepth, !busy, { if (it == 0) "关" else it.toString() }) { depth ->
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
    SettingsTextField("HTTPS 基础地址", url) { url = it }
    SettingsTextField("模型 ID", name) { name = it }
    SettingsTextField("API Key", secret, secret = true) { secret = it }
    SettingsTextField("上下文窗口，可留空", window) { window = it }
    Action("保存并选择", active = true, enabled = !busy) {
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
