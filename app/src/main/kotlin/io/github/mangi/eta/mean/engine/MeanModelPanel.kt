package io.github.mangi.eta.mean.engine

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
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
import io.github.mangi.eta.ui.components.ChoiceChip
import io.github.mangi.eta.ui.components.ModelPickerSheetContent
import io.github.mangi.eta.ui.components.SettingsTextField
import io.github.mangi.eta.ui.model.AgentModelPickerProjector
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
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
    Text(label, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceSecondary)
}

@Composable
private fun Action(label: String, active: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    Box(Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).clip(RoundedCornerShape(12.dp))
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(vertical = 8.dp, horizontal = 8.dp),
        contentAlignment = Alignment.Center) {
        Text(label, color = when {
            !enabled -> MiuixTheme.colorScheme.onSurfaceSecondary
            active -> MiuixTheme.colorScheme.primary
            else -> MiuixTheme.colorScheme.onSurface
        })
    }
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
                Text("允许这一次调用？")
                Note("${pending.title}\n以下参数将被执行，返回的文字会交给 ${pending.destination}。请核对地址、命令和文件范围。")
                Text(pending.arguments.replace(Regex("[\\u202A-\\u202E\\u2066-\\u2069]"), "�"))
                ModelActions {
                    Action("拒绝") { pending.decision.complete(false) }
                    Action("仅允许这次", active = true) { pending.decision.complete(true) }
                }
            }
        }
    }
}

private data class PanelData(val options: EngineOptions, val catalog: ModelCatalog, val charges: List<Charge>)

private suspend fun MeanEngine.panelData(edit: ((EngineOptions) -> EngineOptions)? = null): PanelData = withContext(Dispatchers.IO) {
    val options = if (edit != null) MeanSettings.change(vault, edit) else MeanSettings.read(vault)
    PanelData(options, availableModels(options), MeanLedger.read(vault).map { it.repriceIfUnknown(options.prices) })
}

private enum class Section { PICK, LENGTH, CONNECT, PERMISSIONS, PRICE, BUDGET, LEDGER }

@Composable
private fun Mark(checked: Boolean) {
    val tint = MiuixTheme.colorScheme.primary
    Box(Modifier.size(22.dp).drawBehind {
        if (checked) {
            val join = Offset(size.width * .40f, size.height * .73f)
            drawLine(tint, Offset(size.width * .16f, center.y), join, 2.dp.toPx(), StrokeCap.Round)
            drawLine(tint, join, Offset(size.width * .84f, size.height * .27f), 2.dp.toPx(), StrokeCap.Round)
        }
    })
}

@Composable
private fun ReplyMode(title: String, detail: String, selected: Boolean, enabled: Boolean, choose: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 74.dp).clip(RoundedCornerShape(10.dp))
        .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = choose)
        .padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, style = MiuixTheme.textStyles.body1.copy(fontSize = 16.sp, fontWeight = FontWeight.Medium))
            Text(detail, maxLines = 2, overflow = TextOverflow.Ellipsis,
                style = MiuixTheme.textStyles.footnote1.copy(fontSize = 13.sp, lineHeight = 20.sp),
                color = MiuixTheme.colorScheme.onSurfaceSecondary)
        }
        Mark(selected)
    }
}

