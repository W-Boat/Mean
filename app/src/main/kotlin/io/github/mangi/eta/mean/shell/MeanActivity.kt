package io.github.mangi.eta.mean.shell

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import io.github.mangi.eta.data.repository.AppearanceSettingsRepository
import io.github.mangi.eta.mean.Paper
import io.github.mangi.eta.mean.time.MeanTime
import io.github.mangi.eta.ui.MainActivity
import io.github.mangi.eta.ui.MainActivityLaunchRequests
import io.github.mangi.eta.ui.app.AgentAppTheme
import kotlinx.coroutines.launch

class MeanActivity : ComponentActivity() {
    private val desk by lazy { ViewModelProvider(this)[Desk::class.java] }
    private var inbound by mutableStateOf<Intent?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        splashScreen.setOnExitAnimationListener { mask ->
            // Fade the system surface as soon as Android presents the first app frame.
            if (!android.animation.ValueAnimator.areAnimatorsEnabled() || !desk.options.motion || isFinishing) {
                mask.remove()
            } else {
                mask.animate().alpha(0f).setDuration(165L)
                    .setInterpolator(android.view.animation.DecelerateInterpolator())
                    .withEndAction { mask.remove() }.start()
            }
        }
        desk.restore(savedInstanceState?.getString("paper"), savedInstanceState?.let { PaperReturn.read(it) })
        if (savedInstanceState == null || savedInstanceState.getBoolean("unconsumed")) inbound = intent
        lifecycleScope.launch {
            val initial = AppearanceSettingsRepository.settings()
            setContent {
                val theme by AppearanceSettingsRepository.settingsFlow().collectAsStateWithLifecycle(initial)
                val notification = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
                    desk.wantNotification = false
                    if (!it) desk.notice("通知未开启，可在任务中心查看记录")
                }
                LaunchedEffect(desk.wantNotification) {
                    if (desk.wantNotification) {
                        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                            try {
                                notification.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } catch (_: RuntimeException) {
                                desk.wantNotification = false
                                desk.notice("暂时无法申请通知权限，可在任务中查看结果")
                            }
                        } else desk.wantNotification = false
                    }
                }
                LaunchedEffect(inbound, desk.ready) {
                    if (!desk.ready) return@LaunchedEffect
                    val event = inbound ?: return@LaunchedEffect
                    inbound = null
                    receive(event)
                }
                AgentAppTheme(appearance = theme, provideGlassHost = true) {
                    MeanRoot(desk) { dark ->
                        WindowInsetsControllerCompat(window, window.decorView).apply {
                            isAppearanceLightStatusBars = !dark
                            isAppearanceLightNavigationBars = !dark
                        }
                    }
                }
            }
        }
    }

    private fun receive(event: Intent) {
        QuickEntry.fromAction(event.action)?.let { entry ->
            desk.quickEntry(entry)
            return
        }
        MeanTime.consumeTarget(event)?.let {
            if (desk.page == Page.LIBRARY) desk.switch(Paper())
            desk.taskDraft = ""
            desk.taskId = it
            desk.openPage(Page.TASKS)
            return
        }
        if (event.action == Intent.ACTION_SEND || event.action == Intent.ACTION_SEND_MULTIPLE) {
            val share = runCatching { MainActivityLaunchRequests().accept(event).sharedContent }.getOrNull()
            if (share == null) { desk.notice("未能读取分享内容"); return }
            if (desk.page == Page.LIBRARY) desk.switch(Paper())
            desk.pending = null
            desk.cancelPrompt()
            desk.openPage(Page.WRITE)
            if (desk.paper.text.isBlank() && desk.paper.replies.isEmpty() && !desk.withAttachments) desk.attach(share)
            else desk.incoming = share
        }
    }

    // Let focused controls and the IME handle Escape first. A held key should pop only one level.
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_ESCAPE && event.hasNoModifiers() && desk.ready && !desk.composing &&
            (desk.page != Page.WRITE || desk.height > 0f || desk.draft != null || desk.editor.toolsVisible) &&
            onBackPressedDispatcher.hasEnabledCallbacks()) {
            if (event.repeatCount == 0) onBackPressedDispatcher.onBackPressed()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // A repeated launcher tap resumes the manuscript and leaves a pending share intact.
        if (intent.action == Intent.ACTION_MAIN && intent.hasCategory(Intent.CATEGORY_LAUNCHER)) return
        setIntent(intent)
        inbound = intent
    }

    override fun onStart() {
        super.onStart()
        desk.foreground = true
        MainActivity.paperVisible(this, true)
        desk.mind.refreshDay()
    }

    override fun onStop() {
        desk.background()
        MainActivity.paperVisible(this, false)
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        if (desk.ready) PaperReturn.capture(desk).save(outState)
        outState.putBoolean("unconsumed", inbound != null)
        super.onSaveInstanceState(outState)
    }
}
