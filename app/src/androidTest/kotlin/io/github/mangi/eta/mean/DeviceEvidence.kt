package io.github.mangi.eta.mean

import android.animation.ValueAnimator
import android.app.Activity
import android.os.BatteryManager
import android.os.Build
import android.os.Debug
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.view.FrameMetrics
import android.view.ViewTreeObserver
import android.view.Window
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.test.platform.app.InstrumentationRegistry
import io.github.mangi.eta.mean.shell.Desk
import io.github.mangi.eta.mean.shell.indexed
import io.github.mangi.eta.mean.shell.receive
import java.io.File
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import org.json.JSONArray
import org.json.JSONObject

/** Only aggregate device characteristics, synthetic timings and test IDs leave the app. */
internal fun writeEvidence(name: String, record: JSONObject) {
    val args = InstrumentationRegistry.getArguments()
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val directory = requireNotNull(context.getExternalFilesDir("mean-evidence"))
    val config = context.resources.configuration
    record.put("sha", args.getString("meanSha")).put("run_id", args.getString("meanRun"))
        .put("run_attempt", args.getString("meanAttempt")).put("generated_utc", Instant.now().toString())
        .put("model", Build.MODEL).put("manufacturer", Build.MANUFACTURER).put("api", Build.VERSION.SDK_INT)
        .put("abi", Build.SUPPORTED_ABIS.first()).put("font_scale", config.fontScale.toDouble())
        .put("width_dp", config.screenWidthDp).put("height_dp", config.screenHeightDp)
        .put("animations_enabled", ValueAnimator.areAnimatorsEnabled())
    File(directory, "$name.json").writeText(record.toString(2))
}

internal fun longPaper(length: Int): Paper {
    val paragraph = "风吹过河岸，夜色渐深。".repeat(12) + "\n"
    val text = paragraph.repeat(length / paragraph.length + 1).take(length)
    return Paper(text = text, selection = length, learning = false,
        replies = listOf(Reply(anchor = 0, streaming = true, question = "河岸有什么？"))).indexed()
}

private fun List<Long>.p95() = sorted()[(size * 95 + 99) / 100 - 1]

/** Collect per-window deadlines, including variable-refresh devices. Start and stop on the test thread. */
internal class WindowFrames(private val activity: Activity) : AutoCloseable {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val totals = ArrayList<Long>()
    private val deadlines = ArrayList<Long>()
    private val worker = HandlerThread("mean-frame-metrics")
    private var dropped = 0
    private var start = 0L
    private var elapsed = 0L
    private val listener = Window.OnFrameMetricsAvailableListener { _, frame, lost ->
        val current = requireNotNull(frame)
        totals.add(current.getMetric(FrameMetrics.TOTAL_DURATION))
        deadlines.add(current.getMetric(FrameMetrics.DEADLINE))
        dropped += lost
    }

    init {
        worker.start()
        try {
            instrumentation.runOnMainSync {
                activity.window.addOnFrameMetricsAvailableListener(listener, Handler(worker.looper))
                start = System.nanoTime()
            }
        } catch (error: Throwable) {
            worker.quitSafely()
            throw error
        }
    }

    override fun close() {
        try {
            instrumentation.runOnMainSync {
                elapsed = System.nanoTime() - start
                activity.window.removeOnFrameMetricsAvailableListener(listener)
            }
        } finally {
            worker.quitSafely()
            worker.join(5_000)
        }
    }

    fun report(): JSONObject {
        check(!worker.isAlive && elapsed > 0)
        val valid = deadlines.indices.filter { deadlines[it] > 0 && totals[it] > 0 }
        val missed = valid.count { totals[it] > deadlines[it] }
        check(valid.isNotEmpty()) { "Missing FrameMetrics deadlines" }
        val rate = missed.toDouble() / valid.size
        val seconds = elapsed / 1e9
        return JSONObject().put("duration_seconds", seconds).put("refresh_hz", activity.display?.refreshRate?.toDouble())
            .put("frame_total_ns", JSONArray(totals)).put("frame_deadline_ns", JSONArray(deadlines))
            .put("frames", valid.size).put("lost_frame_metrics", dropped).put("missed_frames", missed)
            .put("miss_rate", rate).put("miss_target_below_3pct", rate < .03 && dropped == 0 && valid.size == totals.size)
            .put("observed_fps", valid.size / seconds)
    }
}

