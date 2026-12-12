package io.github.mangi.eta.mean.shell

import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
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

@Composable
internal fun NativeTasks(desk: Desk) {
    val context = LocalContext.current
    val offline by desk.engine.offline.collectAsState()
    if (offline) return
    Action("完整任务工作台  ↗", chosen = true) {
        if (!desk.engine.offline.value) {
            desk.editor.hideKeyboard()
            desk.flush()
            // Enter Eta's ordinary Home route. Never pass a draft, selection, permission or credential.
            context.startActivity(Intent(context, MainActivity::class.java))
        }
    }
    Label("长任务、子代理和工作区沿用 Eta 原生会话与权限。不会自动附带文稿，费用单独管理。", size = 13, color = Ink.current.muted)
}

@Composable
internal fun EtaPreferences(desk: Desk) {
    val context = LocalContext.current
    val offline by desk.engine.offline.collectAsState()
    var expanded by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    fun open(target: EtaSection?) {
        if (desk.engine.offline.value && target != EtaSection.PERMISSIONS) return
        desk.editor.hideKeyboard()
        context.startActivity(Intent(context, MainActivity::class.java).setAction(MainActivity.ACTION_SETTINGS)
            .putExtra(MainActivity.EXTRA_SETTINGS_SECTION, target?.name))
    }
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(role = Role.Button) { expanded = !expanded }
        .padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Label("Eta 原生设置", Modifier.weight(1f), strong = expanded)
        Label(if (expanded) "收起" else "22 项  ›", size = 13, color = Ink.current.muted)
    }
    if (!expanded) return
    if (offline) {
        Label("完全离线时可管理系统权限。恢复联网后可进入其他原生设置。", color = Ink.current.muted, size = 13)
        Action("权限管理") { open(EtaSection.PERMISSIONS) }
        return
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Entry(query, "查找原生设置", Modifier.fillMaxWidth()) { query = it.take(60) }
        val groups = remember(query) { EtaSection.entries.filter {
            "${it.group} ${it.title} ${it.search} ${it.name}".contains(query.trim(), ignoreCase = true)
        }.groupBy { it.group } }
        if (groups.isEmpty()) Label("没有匹配项", color = Ink.current.muted)
        for ((name, entries) in groups) {
            var show by remember(name) { mutableStateOf(false) }
            key(name) {
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) { show = !show },
                    verticalAlignment = Alignment.CenterVertically) {
                    Label(name, Modifier.weight(1f), strong = true)
                    if (query.isBlank()) Label(if (show) "−" else "+", color = Ink.current.muted)
                }
                if (show || query.isNotBlank()) for (entry in entries) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) { open(entry) }
                        .padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Label(entry.title, Modifier.weight(1f))
                        Label("›", color = Ink.current.muted)
                    }
                }
            }
        }
        Action("完整原生设置  ›", chosen = true) { open(null) }
        Label("服务商与 Mean 共用。纸面外观、文稿备份、记忆和约定仍在 Mean 中单独管理。", size = 13, color = Ink.current.muted)
        NativeTasks(desk)
    }
}
