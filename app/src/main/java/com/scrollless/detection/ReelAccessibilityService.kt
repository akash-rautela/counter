package com.scrollless.detection

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.scrollless.R
import com.scrollless.database.AppDatabase
import com.scrollless.database.FocusState
import com.scrollless.debug.InspectorBridge
import com.scrollless.focus.FocusLockEngine
import com.scrollless.focus.FocusLockManager
import com.scrollless.focus.FocusLockState
import com.scrollless.notifications.RealityCheckDecision
import com.scrollless.notifications.RealityCheckEngine
import com.scrollless.notifications.RealityCheckNotifier
import com.scrollless.notifications.RealityCheckStateStore
import com.scrollless.overlay.FocusLockOverlayManager
import com.scrollless.overlay.OverlayManager
import com.scrollless.preferences.AppPreferences
import com.scrollless.preferences.RecoveryState
import com.scrollless.preferences.UserSettings
import com.scrollless.tracking.SessionManager
import com.scrollless.tracking.SystemClockProvider
import com.scrollless.ui.focus.FocusLockActivity
import com.scrollless.ui.settings.SettingsActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Core AccessibilityService orchestrating detection, transition counting,
 * event-driven time tracking, Room persistence, and the non-interactive overlay.
 *
 * Privacy & performance invariants:
 * - While Instagram is NOT foreground, subscribes ONLY to TYPE_WINDOW_STATE_CHANGED
 *   and discards everything except packageName.
 * - Zero polling loops: uses one debounced inspection runnable and one 1-second
 *   confirmation runnable per pending Reel candidate.
 * - Skips full hierarchy dumps on SeekBar progress ticks.
 * - Never reads or stores raw text/contentDescription strings.
 */
