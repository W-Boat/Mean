package io.github.mangi.eta.mean.shell

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.mangi.eta.mean.engine.MeanSettings
import io.github.mangi.eta.mean.engine.PermissionGroup
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal fun Desk.offerNotification() {
    if (app.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() == true || options.notificationAsked) return
    notice("提醒已保存 · 设置通知") { openPage(Page.SETUP) }
}

internal data class SettingsModel(val summary: String, val failed: Boolean = false, val retry: () -> Unit = {})

@Composable
internal fun rememberSettingsModel(desk: Desk, offline: Boolean): SettingsModel {
    var refresh by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(desk) { refresh++; onPauseOrDispose { } }
    val state by produceState(SettingsModel("正在读取…"), desk, refresh, offline) {
        if (offline || refresh == 0) return@produceState
        value = SettingsModel("正在读取…")
        val status = try { withTimeoutOrNull(8_000L) { desk.engine.setupStatus() } }
        catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { null }
        value = when {
            status == null -> SettingsModel("读取失败", failed = true) { refresh++ }
            status.offline -> SettingsModel("完全离线")
            !status.ready -> SettingsModel("未连接")
            else -> SettingsModel(status.model)
        }
    }
    return if (offline) SettingsModel("完全离线") else state
}

/** Consent is scoped to the action in front of the author and never survives recreation. */
@Composable
internal fun SettingsConfirmation(title: String, detail: String, confirm: String, cancel: () -> Unit, accept: () -> Unit) {
    Dialog(onDismissRequest = cancel) {
        Column(Modifier.fillMaxWidth().background(Ink.current.paper, RoundedCornerShape(24.dp)).verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Label(title, size = 18, strong = true)
            Label(detail, size = 15)
            LeafButton(confirm, Modifier.fillMaxWidth(), click = accept)
            LeafButton("取消", Modifier.fillMaxWidth(), soft = true, click = cancel)
        }
    }
}

@Composable
internal fun NetworkPreferences(desk: Desk, offline: Boolean) {
    val prefs = desk.options
    var confirm by remember(offline, prefs.quiet, prefs.automaticSend) { mutableStateOf(false) }
    LeafSwitch("完全离线", offline, "暂停联网回答、研究、联网任务和电脑连接。本地提醒照常。", change = desk::offline)
    if ((offline || prefs.quiet) && !prefs.automaticSend) {
        SettingsHint("自动发送已关闭。恢复联网和陪伴后可开启。")
        return
    }
    LeafSwitch("允许自动发送", prefs.automaticSend,
        detail = when {
            offline || prefs.quiet -> "当前已暂停，可在这里撤销授权。"
            else -> "允许把问题和授权范围内的上下文发给模型，可能产生费用。"
        },
        change = { allow ->
            if (allow) confirm = true else desk.configure(desk.options.copy(automaticSend = false))
        })
    if (confirm) SettingsConfirmation("允许自动发送？",
        "停笔后，伙伴判断你需要回应时，可以把问题和允许引用的上下文发给所选模型。服务商可能按用量收费。授权持续到你关闭此开关。只想问一次，可取消后在回答卡主动提问。",
        "允许自动发送", { confirm = false }) {
        confirm = false
        if (!desk.engine.offline.value && !desk.options.quiet) desk.configure(desk.options.copy(automaticSend = true))
    }
}