/** End at the first hardware frame submitted with the new glyph in the editor viewport.
 * This is a rendering proxy. Android's commit callback cannot observe physical scan-out. */
internal fun measureWriting(activity: Activity, desk: Desk, source: Paper): JSONObject {
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    val main = Handler(Looper.getMainLooper())
    val battery = requireNotNull(activity.getSystemService(BatteryManager::class.java))
    fun charge() = battery.getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
        .takeUnless { it == Long.MIN_VALUE }
    val input = requireNotNull(desk.editor.target)
    lateinit var connection: InputConnection
    instrumentation.runOnMainSync {
        check(input.isHardwareAccelerated && input.requestFocus())
        input.reveal(source.text.length)
        connection = requireNotNull(input.onCreateInputConnection(EditorInfo()))
    }
    val running = AtomicBoolean(true)
    val snapshot = AtomicReference(source)
    val indexer = Executors.newSingleThreadExecutor()
    val indexResult: Future<Int>
    var sequence = 0L
    val stream = object : Runnable {
        override fun run() {
            if (!running.get()) return
            sequence++
            desk.paper = desk.paper.receive(source.id, source.replies.single().id, sequence) {
                it.copy(text = it.text + "岸")
            }
            main.postDelayed(this, 40)
        }
    }
    val commits = ArrayList<Long>()
    val frames = ArrayList<Long>()
    var peakPss = Debug.getPss()
    val initial = charge()
    val window = WindowFrames(activity)
    try {
        indexResult = indexer.submit<Int> {
            var count = 0
            while (running.get()) {
                val page = snapshot.get()
                val rebuilt = page.copy(blocks = emptyList()).indexed()
                check(rebuilt.blocks.last().end == page.text.length)
                count++
                Thread.sleep(35)
            }
            count
        }
        main.post(stream)
        repeat(60) { index ->
            val seen = CountDownLatch(1)
            instrumentation.runOnMainSync {
                // Keep the caret on screen while the document scrolls and responses arrive.
                if (index % 5 == 0) input.scrollBy(0, -input.lineHeight)
                val before = System.nanoTime()
                check(connection.commitText("云", 1))
                commits.add(System.nanoTime() - before)
                snapshot.set(desk.paper)
                val position = source.text.length + index
                check(input.length() == position + 1 && input.text?.get(position) == '云')
                input.reveal(position + 1)
                input.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
                    override fun onPreDraw(): Boolean {
                        val layout = input.layout ?: return true
                        val line = layout.getLineForOffset(position)
                        val y = layout.getLineBaseline(line) + input.totalPaddingTop - input.scrollY
                        if (y !in 0 until input.height || !input.isShown) return true
                        input.viewTreeObserver.removeOnPreDrawListener(this)
                        input.viewTreeObserver.registerFrameCommitCallback {
                            frames.add(System.nanoTime() - before)
                            seen.countDown()
                        }
                        return true
                    }
                })
                input.invalidate()
            }
            check(seen.await(5, TimeUnit.SECONDS)) { "No visible committed frame at sample $index" }
            if (index % 5 == 0) peakPss = maxOf(peakPss, Debug.getPss())
            SystemClock.sleep(50)
        }
    } finally {
        running.set(false)
        main.removeCallbacks(stream)
        indexer.shutdown()
        window.close()
    }
    val remaining = charge()
    return window.report().put("length_utf16", source.text.length).put("samples", frames.size)
        .put("index_passes", indexResult.get(5, TimeUnit.SECONDS)).put("stream_packets", sequence)
        .put("input_only_ns", JSONArray(commits)).put("input_only_p95_ms", commits.p95() / 1e6)
        .put("input_to_frame_commit_ns", JSONArray(frames)).put("input_to_frame_commit_p95_ms", frames.p95() / 1e6)
        .put("physical_display_p95_ms", JSONObject.NULL).put("commit_target_50ms", frames.p95() <= 50_000_000L)
        .put("sampled_peak_pss_kib", peakPss)
        .put("charging", battery.isCharging).put("device_charge_start_uah", initial ?: JSONObject.NULL)
        .put("device_charge_end_uah", remaining ?: JSONObject.NULL)
}
