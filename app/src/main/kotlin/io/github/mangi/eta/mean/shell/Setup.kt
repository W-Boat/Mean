package io.github.mangi.eta.mean.shell

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.mangi.eta.mean.engine.MeanSetupStatus
import io.github.mangi.eta.ui.MainActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.preference.SwitchPreference

internal fun Desk.offerNotification() {
    if (app.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() == true || options.notificationAsked) return
    notice("提醒已保存 · 设置通知") { openPage(Page.SETUP) }
}

@Composable
internal fun Discovery(desk: Desk, modifier: Modifier, motion: Boolean) {
    val personality by desk.mind.state.collectAsState()
    val lift = remember { Animatable(0f) }
    var hint by remember { mutableStateOf(false) }
    fun done() = desk.configure(desk.options.copy(discovered = true))
    LaunchedEffect(Unit) {
        delay(850)
        hint = true
        if (motion) { lift.animateTo(5f, tween(300)); lift.animateTo(0f, tween(450)) }
        delay(4400)
        if (motion) lift.animateTo(-6f, tween(260))
        done()
    }
    if (hint && !desk.options.quiet) Box(modifier.graphicsLayer {
        translationY = -lift.value.dp.toPx()
        alpha = (1f + lift.value / 6f).coerceIn(0f, 1f)
    }.testTag("mean_discover").heightIn(min = 48.dp).clickable(onClickLabel = "收起提示") { done() }
        .padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
        Label("写下 ${personality.alias} 叫我，${personality.alias}~ 只陪着", size = 14, color = Ink.current.muted)
    }
}

@Composable
internal fun Setup(desk: Desk, modelSettings: () -> Unit = { desk.openModelSettings() },
                   memory: () -> Unit = { desk.openPage(Page.PERSONALITY) },
                   back: () -> Unit = { desk.backToSource() }) {
    val context = LocalContext.current
    val prefs = desk.options
    val offline by desk.engine.offline.collectAsState()
    var model by remember { mutableStateOf<MeanSetupStatus?>(null) }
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
        model = try { desk.engine.setupStatus() }
        catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { null }
    }
    fun open(intent: Intent) {
        runCatching { context.startActivity(intent) }.onFailure { desk.notice("请在系统设置里找到 Mean") }
    }
    Column(Modifier.fillMaxSize().testTag("mean_setup").background(settingsBackground())
        .verticalScroll(rememberScrollState()).padding(horizontal = 13.dp).padding(bottom = 24.dp)) {
        SettingsHint("文稿在本机加密保存。写作无需额外权限。")
        SettingsGroup("提醒") {
            SettingRow("提醒通知", if (notification) "已开启" else "未开启") {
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
            !notification -> "关闭通知后，仍可在任务中查看提醒。"
            !exact -> "未开启准时提醒时，系统可能延迟通知。"
            else -> "点提醒通知可调整声音和可见性。"
        })
        SettingsGroup("设备与附件") {
            SettingRow("设备与工具", "管理权限") {
                open(Intent(context, MainActivity::class.java).setAction(MainActivity.ACTION_PERMISSIONS))
            }
            SettingRow("添加附件", "系统选择器") {
                desk.openPage(Page.WRITE)
                desk.show(3, .94f)
            }
        }
        SettingsHint("只读取你选择的附件。引用文件内容前另行确认。")
        SettingsGroup("提问与回答") {
            SettingRow("模型与服务", model?.takeIf { it.ready }?.let { "${it.model} · ${it.outputLabel}" }
                ?: if (offline) "完全离线" else "未连接", action = modelSettings)
            SettingRow("记忆与偏好", mind.alias, action = memory)
            SwitchPreference(title = "允许停顿时自动发送", checked = prefs.automaticSend,
                summary = "停笔后识别到提问时，将问题和选定的参考内容发给模型。",
                onCheckedChange = { desk.configure(desk.options.copy(automaticSend = it)) })
            Flag("完全离线", offline, desk::offline)
        }
        SettingsHint(when {
            offline -> "联网回答与联网任务已暂停，本地提醒照常。"
            prefs.quiet -> "独写中，自动回应已暂停。"
            else -> "在空行输入 ${mind.alias}，写下问题后按回车。也可选中文字，再请伙伴润色。"
        })
        Action("完成", Modifier.fillMaxWidth(), chosen = true, click = back)
    }
}