@Composable
private fun ToolAccess(desk: Desk, offline: Boolean, notification: @Composable () -> Unit) {
    val scope = rememberCoroutineScope()
    var permissions by remember { mutableStateOf<Set<PermissionGroup>?>(null) }
    var depth by remember { mutableIntStateOf(0) }
    var refresh by remember { mutableIntStateOf(0) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var request by remember(offline) { mutableStateOf<PermissionGroup?>(null) }
    LifecycleResumeEffect(desk) { refresh++; onPauseOrDispose { request = null } }
    // The page only retains the flags it renders. Keys, models and pending grants are never saved.
    suspend fun load(group: PermissionGroup? = null, allow: Boolean = false) {
        error = ""
        try {
            val flags = withContext(Dispatchers.IO) {
                val value = if (group == null) MeanSettings.read(desk.engine.vault) else {
                    MeanSettings.change(desk.engine.vault) { current ->
                        if (allow && desk.engine.offline.value) current else current.copy(
                            permissions = if (allow) current.permissions + group else current.permissions - group)
                    }
                }
                value.permissions to value.searchDepth
            }
            permissions = flags.first
            depth = flags.second
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) {
            permissions = null
            error = if (group == null) "未能读取工具权限。" else "未能保存工具权限，请重新读取并核对。"
        }
    }
    LaunchedEffect(refresh) {
        if (refresh != 0 && !saving) {
            permissions = null
            load()
        }
    }
    fun change(group: PermissionGroup, grant: Boolean) {
        if (saving) return
        saving = true
        if (!grant) desk.engine.cancelAll()
        scope.launch {
            try { load(group, grant) } finally { saving = false }
        }
    }
    val tools = listOf(PermissionGroup.WEB to "联网检索", PermissionGroup.FILES to "本机文件", PermissionGroup.PHONE to "设备工具")
    LeafGroup {
        for ((group, title) in tools) {
            if (group == PermissionGroup.PHONE) notification()
            val checked = permissions?.contains(group) == true
            val note = when {
                permissions == null -> if (error.isEmpty()) "正在读取…" else "权限状态未知。"
                offline -> "完全离线，工具已暂停。"
                group == PermissionGroup.WEB -> if (depth == 0) "搜索深度为零，检索已暂停。" else "研究时最多检索或打开网页 $depth 次。"
                group == PermissionGroup.FILES -> "文件工具与手动选取附件分开授权。"
                else -> "允许申请设备操作和日程读写。"
            }
            LeafSwitch(title, checked, note, enabled = permissions != null && !saving && (!offline || checked)) { next ->
                if (next) request = group else change(group, false)
            }
        }
    }
    if (error.isNotBlank()) {
        SettingsHint(error)
        Action("重新读取权限", Modifier.fillMaxWidth(), chosen = true) { refresh++ }
    }
    request?.let { group ->
        val detail = when (group) {
            PermissionGroup.WEB -> "允许在获准的请求中搜索或打开网页。查询内容会发送给搜索服务。"
            PermissionGroup.FILES -> "允许在获准的请求中调用文件工具，列出、读取或修改可访问的文件。"
            else -> "允许在获准的请求中调用设备工具，包括应用、闹钟和日程。系统权限仍需单独授予。"
        }
        SettingsConfirmation("允许${group.label}？", detail + "此授权持续到你关闭开关。", "允许", { request = null }) {
            request = null
            if (!desk.engine.offline.value) change(group, true)
        }
    }
}

@Composable
internal fun Setup(desk: Desk, modelSettings: () -> Unit = { desk.openModelSettings() },
                   memory: () -> Unit = { desk.openPage(Page.PERSONALITY) },
                   back: () -> Unit = { desk.backToSource() }) {
    val context = LocalContext.current
    val prefs = desk.options
    val offline by desk.engine.offline.collectAsState()
    val model = rememberSettingsModel(desk, offline)
    val openNative = rememberEtaLauncher(desk)
    var unavailable by remember { mutableStateOf<Intent?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var notification by remember { mutableStateOf(false) }
    var exact by remember { mutableStateOf(false) }
    val mind by desk.mind.state.collectAsState()
    LifecycleResumeEffect(Unit) {
        refresh++
        onPauseOrDispose { }
    }
    LaunchedEffect(refresh, offline, desk.wantNotification, prefs.notificationAsked) {
        notification = context.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() == true
        exact = context.getSystemService(AlarmManager::class.java)?.canScheduleExactAlarms() == true
    }
    fun open(intent: Intent) {
        unavailable = if (runCatching { context.startActivity(intent) }.isSuccess) null else intent
    }
    Column(Modifier.fillMaxSize().testTag("mean_setup").background(settingsBackground())
        .verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
        SettingsHint("文稿在本机加密保存。写作无需连接模型或授予额外权限。")
        if (desk.page == Page.SETUP) Action("跳过设置，继续写作", Modifier.fillMaxWidth(), chosen = true) {
            desk.closePages()
        }
        ToolAccess(desk, offline) {
            LeafMenu("通知", "task", when { notification -> "已开启"; prefs.notificationAsked -> "去系统开启"; else -> "未开启" }) {
                if (desk.wantNotification) return@LeafMenu
                if (prefs.notificationAsked || context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
                    open(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
                } else {
                    desk.configure(desk.options.copy(notificationAsked = true))
                    desk.wantNotification = true
                }
            }
            if (notification) SettingRow("准时提醒", if (exact) "已开启" else "可选") {
                open(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}")))
            }
        }
        SettingsHint(when {
            !notification -> "允许通知后，手机会在任务到期时提醒你。拒绝后仍可在任务中查看。"
            !exact -> "未开启准时提醒时，系统可能延迟通知。"
            else -> "点提醒通知可调整声音和可见性。"
        })
        unavailable?.let { intent ->
            Label("未能打开此权限页。也可以在系统设置中找到 Mean，检查通知或闹钟权限。",
                Modifier.padding(horizontal = 16.dp).semantics { liveRegion = LiveRegionMode.Polite })
            Action("重试", Modifier.fillMaxWidth()) { open(intent) }
        }
        LeafGroup {
            LeafMenu("添加附件", "archive", "通过系统选择器添加资料，只读取选中的文件。") {
                desk.closePages()
                desk.show(PaperCard.READING.code, .94f)
            }
            LeafMenu("系统权限", "shield", "管理麦克风、日历与局域网等权限。") { openNative(EtaSection.PERMISSIONS) }
            if (!offline) {
                LeafMenu("网页工具", "line", "管理搜索服务。") { openNative(EtaSection.SEARCH) }
                LeafMenu("工具管理", detail = "查看可用工具和调用权限。") { openNative(EtaSection.TOOLS) }
            }
        }
        SettingsGroup("提问与回答") {
            SettingRow("模型与预算", model.summary, action = modelSettings)
            if (model.failed) {
                SettingsHint("无法读取模型配置。检查本机存储，或打开模型与预算核对密钥。")
                Action("重新读取模型", Modifier.fillMaxWidth(), click = model.retry)
            }
            SettingRow("我的伙伴", prefs.presenceName(mind.presence), action = memory)
            NetworkPreferences(desk, offline)
        }
        if (desk.page != Page.SETUP) Action("完成", Modifier.fillMaxWidth(), chosen = true, click = back)
    }
}
