package io.github.mangi.eta.mean.shell

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.mangi.eta.mean.engine.TaskBudget
import io.github.mangi.eta.ui.MainActivity
import io.github.mangi.eta.ui.navigation.AppRoute

internal enum class EtaSection(val group: String, val title: String, val search: String, val route: AppRoute) {
    PROVIDER("模型与能力", "服务商与模型", "API 密钥 连接 订阅", AppRoute.ModelProviders),
    TOOLS("模型与能力", "工具管理", "授权 调用", AppRoute.Tools),
    SEARCH("模型与能力", "网页工具", "搜索 联网 浏览器", AppRoute.WebToolsSettings),
    IMAGES("模型与能力", "图像生成", "生图 绘画", AppRoute.ImageGenSettings),
    SKILLS("模型与能力", "技能库", "Skills", AppRoute.Skills),
    AGENTS("模型与能力", "子代理", "Agent 协作", AppRoute.Subagents),
    APPEARANCE("界面与语音", "原生界面外观", "主题 颜色 字体 手势", AppRoute.AppearanceSettings),
    VOICE("界面与语音", "语音设置", "朗读 声音", AppRoute.SpeechSettings),
    RECOGNITION("界面与语音", "语音识别", "听写 转录 STT", AppRoute.SpeechRecognition),
    SYNTHESIS("界面与语音", "语音合成", "TTS 朗读", AppRoute.SpeechSynthesis),
    OVERLAY("界面与语音", "悬浮助手", "浮窗", AppRoute.AssistantOverlaySettings),
    TITLES("原生会话与数据", "会话标题", "总结 命名", AppRoute.ConversationTitleSettings),
    PERSONAS("原生会话与数据", "角色库", "角色扮演", AppRoute.Characters),
    MEMORY("原生会话与数据", "会话记忆", "偏好", AppRoute.Memory),
    JOBS("原生会话与数据", "定时任务", "自动化", AppRoute.ScheduledTasks),
    BACKUP("原生会话与数据", "数据备份", "导入 恢复", AppRoute.DataBackup),
    PERMISSIONS("权限与扩展", "权限管理", "通知 日历 麦克风 局域网 文件", AppRoute.Permissions),
    SYSTEM("权限与扩展", "系统增强", "系统服务", AppRoute.SystemEnhance),
    MCP("权限与扩展", "MCP 服务器", "工具 客户端", AppRoute.McpServers),
    HOST("权限与扩展", "MCP 服务端", "主机", AppRoute.McpServerHost),
    LINUX("权限与扩展", "Linux 环境", "终端", AppRoute.LinuxEnvironment),
    FOLDERS("权限与扩展", "共享文件夹", "目录", AppRoute.SharedFolders),
}

internal fun etaDestination(name: String?): AppRoute = EtaSection.entries.find { it.name == name }?.route ?: AppRoute.Settings

internal fun EtaSection.matches(term: String) = "$group $title $search $name".contains(term.trim(), ignoreCase = true)

@Composable
internal fun rememberEtaLauncher(desk: Desk): (EtaSection?) -> Unit {
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    return remember(context, desk, focus) {
        { section: EtaSection? ->
            if (!desk.engine.offline.value || section == EtaSection.PERMISSIONS) {
                focus.clearFocus()
                desk.editor.hideKeyboard()
                val intent = Intent(context, MainActivity::class.java).setAction(MainActivity.ACTION_SETTINGS)
                    .putExtra(MainActivity.EXTRA_SETTINGS_SECTION, section?.name)
                runCatching { context.startActivity(intent) }.onFailure { desk.notice("无法打开原生设置，请再点一次") }
            } else desk.notice("完全离线时只能管理系统权限")
            Unit
        }
    }
}

