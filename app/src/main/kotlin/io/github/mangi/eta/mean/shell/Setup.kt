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
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.mangi.eta.mean.engine.MeanSetupStatus
import io.github.mangi.eta.ui.MainActivity
import kotlinx.coroutines.delay

internal fun Desk.offerNotification() {
    if (app.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() == true || options.notificationAsked) return
    notice("提醒已保存 · 点此设置通知") { page = Page.SETUP }
}

@Composable
internal fun Discovery(desk: Desk, modifier: Modifier, motion: Boolean) {
    val lift = remember { Animatable(0f) }
    var hint by remember { mutableStateOf(false) }
    fun done() = desk.configure(desk.options.copy(discovered = true))
    LaunchedEffect(Unit) {
        delay(850)
        hint = true
        if (motion) { lift.animateTo(5f, tween(300)); lift.animateTo(0f, tween(450)) }
        delay(7000)
        done()
    }
    if (hint) Row(modifier.graphicsLayer { translationY = -lift.value.dp.toPx() }, verticalAlignment = Alignment.CenterVertically) {
        Action("上滑展开  ·  开始设置", Modifier.testTag("mean_discover")) { done(); desk.editor.hideKeyboard(); desk.page = Page.SETUP }
        Action("跳过") { done() }
    }
}

@Composable
private fun SettingRow(title: String, detail: String, status: String, go: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = go).padding(vertical = 17.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Label(title, size = 16, strong = true)
            Label(detail, size = 13, color = Ink.current.muted)
        }
        Label(status, Modifier.padding(start = 16.dp), color = Ink.current.accent, size = 14)
    }
}

@Composable
internal fun Setup(desk: Desk) {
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
        model = runCatching { desk.engine.setupStatus() }.getOrNull()
    }
    fun open(intent: Intent) {
        runCatching { context.startActivity(intent) }.onFailure { desk.notice("请在系统设置里找到 Mean") }
    }
    fun panel(i: Int) { desk.page = Page.WRITE; desk.show(i, .94f) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).testTag("mean_setup")) {
        Spacer(Modifier.height(16.dp))
        Label("可以直接写。", size = 26, strong = true)
        Label("文稿在本机加密保存。只开启你需要的功能。", Modifier.padding(top = 6.dp, bottom = 14.dp), color = Ink.current.muted)
        SettingRow("写作伙伴", model?.takeIf { it.ready }?.let { "${it.model} · ${it.outputLabel}" }
            ?: "添加模型后，用 ${mind.alias} 提问。可分别设置快答和深研长度。",
            if (model?.ready == true) "调整  ›" else "连接  ›") { panel(0) }
        Flag("允许停顿时自动发送", prefs.automaticSend) { desk.configure(prefs.copy(automaticSend = it)) }
        Label(when {
            offline -> "完全离线已开启，模型请求已暂停。"
            prefs.quiet -> "独写中，自动回应已暂停。"
            else -> "开启后，判断为提问时会把问题和已选上下文发给模型。关闭后仍可主动询问。"
        }, size = 13, color = Ink.current.muted)
        SettingRow("上下文与记忆", "选择文稿范围，查看或撤回本机学到的偏好。", "管理  ›") { desk.page = Page.PERSONALITY }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Ink.current.line))
        SettingRow("提醒通知", if (notification) "可从系统设置调整声音和可见性。" else "拒绝后仍可在约定中查看记录。",
            if (notification) "已开启  ›" else "去开启  ›") {
            if (prefs.notificationAsked || context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
                open(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
            } else {
                desk.configure(prefs.copy(notificationAsked = true))
                desk.wantNotification = true
            }
        }
        if (notification) SettingRow("准时提醒", "未开启时系统可能延迟提醒。", if (exact) "已开启  ›" else "可选  ›") {
            open(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}")))
        }
        SettingRow("附件", "通过系统选择器逐份添加。引用前另行授权。", "选择  ›") { panel(3) }
        SettingRow("设备与工具", "仅使用特定工具时才需要额外权限。执行前会再次确认。", "查看  ›") {
            open(Intent(context, MainActivity::class.java).setAction(MainActivity.ACTION_PERMISSIONS))
        }
        Flag("完全离线", offline, desk::offline)
        Action("回到纸面", Modifier.fillMaxWidth().padding(vertical = 20.dp), chosen = true) { desk.page = Page.WRITE; desk.height = 0f }
    }
}
