package com.scrollless.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.scrollless.R
import com.scrollless.ui.dashboard.DashboardActivity

/**
 * Android NotificationManager wrapper for offline Reality Check pop-up notifications.
 *
 * Structure (research-backed calm digital wellbeing nudge):
 * - Title: warm, non-repeating random personal check-in hook.
 * - Line 1 (collapsed): crisp milestone fact (e.g. "25 Reels today.").
 * - Line 2 (expanded underneath via BigTextStyle): separate non-repeating inspiring/grounding line
 *   with a tiny concrete offline action and zero guilt/shame.
 */
object RealityCheckNotifier {

    const val CHANNEL_ID: String = "reality_checks_v2"
    private const val LEGACY_CHANNEL_ID: String = "reality_checks"
    private const val NOTIFICATION_ID = 1001
    private const val TIMEOUT_MS = 30L * 60_000L
    private const val NOTIFICATION_ACCENT_COLOR = 0xFFB9A5FF.toInt()

    enum class PermissionState {
        ALLOWED,
        PERMISSION_DENIED,
        NOTIFICATIONS_DISABLED,
        CHANNEL_BLOCKED
    }

    fun ensureChannel(context: Context) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return
        if (manager.getNotificationChannel(LEGACY_CHANNEL_ID) != null) {
            manager.deleteNotificationChannel(LEGACY_CHANNEL_ID)
        }
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return

        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = context.getString(R.string.notification_channel_description)
            setSound(null, null)
            enableVibration(false)
            enableLights(false)
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    fun checkPermissionState(context: Context): PermissionState {
        ensureChannel(context)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return PermissionState.PERMISSION_DENIED
        }

        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) {
            return PermissionState.NOTIFICATIONS_DISABLED
        }

        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return PermissionState.NOTIFICATIONS_DISABLED
        val channel = manager.getNotificationChannel(CHANNEL_ID)
        if (channel != null && channel.importance == NotificationManager.IMPORTANCE_NONE) {
            return PermissionState.CHANNEL_BLOCKED
        }
        return PermissionState.ALLOWED
    }

    fun getCounterLine(context: Context, category: RealityCheckCategory): String = when (category) {
        RealityCheckCategory.GENTLE -> context.getString(R.string.rc_counter_gentle)
        RealityCheckCategory.REFLECTIVE -> context.getString(R.string.rc_counter_reflective)
        RealityCheckCategory.DEEP -> context.getString(R.string.rc_counter_deep)
    }

    fun formatMilestoneLine(context: Context, milestone: PendingMilestone): String = when (milestone.kind) {
        MilestoneKind.REELS -> context.getString(R.string.rc_milestone_reels, milestone.value)
        MilestoneKind.ACTIVE_MINUTES -> context.getString(R.string.rc_milestone_minutes, milestone.value)
    }

    fun resolveTitle(
        context: Context,
        category: RealityCheckCategory,
        titleIndex: Int
    ): String {
        val idx = titleIndex.coerceIn(0, RealityCheckEngine.TITLES_PER_CATEGORY - 1)
        val resId = when (category) {
            RealityCheckCategory.GENTLE -> when (idx) {
                0 -> R.string.rc_gentle_title_1
                1 -> R.string.rc_gentle_title_2
                2 -> R.string.rc_gentle_title_3
                else -> R.string.rc_gentle_title_4
            }
            RealityCheckCategory.REFLECTIVE -> when (idx) {
                0 -> R.string.rc_reflective_title_1
                1 -> R.string.rc_reflective_title_2
                2 -> R.string.rc_reflective_title_3
                else -> R.string.rc_reflective_title_4
            }
            RealityCheckCategory.DEEP -> when (idx) {
                0 -> R.string.rc_deep_title_1
                1 -> R.string.rc_deep_title_2
                2 -> R.string.rc_deep_title_3
                else -> R.string.rc_deep_title_4
            }
        }
        return context.getString(resId)
    }

    fun resolveInspirationLine(
        context: Context,
        category: RealityCheckCategory,
        messageIndex: Int
    ): String {
        val idx = messageIndex.coerceIn(0, RealityCheckEngine.MESSAGES_PER_CATEGORY - 1)
        val resId = when (category) {
            RealityCheckCategory.GENTLE -> when (idx) {
                0 -> R.string.rc_gentle_line_1
                1 -> R.string.rc_gentle_line_2
                2 -> R.string.rc_gentle_line_3
                3 -> R.string.rc_gentle_line_4
                4 -> R.string.rc_gentle_line_5
                else -> R.string.rc_gentle_line_6
            }
            RealityCheckCategory.REFLECTIVE -> when (idx) {
                0 -> R.string.rc_reflective_line_1
                1 -> R.string.rc_reflective_line_2
                2 -> R.string.rc_reflective_line_3
                3 -> R.string.rc_reflective_line_4
                4 -> R.string.rc_reflective_line_5
                else -> R.string.rc_reflective_line_6
            }
            RealityCheckCategory.DEEP -> when (idx) {
                0 -> R.string.rc_deep_line_1
                1 -> R.string.rc_deep_line_2
                2 -> R.string.rc_deep_line_3
                3 -> R.string.rc_deep_line_4
                4 -> R.string.rc_deep_line_5
                else -> R.string.rc_deep_line_6
            }
        }
        return context.getString(resId)
    }

    fun showRealityCheckNotification(
        context: Context,
        delivery: RealityCheckDecision.Deliver
    ): Boolean {
        if (checkPermissionState(context) != PermissionState.ALLOWED) {
            return false
        }

        val title = resolveTitle(context, delivery.category, delivery.titleIndex)
        val milestoneLine = formatMilestoneLine(context, delivery.milestone)
        val inspirationLine = resolveInspirationLine(context, delivery.category, delivery.messageIndex)
        val expandedBody = "$milestoneLine\n$inspirationLine"

        val intent = Intent(context, DashboardActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val publicVersion = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_scrollless)
            .setColor(NOTIFICATION_ACCENT_COLOR)
            .setContentTitle(context.getString(R.string.rc_public_title))
            .setContentText(context.getString(R.string.rc_public_body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .build()

        // Collapsed view stays crisp with milestone line; expanded view shows the inspiring
        // nudge cleanly underneath on its own line.
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_scrollless)
            .setColor(NOTIFICATION_ACCENT_COLOR)
            .setContentTitle(title)
            .setContentText(milestoneLine)
            .setStyle(NotificationCompat.BigTextStyle().bigText(expandedBody))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setSound(null)
            .setVibrate(longArrayOf(0L))
            .setOngoing(false)
            .setAutoCancel(true)
            .setTimeoutAfter(TIMEOUT_MS)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .setContentIntent(pendingIntent)
            .build()

        return try {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                ?: return false
            manager.notify(NOTIFICATION_ID, notification)
            true
        } catch (_: SecurityException) {
            false
        }
    }
}
