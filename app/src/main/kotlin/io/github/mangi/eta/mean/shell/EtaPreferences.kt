package io.github.mangi.eta.mean.shell

import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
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
    val context = LocalContext.current
    val offline by desk.engine.offline.collectAsState()
    if (offline) return
    SettingRow("完整任务工作台", "Eta") {
        if (!desk.engine.offline.value) {
            desk.editor.hideKeyboard()
            desk.flush()
            // Enter Eta's ordinary Home route. Never pass a draft, selection, permission or credential.
            runCatching { context.startActivity(Intent(context, MainActivity::class.java)) }
                .onFailure { desk.notice("无法打开工作台，请再点一次") }
        }
    }
    SettingsHint("工作台使用独立会话和权限，不会附带当前文稿。用量和费用在工作台单独管理。")
}

@Composable
internal fun EtaPreferences(desk: Desk) {
    val offline by desk.engine.offline.collectAsState()
    val open = rememberEtaLauncher(desk)
    var query by rememberSaveable { mutableStateOf("") }
    if (offline) {
        SettingsGroup("Eta 原生设置") {
            SettingRow("权限管理") { open(EtaSection.PERMISSIONS) }
        }
        SettingsHint("完全离线时可管理权限。恢复联网后可进入完整原生设置和任务工作台。")
        return
    }
    SettingsGroup("Eta 原生设置") {
        SettingRow("完整原生设置", "${EtaSection.entries.size} 项") { open(null) }
        NativeTasks(desk)
    }
    SettingsHint("服务商与 Mean 共用。纸张、文稿备份、记忆与约定在 Mean 中单独管理。")
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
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