class ReelAccessibilityService : AccessibilityService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())

    private val stateMachine = DetectionStateMachine()
    private val screenDetector = ReelScreenDetector()
    private val transitionDetector = ReelTransitionDetector()
    private val realityCheckEngine = RealityCheckEngine()
    private val clock = SystemClockProvider()

    private lateinit var appPreferences: AppPreferences
    private lateinit var sessionManager: SessionManager
    private lateinit var overlayManager: OverlayManager
    private lateinit var realityCheckStateStore: RealityCheckStateStore
    private lateinit var focusLockManager: FocusLockManager
    private lateinit var focusLockOverlayManager: FocusLockOverlayManager

    @Volatile
    private var currentSettings: UserSettings = UserSettings()

    @Volatile
    private var currentFocusState: FocusState = FocusState()

    @Volatile
    private var lastClassificationCanCount: Boolean = false

    @Volatile
    private var activeTrackedPackage: String? = null

    @Volatile
    private var isShadeVisible: Boolean = false

    @Volatile
    private var lastLoggedYtFingerprint: String? = null

    @Volatile
    private var homeFallbackFiredThisEntry: Boolean = false

    @Volatile
    private var lockScreenLaunchedThisEntry: Boolean = false

    @Volatile
    private var suppressFocusOverlayUntilElapsedMs: Long = 0L

    @Volatile
    private var warningBannerActiveUntilMs: Long = 0L

    private var isSubscribedToInstagramEvents: Boolean = false
    private var screenOffReceiverRegistered: Boolean = false
    private var pendingInspectionRunnable: Runnable? = null
    private var pendingCandidateConfirmRunnable: Runnable? = null
    private var pendingCandidateTimeoutRunnable: Runnable? = null
    private var pendingRealityCheckRunnable: Runnable? = null
    private var pendingCounterLineClearRunnable: Runnable? = null
    private var pendingFocusGraceRunnable: Runnable? = null
    private var pendingCycleBoundaryRunnable: Runnable? = null
    private var pendingLockScreenLaunchRunnable: Runnable? = null

    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_OFF) {
                handleHardExitToIdle()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        appPreferences = AppPreferences(applicationContext)
        val recoveryState = RecoveryState(applicationContext)
        val statsDao = AppDatabase.getInstance(applicationContext).statsDao()
        focusLockManager = FocusLockManager.getInstance(applicationContext)
        sessionManager = SessionManager(
            statsDao = statsDao,
            appPreferences = appPreferences,
            recoveryState = recoveryState,
            clock = clock,
            onActiveTimeFlushed = { activeDeltaMs ->
                if (FocusLockEngine.isTargetPackage(
                        activeTrackedPackage,
                        currentSettings.focusExcludeYouTube
                    ) && activeDeltaMs > 0L
                ) {
                    serviceScope.launch {
                        handleFocusActiveTimeDelta(activeDeltaMs)
                    }
                }
            }
        )
        overlayManager = OverlayManager(this)
        focusLockOverlayManager = FocusLockOverlayManager(
            serviceContext = this,
            onDonePressed = {
                suppressFocusOverlayUntilElapsedMs = clock.elapsedRealtimeMs() + 1_500L
                focusLockOverlayManager.hide(delayAudioReleaseMs = 800L)
                performGlobalAction(GLOBAL_ACTION_HOME)
            },
            onEarnPressed = {
                openFocusActivity(FocusLockActivity.ACTION_START_PUZZLE)
            },
            onEmergencyPressed = {
                openFocusActivity(FocusLockActivity.ACTION_REQUEST_EMERGENCY)
            },
            onSettingsPressed = {
                openSettingsFromLockOverlay()
            }
        )
        realityCheckStateStore = RealityCheckStateStore(applicationContext)
        RealityCheckNotifier.ensureChannel(applicationContext)

        serviceScope.launch {
            sessionManager.recoverAfterRestart()
            currentFocusState = focusLockManager.getReconciledState()
            launch {
                focusLockManager.observeState().collect { fState ->
                    currentFocusState = fState
                    mainHandler.post {
                        syncFocusOverlayForCurrentState()
                    }
                }
            }
            appPreferences.settingsFlow.collect { settings ->
                currentSettings = settings
                sessionManager.setInactivityThresholdSec(settings.inactivityThresholdSec)

                mainHandler.post {
                    if (!settings.realityChecksEnabled) {
                        cancelPendingRealityCheck()
                    }
                    syncFocusOverlayForCurrentState()
                    if (!settings.isTrackingEffective) {
                        handleHardExitToIdle()
                    } else if (!settings.overlayEnabled) {
                        overlayManager.hide()
                    } else if (stateMachine.state == DetectionState.REELS_ACTIVE) {
                        overlayManager.showOrUpdate(
                            count = sessionManager.cachedTodayCount,
                            dailyLimit = settings.dailyLimit,
                            positionPreset = settings.overlayPosition
                        )
                    }
                }
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        registerScreenOffReceiver()
        setInstagramEventSubscription(false)
        LiveDetectionState.updateServiceConnected(true)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        overlayManager.repositionForConfigurationChange()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || !currentSettings.isTrackingEffective) {
            return
        }

        val eventPkg = event.packageName?.toString()
        val eventType = event.eventType

        // While IDLE (neither Instagram nor Instagram Lite is in foreground), subscribe only to
        // window-state changes and discard everything except the package name.
        if (stateMachine.state == DetectionState.IDLE) {
            if (eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
            if (!DetectionSignatures.isSupportedPackage(eventPkg)) return

            activeTrackedPackage = eventPkg
            homeFallbackFiredThisEntry = false
            lockScreenLaunchedThisEntry = false
            stateMachine.onEvent(StateEvent.InstagramOpened)
            setInstagramEventSubscription(true)
            if (FocusLockEngine.isTargetPackage(eventPkg, currentSettings.focusExcludeYouTube)) {
                serviceScope.launch {
                    val fState = focusLockManager.getReconciledState()
                    currentFocusState = fState
                    mainHandler.post {
                        if (FocusLockEngine.isTargetPackage(
                                activeTrackedPackage,
                                currentSettings.focusExcludeYouTube
                            ) && isFocusLockBlockingNow(fState)
                        ) {
                            enforceFocusLockOverlay(fState)
                        }
                    }
                }
            }
            val summary = summarizeEvent(event)
            scheduleInspection(summary, immediate = true)
            return
        }

        // Check notification shade / Quick Settings visibility without leaving Instagram.
        if (eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            updateShadeVisibility()
            return
        }

        // Switching away from Instagram / Instagram Lite (ignore transient system windows & own overlay).
        if (eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            !DetectionSignatures.isSupportedPackage(eventPkg)
        ) {
            if (TransientWindowFilter.isTransient(this, eventPkg, event.isFullScreen, event.className?.toString())) {
                stateMachine.onEvent(StateEvent.TransientWindow)
                if (eventPkg == SystemShadeDetector.SYSTEM_UI_PACKAGE) {
                    updateShadeVisibility()
                }
                return
            }
            handleHardExitToIdle()
            return
        }

        if (!DetectionSignatures.isSupportedPackage(eventPkg)) {
            return
        }

        // Handle direct switch between Instagram, Instagram Lite, and YouTube cleanly.
        if (eventPkg != activeTrackedPackage) {
            cancelPendingCandidateConfirm()
            cancelPendingCandidateTimeout()
            lastClassificationCanCount = false
            homeFallbackFiredThisEntry = false
            lockScreenLaunchedThisEntry = false
            cancelPendingLockScreenLaunch()
            focusLockOverlayManager.hide()
            transitionDetector.resetViewerState()
            overlayManager.hide()
            activeTrackedPackage = eventPkg
            if (FocusLockEngine.isTargetPackage(eventPkg, currentSettings.focusExcludeYouTube) &&
                isFocusLockBlockingNow(currentFocusState)
            ) {
                enforceFocusLockOverlay(currentFocusState)
            }
        }

        val summary = summarizeEvent(event)

        when (eventType) {
            AccessibilityEvent.TYPE_VIEW_SCROLLED -> {
                LiveDetectionState.updateInteraction(formatInteractionShort(summary))
                if (InspectorBridge.isAvailable) {
                    InspectorBridge.onInteractionEvent(applicationContext, summary)
                }

                // Read event.source viewId for Instagram ViewPager and YouTube Shorts RecyclerView, recycling safely.
                val currentPkg = activeTrackedPackage ?: DetectionSignatures.INSTAGRAM_PACKAGE
                val shouldReadSourceId =
                    (currentPkg == DetectionSignatures.INSTAGRAM_PACKAGE &&
                        summary.className in DetectionSignatures.pagerClassNames) ||
                    (currentPkg == DetectionSignatures.YOUTUBE_PACKAGE &&
                        summary.className == DetectionSignatures.YOUTUBE_SHORTS_RECYCLER_CLASS)
                val sourceViewId = if (shouldReadSourceId) {
                    readAndRecycleSourceViewId(event)
                } else {
                    null
                }

                if (stateMachine.state == DetectionState.REELS_ACTIVE && lastClassificationCanCount) {
                    serviceScope.launch {
                        sessionManager.onInteraction()
                        evaluateRealityChecks()
                    }
                    val signal = transitionDetector.onScrollEvent(
                        summary,
                        sourceViewId,
                        currentPkg,
                        clock.elapsedRealtimeMs()
                    )
                    if (InspectorBridge.isAvailable) {
                        InspectorBridge.onTrace(
                            applicationContext,
                            "TRACE_SCROLL",
                            "state=${stateMachine.state} canCount=true src=${sourceViewId ?: "null"} " +
                                "cls=${summary.className?.substringAfterLast('.') ?: "null"} " +
                                "idx=${summary.fromIndex}..${summary.toIndex}/${summary.itemCount} " +
                                "delta=(${summary.scrollDeltaX},${summary.scrollDeltaY}) sig=$signal"
                        )
                    }
                    handleTransitionSignal(signal)
                } else if (InspectorBridge.isAvailable) {
                    InspectorBridge.onTrace(
                        applicationContext,
                        "TRACE_SCROLL",
                        "SKIPPED state=${stateMachine.state} canCount=$lastClassificationCanCount " +
                            "src=${sourceViewId ?: "null"} " +
                            "cls=${summary.className?.substringAfterLast('.') ?: "null"} " +
                            "idx=${summary.fromIndex}..${summary.toIndex}/${summary.itemCount} " +
                            "delta=(${summary.scrollDeltaX},${summary.scrollDeltaY})"
                    )
                }

                scheduleInspection(summary, immediate = false)
            }

            AccessibilityEvent.TYPE_VIEW_CLICKED,
            AccessibilityEvent.TYPE_VIEW_SELECTED -> {
                LiveDetectionState.updateInteraction(formatInteractionShort(summary))
                if (InspectorBridge.isAvailable) {
                    InspectorBridge.onInteractionEvent(applicationContext, summary)
                }
                if (stateMachine.state == DetectionState.REELS_ACTIVE) {
                    serviceScope.launch {
                        sessionManager.onInteraction()
                        evaluateRealityChecks()
                    }
                }
                scheduleInspection(summary, immediate = false)
            }

            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                if (InspectorBridge.isAvailable) {
                    InspectorBridge.onInteractionEvent(applicationContext, summary)
                }
                scheduleInspection(summary, immediate = true)
            }

            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> {
                // Skip full hierarchy inspections on high-frequency SeekBar video ticks (~3x/sec),
                // but pass duration changes to the transition detector so Instagram Auto-scroll
                // advances count even when VIEW_SCROLLED is not emitted.
                if (summary.className == DetectionSignatures.SEEK_BAR_CLASS_NAME) {
                    if (InspectorBridge.isAvailable) {
                        InspectorBridge.onInteractionEvent(applicationContext, summary)
                    }
                    if (stateMachine.state == DetectionState.REELS_ACTIVE &&
                        lastClassificationCanCount &&
                        activeTrackedPackage == DetectionSignatures.INSTAGRAM_PACKAGE &&
                        summary.itemCount > 0
                    ) {
                        val signal = transitionDetector.onSeekBarDurationChanged(
                            summary.itemCount,
                            clock.elapsedRealtimeMs()
                        )
                        handleTransitionSignal(signal)
                    }
                    return
                }
                scheduleInspection(summary, immediate = false)
            }
        }
    }

    override fun onInterrupt() {
        handleHardExitToIdle()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        cleanup()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        cleanup()
        overlayManager.destroy()
        focusLockOverlayManager.destroy()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun handleHardExitToIdle() {
        cancelPendingInspection()
        cancelPendingCandidateConfirm()
        cancelPendingCandidateTimeout()
        cancelPendingRealityCheck()
        cancelFocusTimers()
        val wasTrackedTarget = FocusLockEngine.isTargetPackage(
            activeTrackedPackage,
            currentSettings.focusExcludeYouTube
        )
        lastClassificationCanCount = false
        activeTrackedPackage = null
        isShadeVisible = false
        homeFallbackFiredThisEntry = false
        lockScreenLaunchedThisEntry = false
        suppressFocusOverlayUntilElapsedMs = 0L
        lastLoggedYtFingerprint = null
        transitionDetector.resetViewerState()
        stateMachine.onEvent(StateEvent.InstagramLeft)
        setInstagramEventSubscription(false)
        overlayManager.hide()
        focusLockOverlayManager.hide(delayAudioReleaseMs = 700L)
        LiveDetectionState.resetToIdle()
        serviceScope.launch {
            sessionManager.onSessionHardClose()
            discardPendingRealityChecks()
            if (wasTrackedTarget) {
                val updated = focusLockManager.onGraceEndedEarly()
                currentFocusState = updated
            }
        }
    }

    private fun cleanup() {
        cancelPendingInspection()
        cancelPendingCandidateConfirm()
        cancelPendingCandidateTimeout()
        cancelPendingRealityCheck()
        cancelFocusTimers()
        unregisterScreenOffReceiver()
        overlayManager.hide()
        focusLockOverlayManager.hide()
        activeTrackedPackage = null
        isShadeVisible = false
        homeFallbackFiredThisEntry = false
        lockScreenLaunchedThisEntry = false
        transitionDetector.resetViewerState()
        stateMachine.reset()
        LiveDetectionState.updateServiceConnected(false)
    }

    private fun scheduleInspection(event: EventSummary, immediate: Boolean) {
        cancelPendingInspection()
        val runnable = Runnable {
            pendingInspectionRunnable = null
            if (!currentSettings.isTrackingEffective || stateMachine.state == DetectionState.IDLE) {
                return@Runnable
            }
            inspectCurrentWindow(event)
        }
        pendingInspectionRunnable = runnable
        val delayMs = if (immediate) 0L else DetectionSignatures.CONTENT_EVENT_DEBOUNCE_MS
        mainHandler.postDelayed(runnable, delayMs)
    }

    private fun cancelPendingInspection() {
        pendingInspectionRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingInspectionRunnable = null
    }

    private fun inspectCurrentWindow(event: EventSummary) {
        val metrics = readScreenMetrics()
        val rootSnapshot = captureRootSnapshot()
        val result = screenDetector.classify(rootSnapshot, metrics, event)
        val prevCanCount = lastClassificationCanCount
        lastClassificationCanCount = result.canCount

        val prevState = stateMachine.state

        when (result.classification) {
            ScreenClassification.POSSIBLE_OVERLAY_SHEET -> {
                val transition = stateMachine.onEvent(StateEvent.SheetOpened)
                if (transition.changed && transition.currentState == DetectionState.PAUSED) {
                    cancelPendingCandidateConfirm()
                    cancelPendingRealityCheck()
                    overlayManager.hide()
                    serviceScope.launch { sessionManager.onPausedForSheet() }
                }
            }

            ScreenClassification.POSSIBLE_REELS -> {
                if (prevState == DetectionState.PAUSED) {
                    stateMachine.onEvent(StateEvent.SheetClosed)
                    serviceScope.launch {
                        sessionManager.onResumedFromPause()
                        val count = sessionManager.cachedTodayCount
                        mainHandler.post { updateOverlayIfAllowed(count) }
                        evaluateRealityChecks()
                    }
                } else if (prevState == DetectionState.INSTAGRAM_ACTIVE || prevState == DetectionState.IDLE) {
                    stateMachine.onEvent(StateEvent.ReelsSignalDetected)
                    if (result.canCount) {
                        cancelPendingCandidateTimeout()
                        stateMachine.onEvent(StateEvent.CandidateConfirmed)
                        onConfirmedEnterReels()
                    } else {
                        scheduleCandidateTimeout()
                    }
                } else if (prevState == DetectionState.REELS_CANDIDATE) {
                    if (result.canCount) {
                        cancelPendingCandidateTimeout()
                        stateMachine.onEvent(StateEvent.CandidateConfirmed)
                        onConfirmedEnterReels()
                    }
                }
            }

            ScreenClassification.POSSIBLE_HOME_FEED -> {
                if (prevState == DetectionState.REELS_CANDIDATE) {
                    cancelPendingCandidateTimeout()
                    stateMachine.onEvent(StateEvent.CandidateRejected)
                } else if (prevState == DetectionState.REELS_ACTIVE || prevState == DetectionState.PAUSED) {
                    leaveReelsToInstagramActive()
                }
            }

            ScreenClassification.NOT_INSTAGRAM -> {
                handleHardExitToIdle()
                return
            }

            ScreenClassification.UNKNOWN -> {
                if (prevState == DetectionState.REELS_CANDIDATE) {
                    scheduleCandidateTimeout()
                }
            }
        }

        LiveDetectionState.updateDetection(stateMachine.state, result)

        if (InspectorBridge.isAvailable &&
            (stateMachine.state != prevState || result.canCount != prevCanCount)
        ) {
            InspectorBridge.onTrace(
                applicationContext,
                "TRACE_STATE",
                "pkg=${rootSnapshot?.packageName ?: activeTrackedPackage ?: "null"} $prevState->${stateMachine.state} " +
                    "canCount=$prevCanCount->${result.canCount} cls=${result.classification} " +
                    "conf=${result.confidence} sig=${result.matchedSignals.joinToString("; ")}"
            )
        }

        // YouTube Shorts fallback when reel_recycler omits VIEW_SCROLLED events on swipe.
        if (rootSnapshot?.packageName == DetectionSignatures.YOUTUBE_PACKAGE &&
            stateMachine.state == DetectionState.REELS_ACTIVE &&
            result.canCount
        ) {
            val fp = screenDetector.extractYouTubeShortFingerprint(rootSnapshot, metrics)
            val fpSignal = transitionDetector.onYouTubeContentFingerprint(
                fp,
                clock.elapsedRealtimeMs()
            )
            if (InspectorBridge.isAvailable && fp != null && fp != lastLoggedYtFingerprint) {
                lastLoggedYtFingerprint = fp
                InspectorBridge.onTrace(
                    applicationContext,
                    "TRACE_YT_FP",
                    "fp=$fp sig=$fpSignal"
                )
            }
            if (fpSignal != TransitionSignal.Unchanged) {
                serviceScope.launch {
                    sessionManager.onInteraction()
                    evaluateRealityChecks()
                }
                handleTransitionSignal(fpSignal)
            }
        }

        if (InspectorBridge.isAvailable) {
            InspectorBridge.onInstagramEvent(
                context = applicationContext,
                event = event,
                detectionResult = result,
                screenMetrics = metrics,
                rootProvider = { rootSnapshot }
            )
        }
    }

    private suspend fun handleFocusActiveTimeDelta(activeDeltaMs: Long) {
        val result = focusLockManager.onActiveReelsTimeDelta(activeDeltaMs)
        currentFocusState = result.state
        mainHandler.post {
            if (result.emitWarning) {
                showFocusWarning()
            }
            val stateEnum = FocusLockState.fromName(result.state.currentState)
            if (stateEnum == FocusLockState.PENDING_LOCK) {
                scheduleFocusGraceExpiry(result.state.graceRemaining)
            } else {
                cancelFocusGraceTimer()
            }
            scheduleCycleBoundaryCheck()
            syncFocusOverlayForCurrentState()
        }
    }

    private fun showFocusWarning() {
        val msg = getString(R.string.focus_lock_warning_5m)
        warningBannerActiveUntilMs = clock.elapsedRealtimeMs() + 4_000L
        if (currentSettings.overlayEnabled && stateMachine.state == DetectionState.REELS_ACTIVE) {
            overlayManager.showOrUpdate(
                count = sessionManager.cachedTodayCount,
                dailyLimit = currentSettings.dailyLimit,
                positionPreset = currentSettings.overlayPosition,
                realityCheckLine = msg
            )
            scheduleCounterLineClear()
        }
    }

    private fun isFocusLockBlockingNow(fState: FocusState): Boolean {
        return fState.focusLockEnabled &&
            fState.consentVersion >= FocusState.CURRENT_FOCUS_CONSENT_VERSION &&
            FocusLockState.fromName(fState.currentState).isInstagramLocked
    }

    private fun syncFocusOverlayForCurrentState() {
        val fState = currentFocusState
        val onTargetApp = FocusLockEngine.isTargetPackage(
            activeTrackedPackage,
            currentSettings.focusExcludeYouTube
        )
        if (onTargetApp && isFocusLockBlockingNow(fState) && !isShadeVisible) {
            enforceFocusLockOverlay(fState)
        } else {
            focusLockOverlayManager.hide()
        }
    }

    private fun enforceFocusLockOverlay(fState: FocusState) {
        if (isShadeVisible || focusLockOverlayManager.isInCallOrRinging()) {
            cancelPendingLockScreenLaunch()
            focusLockOverlayManager.hide()
            return
        }
        if (clock.elapsedRealtimeMs() < suppressFocusOverlayUntilElapsedMs) {
            return
        }
        overlayManager.hide()
        val attached = focusLockOverlayManager.showOrUpdate(
            state = fState,
            nowWallMs = clock.wallClockMs(),
            lockedPackage = activeTrackedPackage
        )
        if (!attached) {
            // Section 8 safety fallback: invoke GLOBAL_ACTION_HOME at most ONCE per foreground entry.
            if (!homeFallbackFiredThisEntry) {
                homeFallbackFiredThisEntry = true
                performGlobalAction(GLOBAL_ACTION_HOME)
                serviceScope.launch { focusLockManager.setOverlayFallbackActive(true) }
            }
            return
        }
        if (fState.overlayFallbackActive) {
            serviceScope.launch { focusLockManager.setOverlayFallbackActive(false) }
        }
        // Pause media immediately and bring the real ScrollLess FocusLockActivity to the front
        // so Android calls onPause()/onStop() on Instagram/Lite/YouTube and ACTUALLY stops
        // background Reels/Shorts playback and audio.
        if (!lockScreenLaunchedThisEntry) {
            lockScreenLaunchedThisEntry = true
            focusLockOverlayManager.pausePlaybackBehindOverlay()
            val delayMs = if (activeTrackedPackage == DetectionSignatures.YOUTUBE_PACKAGE) 200L else 100L
            scheduleLockScreenLaunch(delayMs)
        }
    }

    private fun scheduleLockScreenLaunch(delayMs: Long) {
        cancelPendingLockScreenLaunch()
        val runnable = Runnable {
            pendingLockScreenLaunchRunnable = null
            val pkg = activeTrackedPackage ?: return@Runnable
            if (!FocusLockEngine.isTargetPackage(pkg, currentSettings.focusExcludeYouTube)) return@Runnable
            if (!isFocusLockBlockingNow(currentFocusState)) return@Runnable
            if (isShadeVisible || focusLockOverlayManager.isInCallOrRinging()) return@Runnable
            if (clock.elapsedRealtimeMs() < suppressFocusOverlayUntilElapsedMs) return@Runnable
            openFocusActivity(action = null, handoffDelayMs = 150L)
        }
        pendingLockScreenLaunchRunnable = runnable
        mainHandler.postDelayed(runnable, delayMs)
    }

    private fun cancelPendingLockScreenLaunch() {
        pendingLockScreenLaunchRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingLockScreenLaunchRunnable = null
    }

    private fun scheduleFocusGraceExpiry(delayMs: Long) {
        cancelFocusGraceTimer()
        val safeDelay = delayMs.coerceIn(1_000L, FocusState.GRACE_DURATION_MS)
        val runnable = Runnable {
            pendingFocusGraceRunnable = null
            serviceScope.launch {
                val updated = focusLockManager.onGraceTimerFired()
                currentFocusState = updated
                mainHandler.post { syncFocusOverlayForCurrentState() }
            }
        }
        pendingFocusGraceRunnable = runnable
        mainHandler.postDelayed(runnable, safeDelay)
    }

    private fun cancelFocusGraceTimer() {
        pendingFocusGraceRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingFocusGraceRunnable = null
    }

    private fun scheduleCycleBoundaryCheck() {
        pendingCycleBoundaryRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingCycleBoundaryRunnable = null
        if (!currentFocusState.focusLockEnabled || stateMachine.state != DetectionState.REELS_ACTIVE) return
        val nowWall = clock.wallClockMs()
        val nextReset = FocusLockEngine.computeNextResetWallMs(nowWall, clock.zoneId())
        val delay = (nextReset - nowWall).coerceAtLeast(1_000L)
        if (delay > 24L * 3600_000L) return
        val runnable = Runnable {
            pendingCycleBoundaryRunnable = null
            serviceScope.launch {
                val updated = focusLockManager.getReconciledState()
                currentFocusState = updated
                mainHandler.post { syncFocusOverlayForCurrentState() }
            }
        }
        pendingCycleBoundaryRunnable = runnable
        mainHandler.postDelayed(runnable, delay)
    }

    private fun cancelFocusTimers() {
        cancelFocusGraceTimer()
        cancelPendingLockScreenLaunch()
        pendingCycleBoundaryRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingCycleBoundaryRunnable = null
    }

    private fun openSettingsFromLockOverlay() {
        cancelPendingLockScreenLaunch()
        // Suppress overlay re-attachment while SettingsActivity opens so a single tap always works.
        suppressFocusOverlayUntilElapsedMs = clock.elapsedRealtimeMs() + 1_800L
        try {
            startActivity(
                Intent(this, SettingsActivity::class.java)
                    .addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_CLEAR_TOP or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP
                    )
            )
        } catch (_: Exception) {
            // Safe ignore if activity launch is blocked.
        }
        // Keep overlay shielding briefly during transition (zero flicker back to Instagram),
        // then remove while holding audio focus so background Reels remain paused.
        focusLockOverlayManager.hideWithHandoff(hideDelayMs = 150L, audioReleaseDelayMs = 800L)
    }

    private fun openFocusActivity(action: String?, handoffDelayMs: Long = 150L) {
        cancelPendingLockScreenLaunch()
        val pkg = activeTrackedPackage
        suppressFocusOverlayUntilElapsedMs = clock.elapsedRealtimeMs() + 1_800L
        try {
            val intent = Intent(this, FocusLockActivity::class.java)
                .putExtra(FocusLockActivity.EXTRA_TARGET_PACKAGE, pkg)
                .addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP
                )
            if (action != null) {
                intent.putExtra(FocusLockActivity.EXTRA_ACTION, action)
            }
            startActivity(intent)
        } catch (_: Exception) {
            // Safe ignore if Android blocks activity launch.
        }
        focusLockOverlayManager.hideWithHandoff(hideDelayMs = handoffDelayMs, audioReleaseDelayMs = 800L)
    }

    private fun onConfirmedEnterReels() {
        serviceScope.launch {
            sessionManager.onEnteredReels()
            val count = sessionManager.cachedTodayCount
            mainHandler.post {
                updateOverlayIfAllowed(count)
                val initial = transitionDetector.onReelsEntered()
                handleTransitionSignal(initial)
            }
        }
    }

    private fun leaveReelsToInstagramActive() {
        cancelPendingCandidateConfirm()
        cancelPendingCandidateTimeout()
        cancelPendingRealityCheck()
        val wasTrackedTarget = FocusLockEngine.isTargetPackage(
            activeTrackedPackage,
            currentSettings.focusExcludeYouTube
        )
        lastClassificationCanCount = false
        lastLoggedYtFingerprint = null
        transitionDetector.resetViewerState()
        stateMachine.onEvent(StateEvent.ReelsClosed)
        overlayManager.hide()
        serviceScope.launch {
            sessionManager.onLeftReels()
            discardPendingRealityChecks()
            if (wasTrackedTarget) {
                val updated = focusLockManager.onGraceEndedEarly()
                currentFocusState = updated
                mainHandler.post { syncFocusOverlayForCurrentState() }
            }
        }
    }

    private fun handleTransitionSignal(signal: TransitionSignal) {
        when (signal) {
            is TransitionSignal.InitialReel -> scheduleReelConfirmation(signal.reelKey)
            is TransitionSignal.NewReel -> {
                scheduleReelConfirmation(signal.reelKey)
                // Section 7: confirmed swipe ends PENDING_LOCK grace immediately.
                if (FocusLockEngine.isTargetPackage(
                        activeTrackedPackage,
                        currentSettings.focusExcludeYouTube
                    ) &&
                    FocusLockState.fromName(currentFocusState.currentState) == FocusLockState.PENDING_LOCK
                ) {
                    serviceScope.launch {
                        val updated = focusLockManager.onGraceEndedEarly()
                        currentFocusState = updated
                        mainHandler.post { syncFocusOverlayForCurrentState() }
                    }
                }
            }
            is TransitionSignal.BackwardOrSeen -> {
                cancelPendingCandidateConfirm()
                sessionManager.cancelPendingReel()
            }
            TransitionSignal.Unchanged -> Unit
        }
    }

    private fun scheduleReelConfirmation(reelKey: String) {
        cancelPendingCandidateConfirm()
        val shouldSchedule = sessionManager.registerReelCandidate(reelKey)
        if (!shouldSchedule) {
            if (InspectorBridge.isAvailable) {
                InspectorBridge.onTrace(
                    applicationContext,
                    "TRACE_CONFIRM",
                    "SKIPPED_REGISTER key=$reelKey"
                )
            }
            return
        }
        if (InspectorBridge.isAvailable) {
            InspectorBridge.onTrace(
                applicationContext,
                "TRACE_CONFIRM",
                "SCHEDULED key=$reelKey dwell=${DetectionSignatures.MIN_REEL_DWELL_MS}ms"
            )
        }

        val runnable = Runnable {
            pendingCandidateConfirmRunnable = null
            if (!currentSettings.isTrackingEffective ||
                stateMachine.state != DetectionState.REELS_ACTIVE ||
                !lastClassificationCanCount
            ) {
                if (InspectorBridge.isAvailable) {
                    InspectorBridge.onTrace(
                        applicationContext,
                        "TRACE_CONFIRM",
                        "ABORTED key=$reelKey state=${stateMachine.state} canCount=$lastClassificationCanCount"
                    )
                }
                sessionManager.cancelPendingReel()
                return@Runnable
            }
            serviceScope.launch {
                val updatedCount = sessionManager.confirmReelCandidate(reelKey)
                if (InspectorBridge.isAvailable) {
                    InspectorBridge.onTrace(
                        applicationContext,
                        "TRACE_CONFIRM",
                        "RESULT key=$reelKey newCount=$updatedCount"
                    )
                }
                if (updatedCount != null) {
                    mainHandler.post { updateOverlayIfAllowed(updatedCount) }
                    evaluateRealityChecks()
                }
            }
        }
        pendingCandidateConfirmRunnable = runnable
        mainHandler.postDelayed(runnable, DetectionSignatures.MIN_REEL_DWELL_MS)
    }

    private suspend fun evaluateRealityChecks() {
        val settings = currentSettings
        if (!settings.isTrackingEffective ||
            !settings.realityChecksEnabled ||
            stateMachine.state != DetectionState.REELS_ACTIVE
        ) {
            return
        }

        val (todayReels, todayActiveMs) = sessionManager.getTodaySnapshot()
        val storedState = realityCheckStateStore.readState()
        val canShowCounter = settings.overlayEnabled
        val canShowNotification =
            RealityCheckNotifier.checkPermissionState(applicationContext) ==
                RealityCheckNotifier.PermissionState.ALLOWED

        val (newState, decision) = realityCheckEngine.evaluate(
            currentState = storedState,
            enabled = settings.realityChecksEnabled,
            todayIso = clock.localDate().toString(),
            todayReelsCount = todayReels,
            todayActiveDurationMs = todayActiveMs,
            nowElapsedMs = clock.elapsedRealtimeMs(),
            nowWallClockMs = clock.wallClockMs(),
            isReelsActive = stateMachine.state == DetectionState.REELS_ACTIVE,
            isTrackingEnabled = settings.isTrackingEffective,
            canShowCounterLine = canShowCounter,
            canShowNotification = canShowNotification
        )

        when (decision) {
            RealityCheckDecision.None -> {
                if (newState != storedState) {
                    realityCheckStateStore.saveState(newState)
                }
                mainHandler.post { cancelPendingRealityCheck() }
            }

            is RealityCheckDecision.Deferred -> {
                realityCheckStateStore.saveState(newState)
                mainHandler.post { scheduleDeferredRealityCheck(decision.delayMs) }
            }

            is RealityCheckDecision.Deliver -> {
                // Save immediately so restarts cannot duplicate this delivery.
                realityCheckStateStore.saveState(newState)

                if (decision.showNotification) {
                    RealityCheckNotifier.showRealityCheckNotification(
                        context = applicationContext,
                        delivery = decision
                    )
                }

                mainHandler.post {
                    cancelPendingRealityCheck()
                    // Section 7: Focus Lock "5 minutes left" warning has higher priority than Reality Checks.
                    if (clock.elapsedRealtimeMs() < warningBannerActiveUntilMs) {
                        return@post
                    }
                    if (decision.showCounterLine &&
                        currentSettings.overlayEnabled &&
                        stateMachine.state == DetectionState.REELS_ACTIVE
                    ) {
                        val line = RealityCheckNotifier.getCounterLine(
                            applicationContext,
                            decision.category
                        )
                        overlayManager.showOrUpdate(
                            count = sessionManager.cachedTodayCount,
                            dailyLimit = currentSettings.dailyLimit,
                            positionPreset = currentSettings.overlayPosition,
                            realityCheckLine = line
                        )
                        scheduleCounterLineClear()
                    }
                }
            }
        }
    }

    private suspend fun discardPendingRealityChecks() {
        val current = realityCheckStateStore.readState()
        val updated = realityCheckEngine.discardPendingAsUsed(current, clock.localDate().toString())
        if (updated != current) {
            realityCheckStateStore.saveState(updated)
        }
    }

    private fun scheduleCounterLineClear() {
        cancelPendingCounterLineClear()
        val runnable = Runnable {
            pendingCounterLineClearRunnable = null
            overlayManager.setRealityCheckLine(null)
        }
        pendingCounterLineClearRunnable = runnable
        mainHandler.postDelayed(runnable, RealityCheckEngine.COUNTER_LINE_DURATION_MS)
    }

    private fun cancelPendingCounterLineClear() {
        pendingCounterLineClearRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingCounterLineClearRunnable = null
    }

    private fun scheduleDeferredRealityCheck(delayMs: Long) {
        cancelPendingRealityCheck()
        if (!currentSettings.realityChecksEnabled ||
            !currentSettings.isTrackingEffective ||
            stateMachine.state != DetectionState.REELS_ACTIVE
        ) {
            return
        }
        val runnable = Runnable {
            pendingRealityCheckRunnable = null
            if (!currentSettings.realityChecksEnabled ||
                !currentSettings.isTrackingEffective ||
                stateMachine.state != DetectionState.REELS_ACTIVE
            ) {
                return@Runnable
            }
            serviceScope.launch { evaluateRealityChecks() }
        }
        pendingRealityCheckRunnable = runnable
        mainHandler.postDelayed(runnable, delayMs.coerceAtLeast(1_000L))
    }

    private fun cancelPendingRealityCheck() {
        pendingRealityCheckRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingRealityCheckRunnable = null
        cancelPendingCounterLineClear()
    }

    private fun cancelPendingCandidateConfirm() {
        pendingCandidateConfirmRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingCandidateConfirmRunnable = null
    }

    private fun scheduleCandidateTimeout() {
        if (pendingCandidateTimeoutRunnable != null) return
        val runnable = Runnable {
            pendingCandidateTimeoutRunnable = null
            if (stateMachine.state == DetectionState.REELS_CANDIDATE) {
                stateMachine.onEvent(StateEvent.CandidateTimedOut)
            }
        }
        pendingCandidateTimeoutRunnable = runnable
        mainHandler.postDelayed(runnable, DetectionSignatures.CANDIDATE_TIMEOUT_MS)
    }

    private fun cancelPendingCandidateTimeout() {
        pendingCandidateTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingCandidateTimeoutRunnable = null
    }

    private fun updateOverlayIfAllowed(count: Int) {
        val settings = currentSettings
        if (settings.isTrackingEffective &&
            settings.overlayEnabled &&
            stateMachine.state == DetectionState.REELS_ACTIVE
        ) {
            overlayManager.showOrUpdate(
                count = count,
                dailyLimit = settings.dailyLimit,
                positionPreset = settings.overlayPosition
            )
            overlayManager.setTemporarilyHidden(isShadeVisible)
        } else {
            overlayManager.hide()
        }
    }

    /**
     * Hides the counter over the Android notification shade or Quick Settings panel
     * using View visibility (no removeView/addView flicker) and pauses active-time
     * accumulation without resetting the Reel count or session.
     */
    private fun updateShadeVisibility() {
        val shadeNowOpen = isNotificationShadeOpen()
        if (shadeNowOpen == isShadeVisible) return
        isShadeVisible = shadeNowOpen

        if (shadeNowOpen) {
            cancelPendingRealityCheck()
            overlayManager.setTemporarilyHidden(true)
            focusLockOverlayManager.hide()
            if (stateMachine.state == DetectionState.REELS_ACTIVE) {
                serviceScope.launch { sessionManager.onPausedForSheet() }
            }
        } else {
            if (isFocusLockBlockingNow(currentFocusState) &&
                FocusLockEngine.isTargetPackage(
                    activeTrackedPackage,
                    currentSettings.focusExcludeYouTube
                )
            ) {
                enforceFocusLockOverlay(currentFocusState)
            } else if (stateMachine.state == DetectionState.REELS_ACTIVE &&
                currentSettings.isTrackingEffective
            ) {
                if (currentSettings.overlayEnabled) {
                    overlayManager.setTemporarilyHidden(false)
                }
                serviceScope.launch {
                    sessionManager.onResumedFromPause()
                    evaluateRealityChecks()
                }
            }
        }
    }

    private fun isNotificationShadeOpen(): Boolean {
        return try {
            val metrics = readScreenMetrics()
            if (metrics.widthPx <= 0 || metrics.heightPx <= 0) return false
            val rect = Rect()
            for (window in windows) {
                if (window.type != AccessibilityWindowInfo.TYPE_SYSTEM) continue
                window.getBoundsInScreen(rect)
                val root = window.root
                val pkg = root?.packageName?.toString()
                if (root != null) recycleCompat(root)
                if (SystemShadeDetector.isShadeCoveringScreen(
                        packageName = pkg,
                        bounds = NodeBounds(rect.left, rect.top, rect.right, rect.bottom),
                        metrics = metrics
                    )
                ) {
                    return true
                }
            }
            false
        } catch (_: Exception) {
            // Fail gracefully without affecting Reel detection or counting.
            false
        }
    }

    private fun setInstagramEventSubscription(active: Boolean) {
        if (isSubscribedToInstagramEvents == active) return
        val info = serviceInfo ?: return
        if (active) {
            info.eventTypes =
                AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or
                AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED or
                AccessibilityEvent.TYPE_WINDOWS_CHANGED or
                AccessibilityEvent.TYPE_VIEW_SCROLLED or
                AccessibilityEvent.TYPE_VIEW_CLICKED or
                AccessibilityEvent.TYPE_VIEW_SELECTED
            info.flags = AccessibilityServiceInfo.DEFAULT or
                AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or
                AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            info.notificationTimeout = 100L
        } else {
            info.eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
            info.flags = AccessibilityServiceInfo.DEFAULT
            info.notificationTimeout = 100L
        }
        info.packageNames = null
        serviceInfo = info
        isSubscribedToInstagramEvents = active
    }

    private fun readAndRecycleSourceViewId(event: AccessibilityEvent): String? {
        val source = try {
            event.source
        } catch (_: Exception) {
            null
        } ?: return null
        return try {
            source.viewIdResourceName
        } finally {
            recycleCompat(source)
        }
    }

    private fun captureRootSnapshot(): NodeSnapshot? {
        val root = try {
            rootInActiveWindow
        } catch (_: Exception) {
            null
        } ?: return null

        val counter = intArrayOf(0)
        return try {
            snapshotNode(root, depth = 0, counter = counter)
        } finally {
            recycleCompat(root)
        }
    }

    private fun snapshotNode(
        node: AccessibilityNodeInfo,
        depth: Int,
        counter: IntArray
    ): NodeSnapshot {
        counter[0] += 1
        val rect = Rect()
        node.getBoundsInScreen(rect)

        val collectionInfo = node.collectionInfo?.let {
            NodeCollectionInfo(
                rowCount = it.rowCount,
                columnCount = it.columnCount,
                hierarchical = it.isHierarchical
            )
        }

        val reportedChildren = node.childCount
        val children = if (
            depth < DetectionSignatures.MAX_TRAVERSAL_DEPTH &&
            counter[0] < DetectionSignatures.MAX_TRAVERSAL_NODES &&
            reportedChildren > 0
        ) {
            val list = ArrayList<NodeSnapshot>(reportedChildren.coerceAtMost(32))
            for (i in 0 until reportedChildren) {
                if (counter[0] >= DetectionSignatures.MAX_TRAVERSAL_NODES) break
                val child = node.getChild(i) ?: continue
                try {
                    list.add(snapshotNode(child, depth + 1, counter))
                } finally {
                    recycleCompat(child)
                }
            }
            list
        } else {
            emptyList()
        }

        // Strict privacy rule: read ONLY lengths, never copy raw text strings into memory.
        val textLen = node.text?.length ?: 0
        val descLen = node.contentDescription?.length ?: 0
        val hintLen = node.hintText?.length ?: 0
        val stateLen = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            node.stateDescription?.length ?: 0
        } else {
            0
        }
        val paneLen = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            node.paneTitle?.length ?: 0
        } else {
            0
        }
        val errorLen = node.error?.length ?: 0
        val tooltipLen = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            node.tooltipText?.length ?: 0
        } else {
            0
        }

        @Suppress("DEPRECATION")
        val checked = node.isChecked

        return NodeSnapshot(
            depth = depth,
            className = node.className?.toString() ?: "unknown",
            viewId = node.viewIdResourceName,
            packageName = node.packageName?.toString(),
            bounds = NodeBounds(rect.left, rect.top, rect.right, rect.bottom),
            isScrollable = node.isScrollable,
            isClickable = node.isClickable,
            isLongClickable = node.isLongClickable,
            isSelected = node.isSelected,
            isFocused = node.isFocused,
            isVisibleToUser = node.isVisibleToUser,
            isCheckable = node.isCheckable,
            isChecked = checked,
            isEnabled = node.isEnabled,
            textLength = textLen,
            contentDescriptionLength = descLen,
            hintTextLength = hintLen,
            stateDescriptionLength = stateLen,
            paneTitleLength = paneLen,
            errorLength = errorLen,
            tooltipTextLength = tooltipLen,
            collectionInfo = collectionInfo,
            reportedChildCount = reportedChildren,
            children = children
        )
    }

    private fun summarizeEvent(event: AccessibilityEvent): EventSummary {
        val scrollDeltaX = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) event.scrollDeltaX else 0
        val scrollDeltaY = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) event.scrollDeltaY else 0
        return EventSummary(
            eventType = event.eventType,
            eventTypeName = eventTypeName(event.eventType),
            packageName = event.packageName?.toString(),
            className = event.className?.toString(),
            windowId = event.windowId,
            fromIndex = event.fromIndex,
            toIndex = event.toIndex,
            itemCount = event.itemCount,
            scrollX = event.scrollX,
            scrollY = event.scrollY,
            scrollDeltaX = scrollDeltaX,
            scrollDeltaY = scrollDeltaY,
            textItemCount = event.text.size,
            hasContentDescription = !event.contentDescription.isNullOrEmpty(),
            eventTimeMs = event.eventTime
        )
    }

    private fun eventTypeName(type: Int): String = when (type) {
        AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> "WINDOW_STATE_CHANGED"
        AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> "WINDOW_CONTENT_CHANGED"
        AccessibilityEvent.TYPE_VIEW_SCROLLED -> "VIEW_SCROLLED"
        AccessibilityEvent.TYPE_VIEW_CLICKED -> "VIEW_CLICKED"
        AccessibilityEvent.TYPE_VIEW_SELECTED -> "VIEW_SELECTED"
        else -> "EVENT_$type"
    }

    private fun formatInteractionShort(event: EventSummary): String {
        val extra = when {
            event.itemCount > 0 -> " idx=${event.fromIndex}..${event.toIndex}/${event.itemCount}"
            event.scrollDeltaY != 0 || event.scrollDeltaX != 0 ->
                " delta=(${event.scrollDeltaX},${event.scrollDeltaY})"
            else -> ""
        }
        return "${event.eventTypeName} (${event.className?.substringAfterLast('.') ?: "?"})$extra"
    }

    private fun readScreenMetrics(): ScreenMetrics {
        val wm = getSystemService(Context.WINDOW_SERVICE) as? WindowManager
            ?: return ScreenMetrics(0, 0)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.currentWindowMetrics.bounds
            ScreenMetrics(bounds.width(), bounds.height())
        } else {
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(dm)
            ScreenMetrics(dm.widthPixels, dm.heightPixels)
        }
    }

    private fun recycleCompat(node: AccessibilityNodeInfo) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            @Suppress("DEPRECATION")
            node.recycle()
        }
    }

    private fun registerScreenOffReceiver() {
        if (screenOffReceiverRegistered) return
        val filter = IntentFilter(Intent.ACTION_SCREEN_OFF)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(screenOffReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(screenOffReceiver, filter)
        }
        screenOffReceiverRegistered = true
    }

    private fun unregisterScreenOffReceiver() {
        if (!screenOffReceiverRegistered) return
        try {
            unregisterReceiver(screenOffReceiver)
        } catch (_: IllegalArgumentException) {
            // Already unregistered.
        }
        screenOffReceiverRegistered = false
    }
}
