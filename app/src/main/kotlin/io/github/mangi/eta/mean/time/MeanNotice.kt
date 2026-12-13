package io.github.mangi.eta.mean.time

import android.Manifest
import android.animation.ValueAnimator
import android.app.AlarmManager
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.PowerManager
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.scheduler.ScheduledTaskAlarmReceiver
import io.github.mangi.eta.mean.shell.MeanActivity
import io.github.mangi.eta.ui.MainActivity
import java.text.BreakIterator
import java.util.Locale
import kotlinx.coroutines.delay

internal object MeanNotice {
    const val ALARM = "io.github.wboat.mean.TIME_DUE"
    const val OPEN = "io.github.wboat.mean.OPEN_REMINDER"
    const val SNOOZE = "io.github.wboat.mean.SNOOZE_REMINDER"
    const val DONE = "io.github.wboat.mean.DONE_REMINDER"
    const val TASK = "mean.reminder.id"
    const val RUN = "mean.reminder.run"
    private const val CHANNEL = "mean.time.v1"

    enum class Registration { EXACT, APPROXIMATE, DENIED, EMPTY }

    /** Mean's local queue shares the non-exported receiver, not Eta's alarm identity. */
    fun arm(context: Context, next: Long?): Registration {
        val alarm = context.getSystemService(AlarmManager::class.java) ?: return Registration.DENIED
        val intent = Intent(context, ScheduledTaskAlarmReceiver::class.java).setAction(ALARM)
        val wake = PendingIntent.getBroadcast(context, 17093, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        if (next == null) {
            alarm.cancel(wake)
            return Registration.EMPTY
        }
        val trigger = maxOf(next, System.currentTimeMillis() + 500L)
        if (alarm.canScheduleExactAlarms()) {
            try {
                alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger, wake)
                return Registration.EXACT
            } catch (_: SecurityException) {
                // Permission can be withdrawn between the query and binder transaction.
            } catch (_: IllegalStateException) {
                return Registration.DENIED
            }
        }
        return runCatching {
            alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger, wake)
            Registration.APPROXIMATE
        }.getOrDefault(Registration.DENIED)
    }

    fun available(context: Context): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        val channel = manager.getNotificationChannel(CHANNEL)
        return context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED &&
            manager.areNotificationsEnabled() && channel?.importance != NotificationManager.IMPORTANCE_NONE
    }

    private fun command(context: Context, action: String, task: String, run: String): PendingIntent {
        val intent = Intent(context, ScheduledTaskAlarmReceiver::class.java)
            .setAction(action).setIdentifier(run).putExtra(TASK, task).putExtra(RUN, run)
        return PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    fun cancel(context: Context, run: String) {
        context.getSystemService(NotificationManager::class.java)?.cancel(run, 17094)
    }

    /** Only the first frame can alert. Never submit a hidden first frame with no useful text. */
    suspend fun post(context: Context, task: String, run: String, text: String, current: suspend () -> Boolean): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        if (!available(context)) return false
        val channel = NotificationChannel(CHANNEL, "Mean · 时间与约定", NotificationManager.IMPORTANCE_DEFAULT)
        channel.lockscreenVisibility = Notification.VISIBILITY_SECRET
        manager.createNotificationChannel(channel)
        val open = PendingIntent.getActivity(context, 0,
            Intent(context, MeanActivity::class.java).setAction(OPEN).setIdentifier(run)
                .putExtra(TASK, task).putExtra(RUN, run)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val snooze = Notification.Action.Builder(null, "十分钟后", command(context, SNOOZE, task, run))
            .setAuthenticationRequired(true).build()
        val done = Notification.Action.Builder(null, "完成", command(context, DONE, task, run))
            .setAuthenticationRequired(true).build()
        val lock = context.getSystemService(KeyguardManager::class.java)
        val power = context.getSystemService(PowerManager::class.java)
        fun hidden() = lock?.isKeyguardLocked != false || power?.isInteractive != true
        val body = text.trim().ifBlank { "一份结果已存入任务中心" }
        val iterator = BreakIterator.getCharacterInstance(Locale.CHINA).apply { setText(body) }
        fun prefix(max: Int): String {
            if (body.length <= max) return body
            val end = iterator.preceding(max + 1).coerceAtLeast(0)
            return body.substring(0, end)
        }
        val finalText = prefix(550) + if (body.length > 550) "…" else ""
        val frames = if (!hidden() && power?.isPowerSaveMode == false && ValueAnimator.areAnimatorsEnabled()) {
            listOf(prefix((body.length / 2).coerceIn(2, 24)).ifBlank { finalText } + " ▍", finalText)
        } else listOf(finalText)
        val stamp = System.currentTimeMillis()
        var posted = false
        for ((index, frame) in frames.withIndex()) {
            if (index > 0) {
                delay(460)
                // Do not recreate an already opened or dismissed notification on the second frame.
                if (manager.activeNotifications.none { it.tag == run && it.id == 17094 }) return posted
            }
            if (!current()) {
                cancel(context, run)
                return posted
            }
            if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return posted
            val shown = if (hidden()) "一条约定已到，解锁后查看" else frame
            val item = Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setVisibility(Notification.VISIBILITY_SECRET)
                .setCategory(Notification.CATEGORY_REMINDER)
                .setWhen(stamp).setOnlyAlertOnce(true).setAutoCancel(true)
                .apply {
                    if (MainActivity.isInForeground) {
                        setGroup("mean.foreground")
                        setGroupAlertBehavior(Notification.GROUP_ALERT_SUMMARY)
                    }
                }
                .setContentTitle("Mean").setContentText(shown)
                .setStyle(Notification.BigTextStyle().bigText(shown))
                .setContentIntent(open).addAction(snooze).addAction(done).build()
            try {
                manager.notify(run, 17094, item)
                posted = true
            } catch (_: SecurityException) {
                return posted
            }
        }
        return posted
    }
}