@Composable
private fun SettingRow(label: String, summary: String, open: Boolean, controls: Boolean = false, onClick: () -> Unit) {
    val muted = MiuixTheme.colorScheme.onSurfaceSecondary
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(10.dp))
        .semantics { stateDescription = if (open) "已展开" else "已收起" }
        .clickable(role = Role.Button, onClick = onClick).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        val ink = if (open) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurface
        if (controls) Box(Modifier.size(22.dp).drawBehind {
            val weight = 1.5.dp.toPx()
            fun slider(x: Float, y: Float) {
                val r = 2.3.dp.toPx()
                drawLine(ink, Offset(2.dp.toPx(), y), Offset(x - r, y), weight, StrokeCap.Round)
                drawCircle(ink, r, Offset(x, y), style = Stroke(width = weight))
                drawLine(ink, Offset(x + r, y), Offset(size.width - 2.dp.toPx(), y), weight, StrokeCap.Round)
            }
            slider(size.width * .4f, size.height * .28f)
            slider(size.width * .66f, size.height * .72f)
        })
        if (summary.isEmpty()) {
            Text(label, Modifier.weight(1f), color = ink, style = MiuixTheme.textStyles.body1.copy(fontSize = 16.sp))
        } else if (summary.length > 12 || LocalDensity.current.fontScale > 1.25f) {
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
internal fun MeanModelPanel(engine: MeanEngine, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    val offline by engine.offline.collectAsState()
    var data by remember(engine) { mutableStateOf<PanelData?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var section by remember { mutableStateOf<Section?>(null) }
    var advanced by remember { mutableStateOf(false) }
    var lane by remember { mutableStateOf(Lane.PRIMARY) }
    fun reload(keep: Boolean = false, change: ((EngineOptions) -> EngineOptions)? = null) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                data = engine.panelData(change)
                if (!keep) section = null
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                error = (e as? MeanFailure)?.hint ?: "未能读写模型设置，请检查可用存储"
            } finally { busy = false }
        }
    }
    fun toggle(item: Section) {
        if (!busy) {
            error = null
            section = if (section == item) null else item
        }
    }
    LifecycleResumeEffect(engine) {
        reload(keep = true)
        onPauseOrDispose { }
    }
    Column(modifier.fillMaxWidth().padding(bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("选择模型", modifier = Modifier.padding(vertical = 8.dp).semantics { heading() },
            style = MiuixTheme.textStyles.body1.copy(fontSize = 21.sp, lineHeight = 30.sp, fontWeight = FontWeight.SemiBold))
        if (offline) Note("完全离线 · 仍可编辑连接")
        error?.let { Note(it) }
        val state = data
        if (state == null) {
            if (busy) Note("读取连接…") else Action("重新读取") { reload() }
            return@Column
        }
        val options = state.options
        val catalog = state.catalog
        val id = catalog.idFor(options, lane)
        val current = catalog.find(id)
        val everyday = catalog.find(catalog.idFor(options, Lane.PRIMARY))
        val research = catalog.find(catalog.idFor(options, Lane.RESEARCH))
        if (everyday != null) {
            Note("主动提问时默认使用")
            Column(Modifier.fillMaxWidth().selectableGroup()) {
                ReplyMode("日常模型", everyday.second.displayName.ifBlank { everyday.second.modelId },
                    !options.forceResearch, !busy) {
                    if (options.forceResearch) reload(keep = true) { it.copy(forceResearch = false) }
                }
                ReplyMode("深度思考", research?.second?.let { "较长的分析与推理 · ${it.displayName.ifBlank { it.modelId }}" }
                    ?: "请先在管理模型中选择深研连接", options.forceResearch, !busy && research != null) {
                    if (!options.forceResearch) reload(keep = true) { it.copy(forceResearch = true) }
                }
            }
        }
        if (everyday == null) {
            Note(if (catalog.providers.isEmpty()) "连接一个模型后，就可以一起写了。" else "先选一个可用的日常模型。")
        }
        val rule = MiuixTheme.colorScheme.onSurface.copy(alpha = .12f)
        Box(Modifier.fillMaxWidth().heightIn(min = 1.dp).background(rule))
        SettingRow("输出长度", options.lengths.label, section == Section.LENGTH) { toggle(Section.LENGTH) }
        if (section == Section.LENGTH) {
            LengthEditor(options.lengths, busy) { lengths -> reload { it.copy(lengths = lengths) } }
        }
        SettingRow("管理模型与用量", "", advanced, controls = true) {
            if (!busy) {
                advanced = !advanced
                lane = Lane.PRIMARY
                section = null
                error = null
            }
        }
        if (!advanced && everyday != null) return@Column
        if (advanced) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Lane.entries.forEach { mode ->
                ChoiceChip(mode.label, mode == lane, onClick = { lane = mode; section = null; error = null }, enabled = !busy)
            }
        }
        val title = current?.let { (provider, model) ->
            "${model.displayName.ifBlank { model.modelId }}   ·   ${provider.name}"
        } ?: "选择连接"
        if (catalog.providers.isEmpty()) {
            SettingRow("添加模型", "使用 API 密钥", section == Section.CONNECT) { toggle(Section.CONNECT) }
        } else {
            SettingRow(if (advanced) lane.label else "当前模型", title, section == Section.PICK) { toggle(Section.PICK) }
            if (advanced) Action("添加模型", section == Section.CONNECT) { toggle(Section.CONNECT) }
        }
        if (section == Section.PICK && catalog.providers.isNotEmpty()) {
            val picker = remember(catalog, id) { AgentModelPickerProjector.project(catalog.providers, current?.first?.id, id) }
            key(lane) {
                ModelPickerSheetContent(picker, id, null) { selection ->
                    if (selection != null) reload { it.copy(routes = it.routes + (lane to selection)) }
                }
            }
        }
        if (lane != Lane.PRIMARY) {
            if (options.routes[lane] != null) Action("改为跟随日常模型") { reload { it.copy(routes = it.routes - lane) } }
            else Note("跟随日常模型 · 可以为${lane.label}单独选择服务")
        }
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
        if (!advanced) return@Column
        val today = LocalDate.now().toString()
        val tokens = remember(state.charges, today) { state.charges.filter { it.date == today }.sumOf { it.prompt + it.reply } }
        SettingRow("今日用量", "$tokens tokens", section == Section.LEDGER) {
            toggle(Section.LEDGER)
            if (section == Section.LEDGER) reload(keep = true)
        }
        if (section == Section.LEDGER) {
            UsageHistory(catalog, state.charges)
            Action("刷新", enabled = !busy) { reload(keep = true) }
        }
        if (current != null) {
            val config = remember(current) { catalog.config(id) }
            Note("${config.baseUrl.toHttpUrlOrNull()?.host.orEmpty()} · 窗口 ${config.knownContextWindow?.toString() ?: "未知"}")
            val efforts = config.reasoningCapabilities?.selectableEfforts.orEmpty()
            if (efforts.isNotEmpty()) {
                Note("推理强度 · 所有连接共享偏好，快答优先低延迟")
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val selected = config.reasoningCapabilities?.normalize(ReasoningEffort.fromWireValue(options.effort) ?: ReasoningEffort.DEFAULT)
                    efforts.forEach { effort ->
                        ChoiceChip(effort.displayName, selected == effort, onClick = {
                            reload { it.copy(effort = effort.wireValue) }
                        }, enabled = !busy)
                    }
                }
            } else Note("此连接没有可调节的推理档位")
        }
        if (id != null && current != null) {
            val tariff = options.prices[id]
            Action(if (tariff == null) "设置本模型单价" else "本模型单价 · ¥${tariff.input} 入 / ¥${tariff.output} 出", section == Section.PRICE) { toggle(Section.PRICE) }
            if (section == Section.PRICE) key(id) {
                PriceEditor(tariff, busy) { rate ->
                    reload { it.copy(prices = if (rate == null) it.prices - id else it.prices + (id to rate)) }
                }
            }
            if (options.privateModels.any { it.id == id }) key(id) {
                var confirm by remember { mutableStateOf(false) }
                if (!confirm) Action("移除此连接") { confirm = true }
                else {
                    Note("将同时删除本机保存的密钥。关联的定时任务需要重新授权。")
                    ModelActions {
                        Action("取消") { confirm = false }
                        Action("确认移除", enabled = !busy) {
                            engine.cancelAll()
                            reload { it.removeModel(id) }
                        }
                    }
                }
            }
        }
        SettingRow("工具权限与搜索深度", "", section == Section.PERMISSIONS) { toggle(Section.PERMISSIONS) }
        if (section == Section.PERMISSIONS) {
            Note("仅在明确授权的 Agent 请求中提供工具。每次调用再次核对参数。定时检索只发送安排时授权的固定关键词。")
            PermissionGroup.entries.forEach { item ->
                val allowed = item in options.permissions
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .toggleable(allowed, enabled = !busy, role = Role.Checkbox) { next ->
                        if (!next) engine.cancelAll()
                        reload(keep = true) { it.copy(permissions = if (next) it.permissions + item else it.permissions - item) }
                    }, verticalAlignment = Alignment.CenterVertically) {
                    Text(item.label, Modifier.weight(1f))
                    Mark(allowed)
                }
            }
            Note("每次研究最多检索或打开网页的次数")
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(0, 1, 2, 4, 6).forEach { depth ->
                    ChoiceChip(if (depth == 0) "关" else depth.toString(), options.searchDepth == depth,
                        onClick = { reload(keep = true) { it.copy(searchDepth = depth) } }, enabled = !busy)
                }
            }
        }
        TaskBudgetChoices(options, busy) { selection -> reload { it.copy(taskBudget = selection.taskBudget) } }
        SettingRow("参考资料与支出上限", "", section == Section.BUDGET) { toggle(Section.BUDGET) }
        if (section == Section.BUDGET) {
            BudgetEditor(options, busy) { limits, amount -> reload { it.copy(limits = limits, contextBudget = amount) } }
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
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            LengthMode.entries.forEach { mode ->
                ChoiceChip(mode.title, mode == selected, onClick = { modes[index] = mode; invalid = false }, enabled = !busy)
            }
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
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Wire.entries.forEach { item ->
            ChoiceChip(item.label, wire == item, onClick = { wire = item }, enabled = !busy)
        }
    }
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