@Composable
internal fun NativeTasks(desk: Desk) {
    val offline by desk.engine.offline.collectAsState()
    var open by remember(desk) { mutableStateOf(false) }
    LeafMenu("完整任务工作台", "layers", if (offline) "离线可预览执行计划" else "工作区与子任务，不附带当前文稿") {
        desk.editor.hideKeyboard()
        open = true
    }
    if (open) Dialog(onDismissRequest = { open = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        WorkbenchPreview(desk, offline) { open = false }
    }
}

/** A local sketch only. Keep both the task and the plan out of the saved state and launch intent. */
@Composable
private fun WorkbenchPreview(desk: Desk, offline: Boolean, close: () -> Unit) {
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val colors = Ink.current
    var draft by remember { mutableStateOf("") }
    var budget by remember { mutableStateOf(TaskBudget.SHORT) }
    var preview by remember(draft, budget) { mutableStateOf(false) }
    var error by remember(draft, budget, offline) { mutableStateOf("") }
    Column(Modifier.widthIn(max = 580.dp).fillMaxWidth().padding(16.dp).clip(RoundedCornerShape(26.dp))
        .background(colors.paper).testTag("mean_workbench").padding(horizontal = 20.dp, vertical = 12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Label("任务工作台", Modifier.weight(1f).semantics { heading() }, size = 19, strong = true)
            Action("关闭", click = close)
        }
        Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Label("独立工作区", Modifier.weight(1f), size = 17, strong = true)
                Label("本机预览", Modifier.background(colors.mist, CircleShape).padding(horizontal = 10.dp, vertical = 5.dp),
                    color = colors.blue, size = 13)
            }
            Entry(draft, "写一件想交给伙伴的事", Modifier.fillMaxWidth().heightIn(min = 96.dp)) { draft = it }
            Label("时间预算", size = 14, color = colors.muted)
            SettingsSegments(TaskBudget.entries.map { "${it.minutes} 分钟" }, budget.ordinal) { budget = TaskBudget.entries[it] }
            LeafButton("预览执行计划", Modifier.fillMaxWidth()) {
                focus.clearFocus()
                preview = draft.isNotBlank()
                error = if (preview) "" else "先写下工作内容。"
            }
            if (error.isNotBlank()) Label(error, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = colors.red)
            if (preview) {
                Column(Modifier.fillMaxWidth().testTag("mean_workbench_plan").semantics { liveRegion = LiveRegionMode.Polite }) {
                    WorkStep("主任务", "${budget.minutes} 分钟 · ${draft.trim()}")
                    WorkStep("资料子任务", "尚未授权")
                    WorkStep("校对与回顾", "等待结果", last = true)
                }
            }
            Label("这里只预览，不执行任务。打开独立工作台时不会带入任务、预算、文稿或授权。用量和费用由工作台单独管理。",
                size = 14, color = colors.muted)
            if (offline) Label("完全离线已开启，恢复联网后可打开工作台。", size = 14, color = colors.muted)
            LeafButton("打开独立工作台", Modifier.fillMaxWidth().padding(bottom = 8.dp), soft = true, enabled = !offline) {
                if (desk.engine.offline.value) return@LeafButton
                focus.clearFocus()
                desk.flush()
                runCatching { context.startActivity(Intent(context, MainActivity::class.java)) }
                    .onSuccess { close() }
                    .onFailure { error = "无法打开工作台，请再点一次。" }
            }
        }
    }
}

@Composable
private fun WorkStep(title: String, detail: String, last: Boolean = false) {
    val colors = Ink.current
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.padding(top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.size(8.dp).background(colors.blue, CircleShape))
            if (!last) Spacer(Modifier.width(1.dp).fillMaxHeight().background(colors.stroke))
        }
        Column(Modifier.weight(1f).padding(bottom = if (last) 0.dp else 14.dp)) {
            Label(title, size = 16, strong = true)
            Label(detail, size = 14, color = colors.muted)
        }
    }
}

@Composable
internal fun EtaPreferences(desk: Desk) {
    val offline by desk.engine.offline.collectAsState()
    val open = rememberEtaLauncher(desk)
    var query by rememberSaveable { mutableStateOf("") }
    SettingsGroup("Eta 原生设置") {
        if (offline) SettingRow("权限管理") { open(EtaSection.PERMISSIONS) }
        else SettingRow("完整原生设置", "${EtaSection.entries.size} 项") { open(null) }
        NativeTasks(desk)
    }
    if (offline) {
        SettingsHint("离线时可管理权限、预览执行计划。恢复联网后可进入完整原生设置和独立工作台。")
        return
    }
    SettingsHint("服务商与 Mean 共用。纸张、文稿备份、记忆与约定在 Mean 中单独管理。")
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Entry(query, "查找原生设置", Modifier.weight(1f)) { query = it.substringBefore('\n').take(60) }
        if (query.isNotEmpty()) Action("清空") { query = "" }
    }
    val groups = remember(query) { EtaSection.entries.filter { it.matches(query) }.groupBy { it.group } }
    if (groups.isEmpty()) SettingsHint("没有匹配项，试试「语音」或「工具」。")
    for ((name, entries) in groups) {
        SettingsGroup(name) {
            for (entry in entries) SettingRow(entry.title) { open(entry) }
        }
    }
}
