package com.scrollless.overlay

import android.content.Context
import android.graphics.PixelFormat
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView
import com.scrollless.R
import com.scrollless.database.FocusState
import com.scrollless.focus.ChallengeProviderBridge
import com.scrollless.focus.FocusLockEngine
import com.scrollless.focus.FocusLockState
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Primary Instagram-wide Focus Lock overlay using `WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY`.
 *
 * Safety & Android policy guarantees:
 * - Sized strictly between status bar, navigation bar, and display cutout insets so system
 *   navigation gestures, Home, Recents, status bar, and notifications remain 100% accessible.
 * - Clearly branded as ScrollLess (never imitates Instagram or Android system UI).
 * - Automatically stays hidden during phone calls/ringing (`AudioManager.mode`).
 * - Single overlay instance per locked Instagram foreground session — never stacks or recreates.
 * - Reports failure via return value (`false`) so the caller can run the single-shot
 *   `GLOBAL_ACTION_HOME` safety fallback.
 */
class FocusLockOverlayManager(
    private val serviceContext: Context,
    private val onDonePressed: () -> Unit,
    private val onEarnPressed: () -> Unit,
    private val onEmergencyPressed: () -> Unit,
    private val onSettingsPressed: () -> Unit
) {
    private val windowManager =
        serviceContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val audioManager =
        serviceContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private var overlayView: View? = null
    private var isShowing: Boolean = false
    private var audioFocusRequest: AudioFocusRequest? = null
    private var pendingReleaseFocusRunnable: Runnable? = null
    private var pendingDoneHomeRunnable: Runnable? = null
    private val timeFormatter = DateTimeFormatter.ofPattern("h:mm a", Locale.getDefault())

    fun isOverlayShowing(): Boolean = isShowing

    fun isInCallOrRinging(): Boolean {
        val mode = audioManager?.mode ?: AudioManager.MODE_NORMAL
        return mode == AudioManager.MODE_IN_CALL ||
            mode == AudioManager.MODE_RINGTONE ||
            mode == AudioManager.MODE_IN_COMMUNICATION
    }

    /**
     * Shows or updates the single ScrollLess Focus Lock overlay.
     * Returns true if attached and visible, false if overlay could not be created/attached
     * (caller should trigger the one-shot GLOBAL_ACTION_HOME fallback).
     */
    fun showOrUpdate(
        state: FocusState,
        nowWallMs: Long,
        lockedPackage: String? = null
    ): Boolean {
        if (isInCallOrRinging()) {
            hide()
            return true
        }

        val view = overlayView ?: inflateView().also { overlayView = it }
        bindState(view, state, nowWallMs, lockedPackage)

        if (isShowing) {
            return true
        }

        return try {
            windowManager.addView(view, buildLayoutParams())
            isShowing = true
            pausePlaybackBehindOverlay()
            true
        } catch (_: Exception) {
            isShowing = false
            false
        }
    }

    /**
     * Pauses media and holds exclusive audio focus while locked so Reels/Shorts/YouTube
     * stop playing behind the overlay. Never runs during phone calls or ringing.
     */
    fun pausePlaybackBehindOverlay() {
        val am = audioManager ?: return
        if (isInCallOrRinging()) return

        pendingReleaseFocusRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingReleaseFocusRunnable = null

        try {
            val now = SystemClock.uptimeMillis()
            am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PAUSE, 0))
            am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PAUSE, 0))
        } catch (_: Exception) {
            // Best-effort only.
        }

        if (audioFocusRequest == null) {
            try {
                val attrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
                val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(attrs)
                    .setAcceptsDelayedFocusGain(false)
                    .setWillPauseWhenDucked(true)
                    .setOnAudioFocusChangeListener { /* no-op */ }
                    .build()
                am.requestAudioFocus(req)
                audioFocusRequest = req
            } catch (_: Exception) {
                // Best-effort only.
            }
        }
    }

    private fun releaseAudioFocus(delayMs: Long = 0L) {
        pendingReleaseFocusRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingReleaseFocusRunnable = null
        val releaseAction = Runnable {
            pendingReleaseFocusRunnable = null
            val req = audioFocusRequest ?: return@Runnable
            audioFocusRequest = null
            try {
                audioManager?.abandonAudioFocusRequest(req)
            } catch (_: Exception) {
                // Safe ignore.
            }
        }
        if (delayMs > 0L) {
            pendingReleaseFocusRunnable = releaseAction
            mainHandler.postDelayed(releaseAction, delayMs)
        } else {
            releaseAction.run()
        }
    }

    fun hide(delayAudioReleaseMs: Long = 0L) {
        pendingDoneHomeRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingDoneHomeRunnable = null
        releaseAudioFocus(delayMs = delayAudioReleaseMs)
        if (!isShowing) return
        val view = overlayView
        isShowing = false
        if (view != null) {
            try {
                windowManager.removeView(view)
            } catch (_: Exception) {
                // Already removed / detached by system.
            }
        }
    }

    fun hideWithHandoff(hideDelayMs: Long = 140L, audioReleaseDelayMs: Long = 800L) {
        releaseAudioFocus(delayMs = audioReleaseDelayMs)
        if (!isShowing) return
        pendingDoneHomeRunnable?.let { mainHandler.removeCallbacks(it) }
        val action = Runnable {
            pendingDoneHomeRunnable = null
            if (!isShowing) return@Runnable
            val view = overlayView
            isShowing = false
            if (view != null) {
                try {
                    windowManager.removeView(view)
                } catch (_: Exception) {
                    // Already removed / detached by system.
                }
            }
        }
        pendingDoneHomeRunnable = action
        mainHandler.postDelayed(action, hideDelayMs)
    }

    fun destroy() {
        hide(delayAudioReleaseMs = 0L)
        overlayView = null
    }

    private fun inflateView(): View {
        val themed = ContextThemeWrapper(serviceContext, R.style.Theme_ScrollLess)
        val view = LayoutInflater.from(themed).inflate(R.layout.overlay_focus_lock, null)
        view.findViewById<Button>(R.id.overlayDoneButton).setOnClickListener {
            // Pause playback first and wait briefly so YouTube does not enter PiP mini-screen on HOME.
            pausePlaybackBehindOverlay()
            pendingDoneHomeRunnable?.let { mainHandler.removeCallbacks(it) }
            val action = Runnable {
                pendingDoneHomeRunnable = null
                onDonePressed()
            }
            pendingDoneHomeRunnable = action
            mainHandler.postDelayed(action, DONE_PAUSE_BEFORE_HOME_MS)
        }
        view.findViewById<Button>(R.id.overlayEarnButton).setOnClickListener {
            pausePlaybackBehindOverlay()
            onEarnPressed()
        }
        view.findViewById<Button>(R.id.overlayEmergencyButton).setOnClickListener {
            pausePlaybackBehindOverlay()
            onEmergencyPressed()
        }
        view.findViewById<Button>(R.id.overlaySettingsButton).setOnClickListener {
            pausePlaybackBehindOverlay()
            onSettingsPressed()
        }
        return view
    }

    private fun bindState(
        view: View,
        state: FocusState,
        nowWallMs: Long,
        lockedPackage: String?
    ) {
        val appName = FocusLockEngine.displayNameForPackage(lockedPackage)
        view.findViewById<TextView>(R.id.overlayStatusText).text =
            serviceContext.getString(R.string.focus_lock_status_locked_format, appName)

        val zone = ZoneId.systemDefault()
        val nextResetWall = FocusLockEngine.computeNextResetWallMs(nowWallMs, zone)
        val nextResetStr = Instant.ofEpochMilli(nextResetWall).atZone(zone).format(timeFormatter)
        view.findViewById<TextView>(R.id.overlayNextResetText).text =
            serviceContext.getString(R.string.focus_lock_next_reset_format, nextResetStr)

        val puzzlesLeft = (FocusState.MAX_PUZZLE_UNLOCKS_PER_CYCLE - state.puzzleUnlocksUsed)
            .coerceAtLeast(0)
        view.findViewById<TextView>(R.id.overlayPuzzlesText).text =
            serviceContext.getString(
                R.string.focus_lock_puzzles_left_format,
                puzzlesLeft,
                FocusState.MAX_PUZZLE_UNLOCKS_PER_CYCLE
            )

        view.findViewById<TextView>(R.id.overlayEmergencyText).text = if (state.emergencyUsed) {
            serviceContext.getString(R.string.focus_lock_emergency_used)
        } else {
            serviceContext.getString(R.string.focus_lock_emergency_available)
        }

        val stateEnum = FocusLockState.fromName(state.currentState)
        val cooldownView = view.findViewById<TextView>(R.id.overlayCooldownText)
        if (stateEnum == FocusLockState.PUZZLE_COOLDOWN && state.cooldownRemaining > 0L) {
            val sec = ((state.cooldownRemaining + 999L) / 1000L).coerceAtLeast(1L)
            cooldownView.text = serviceContext.getString(R.string.focus_lock_cooldown_format, sec)
            cooldownView.visibility = View.VISIBLE
        } else {
            cooldownView.visibility = View.GONE
        }

        val earnBtn = view.findViewById<Button>(R.id.overlayEarnButton)
        val canOfferPuzzle = ChallengeProviderBridge.isRealChallengeAvailable && puzzlesLeft > 0
        earnBtn.visibility = if (canOfferPuzzle) View.VISIBLE else View.GONE
        earnBtn.isEnabled = stateEnum == FocusLockState.FOCUS_LOCK

        val emergencyBtn = view.findViewById<Button>(R.id.overlayEmergencyButton)
        emergencyBtn.visibility = if (!state.emergencyUsed) View.VISIBLE else View.GONE
    }

    private fun buildLayoutParams(): WindowManager.LayoutParams {
        val (contentWidth, contentHeight, topOffset) = readContentBounds()
        return WindowManager.LayoutParams(
            contentWidth,
            contentHeight,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            // Keeps Home/Recents/status bar/notifications usable while blocking touches to Instagram below.
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = topOffset
        }
    }

    private fun readContentBounds(): Triple<Int, Int, Int> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val wmMetrics = windowManager.currentWindowMetrics
            val insets = wmMetrics.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars()
            )
            val width = wmMetrics.bounds.width()
            val height = (wmMetrics.bounds.height() - insets.top - insets.bottom).coerceAtLeast(100)
            Triple(width, height, insets.top)
        } else {
            val dm = serviceContext.resources.displayMetrics
            val top = (24 * dm.density).toInt()
            val bottom = (48 * dm.density).toInt()
            Triple(dm.widthPixels, (dm.heightPixels - top - bottom).coerceAtLeast(100), top)
        }
    }

    companion object {
        private const val DONE_PAUSE_BEFORE_HOME_MS = 220L
    }
}
