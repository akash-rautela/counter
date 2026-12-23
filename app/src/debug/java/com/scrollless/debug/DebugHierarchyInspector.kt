package com.scrollless.debug

import android.content.Context
import android.os.Build
import android.util.Log
import com.scrollless.detection.DetectionResult
import com.scrollless.detection.DetectionSignatures
import com.scrollless.detection.EventSummary
import com.scrollless.detection.InstagramVersionHelper
import com.scrollless.detection.NodeSnapshot
import com.scrollless.detection.ScreenMetrics
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/**
 * DEBUG-ONLY hierarchy inspector.
 * Never included in release builds (excluded via src/debug source set).
 *
 * Updated after first real-device capture:
 * - High-frequency SeekBar WINDOW_CONTENT_CHANGED events are summarized instead of
 *   flooding the event buffer, so VIEW_SCROLLED / VIEW_CLICKED / VIEW_SELECTED /
 *   WINDOW_STATE_CHANGED are clearly recorded.
 * - Distinct SeekBar itemCount (video duration in ms) changes are logged once per change.
 */
object DebugHierarchyInspector {

    private const val TAG = "ScrollLessInspector"
    private const val DIR_NAME = "debug_inspector"
    private const val REPORT_FILE_NAME = "phase1_report.txt"
    private const val MAX_INTERACTION_EVENTS = 80
    private const val MAX_REPORT_CHARS = 250_000
    private const val CAPTURE_ARM_DELAY_MS = 1_500L

    @Volatile
    private var armedLabel: String? = null

    @Volatile
    private var armedAtMs: Long = 0L

    @Volatile
    private var remainingInteractionLogs: Int = 0

    @Volatile
    private var activeSessionLabel: String? = null

    @Volatile
    private var lastSeekBarItemCount: Int = -1

    private val suppressedSeekBarCount = AtomicInteger(0)
    private val eventLogBuffer = CopyOnWriteArrayList<String>()

    fun armCapture(label: String) {
        armedLabel = label
        armedAtMs = System.currentTimeMillis()
        activeSessionLabel = label
        remainingInteractionLogs = MAX_INTERACTION_EVENTS
        lastSeekBarItemCount = -1
        suppressedSeekBarCount.set(0)
        Log.i(TAG, "Armed redacted capture for label=$label")
    }

    fun isArmed(): Boolean = armedLabel != null

    fun getArmedLabel(): String? = armedLabel

    fun getStatusSummary(): String {
        val armed = armedLabel
        return if (armed != null) {
            "Armed for $armed — open Instagram and hold on that screen for ~2 seconds."
        } else if (remainingInteractionLogs > 0 && activeSessionLabel != null) {
            "Recording up to $remainingInteractionLogs more redacted events for $activeSessionLabel " +
                "(suppressed SeekBar ticks: ${suppressedSeekBarCount.get()})."
        } else {
            "Idle. Select a screen label and arm capture before switching to Instagram."
        }
    }

    fun recordEvent(context: Context, event: EventSummary) {
        val sessionLabel = activeSessionLabel ?: return
        if (remainingInteractionLogs <= 0) return

        val isSeekBarTick = event.eventTypeName == "WINDOW_CONTENT_CHANGED" &&
            event.className == DetectionSignatures.SEEK_BAR_CLASS_NAME

        if (isSeekBarTick) {
            if (event.itemCount > 0 && event.itemCount != lastSeekBarItemCount) {
                lastSeekBarItemCount = event.itemCount
                appendEventLine(
                    context,
                    "[$sessionLabel] SEEKBAR_DURATION_CHANGE itemCount=${event.itemCount}ms " +
                        "(suppressedTicks=${suppressedSeekBarCount.getAndSet(0)}) t=${event.eventTimeMs}"
                )
            } else {
                suppressedSeekBarCount.incrementAndGet()
            }
            return
        }

        appendEventLine(context, "[$sessionLabel] ${NodeRedactor.formatEvent(event)}")
    }

    fun recordTrace(context: Context, tag: String, detail: String) {
        val sessionLabel = activeSessionLabel ?: return
        if (remainingInteractionLogs <= 0) return
        appendEventLine(context, "[$sessionLabel] $tag $detail")
    }

    fun onInstagramEvent(
        context: Context,
        event: EventSummary,
        detectionResult: DetectionResult,
        screenMetrics: ScreenMetrics,
        rootProvider: () -> NodeSnapshot?
    ) {
        val label = armedLabel ?: return
        val now = System.currentTimeMillis()
        if (now - armedAtMs < CAPTURE_ARM_DELAY_MS) return

        armedLabel = null
        val root = rootProvider()
        val pkg = event.packageName ?: DetectionSignatures.INSTAGRAM_PACKAGE
        val igInfo = InstagramVersionHelper.getInstalledVersionFor(context, pkg)
        val igVersionText = if (igInfo.isInstalled) {
            "$pkg ${igInfo.versionName ?: "unknown"} (${igInfo.versionCode ?: "?"})"
        } else {
            "$pkg (not_installed)"
        }
        val timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date(now))
        val deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}"
        val report = NodeRedactor.formatSnapshot(
            label = label,
            timestampIso = timestamp,
            deviceModel = deviceModel,
            androidSdk = Build.VERSION.SDK_INT,
            locale = Locale.getDefault().toLanguageTag(),
            instagramVersion = igVersionText,
            screenMetrics = screenMetrics,
            triggerEvent = event,
            detectionResult = detectionResult,
            root = root
        )
        appendToReport(context, report)
        Log.i(TAG, "Saved redacted snapshot [$label] (${report.length} chars)")
    }

    fun readReport(context: Context): String {
        flushInteractionBuffer(context)
        val file = reportFile(context)
        return if (file.exists()) file.readText() else ""
    }

    fun clearReport(context: Context) {
        armedLabel = null
        activeSessionLabel = null
        remainingInteractionLogs = 0
        lastSeekBarItemCount = -1
        suppressedSeekBarCount.set(0)
        eventLogBuffer.clear()
        val file = reportFile(context)
        if (file.exists()) {
            file.delete()
        }
    }

    private fun appendEventLine(context: Context, line: String) {
        if (remainingInteractionLogs <= 0) return
        remainingInteractionLogs--
        eventLogBuffer.add(line)
        if (remainingInteractionLogs == 0 || eventLogBuffer.size >= 10) {
            flushInteractionBuffer(context)
        }
    }

    private fun flushInteractionBuffer(context: Context) {
        if (eventLogBuffer.isEmpty()) return
        val lines = eventLogBuffer.toList()
        eventLogBuffer.clear()
        val chunk = buildString {
            appendLine("--- Redacted Event Log ---")
            for (line in lines) {
                appendLine(line)
            }
            appendLine("--- End Event Log ---")
        }
        appendToReport(context, chunk)
    }

    private fun appendToReport(context: Context, text: String) {
        val file = reportFile(context)
        file.parentFile?.mkdirs()
        file.appendText(text + "\n")
        if (file.length() > MAX_REPORT_CHARS) {
            val content = file.readText()
            file.writeText(content.takeLast(MAX_REPORT_CHARS / 2))
        }
    }

    private fun reportFile(context: Context): File {
        return File(File(context.filesDir, DIR_NAME), REPORT_FILE_NAME)
    }
}
