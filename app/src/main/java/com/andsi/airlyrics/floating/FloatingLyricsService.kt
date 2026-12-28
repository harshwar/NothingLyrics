package com.andsi.airlyrics.floating

import com.andsi.airlyrics.lyrics.LyricsSearchCoordinator
import com.andsi.airlyrics.core.model.SongIdentity
import android.app.Activity
import android.app.Application
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import android.content.Intent
import android.graphics.Color
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.andsi.airlyrics.R
import com.andsi.airlyrics.core.color.AirColorUtils
import com.andsi.airlyrics.core.model.LyricsSettings
import com.andsi.airlyrics.design.theme.ThemeStateHolder
import com.andsi.airlyrics.displayscope.DisplayScopeBlockReason
import com.andsi.airlyrics.displayscope.DisplayScopeMonitor
import com.andsi.airlyrics.feedback.AirFeedback
import com.andsi.airlyrics.feedback.ToastAirFeedback
import com.andsi.airlyrics.lyrics.LyricsChangedBroadcast
import com.andsi.airlyrics.lyrics.LyricsLookupCancellationToken
import com.andsi.airlyrics.lyrics.LyricsLookupRunner
import com.andsi.airlyrics.lyrics.LyricsProviderResult
import com.andsi.airlyrics.lyrics.LyricsRepository
import com.andsi.airlyrics.media.CurrentMediaBroadcast
import com.andsi.airlyrics.media.displayText
import com.andsi.airlyrics.media.MediaSourceStore
import com.andsi.airlyrics.media.PlaybackClock
import com.andsi.airlyrics.media.model.CurrentMediaInfo
import com.andsi.airlyrics.settings.store.AppSettingsStore
import com.andsi.airlyrics.settings.store.FloatingLyricsStyleStore
import com.andsi.airlyrics.settings.store.LyricsSettingsStore
import com.andsi.airlyrics.settings.store.QuickFloatingStore
import com.andsi.airlyrics.settings.store.RomanizationSettingsStore
import com.andsi.airlyrics.ui.blackscreen.BlackScreenLyricsActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

open class FloatingLyricsService : Service() {
    internal lateinit var windowController: FloatingLyricsWindow
    private var stylePreviewObservation: AutoCloseable? = null
    private val feedbackDelegate = lazy(LazyThreadSafetyMode.NONE) {
        ToastAirFeedback(
            context = this,
            canShow = { !AppSettingsStore.areStatusPopupsMuted(this) }
        )
    }
    internal val feedback: AirFeedback by feedbackDelegate

    internal val lyricsView
        get() = if (::windowController.isInitialized) windowController.textView else null

    internal val verticalStripView
        get() = if (::windowController.isInitialized) windowController.verticalStripView else null

    private val renderedStyle
        get() = if (::windowController.isInitialized) windowController.renderedStyle else null

    internal fun isWindowControllerReady(): Boolean = ::windowController.isInitialized

    internal val playbackClock = PlaybackClock(SystemClock::uptimeMillis)
    internal val renderer = FloatingLyricsRenderer(
        textViewProvider = { lyricsView },
        verticalStripProvider = { verticalStripView },
        playbackClock = playbackClock,
        contentModeProvider = { LyricsSettingsStore.getContentDisplayMode(this) },
        scriptPreferenceProvider = { LyricsSettingsStore.getScriptPreference(this) },
        lineModeProvider = { LyricsSettingsStore.getLineDisplayMode(this) },
        switchAnimationModeProvider = { LyricsSettingsStore.getSwitchAnimationMode(this) },
        wordByWordAnimationModeProvider = { LyricsSettingsStore.getWordByWordAnimationMode(this) },
        wordByWordLyricsEnabledProvider = { LyricsSettingsStore.isWordByWordLyricsEnabled(this) },
        wordByWordHighlightColorProvider = {
            val currentStyle = renderedStyle ?: FloatingLyricsStyleStore.getStyle(this)
            val theme = ThemeStateHolder.current()
            val useAlbumPalette = com.andsi.airlyrics.ui.theme.ColourEnginePreferences
                .load(this, theme.isDark).overlayColoursEnabled && theme.artworkHash.isNotEmpty()
            val baseHighlight = when {
                useAlbumPalette -> theme.overlaySungWords
                currentStyle.wordByWordHighlightColor != 0 -> currentStyle.wordByWordHighlightColor
                else -> theme.overlaySungWords
            }
            val textColor = when {
                useAlbumPalette -> theme.overlayActiveLyric
                currentStyle.textColor != 0 -> currentStyle.textColor
                else -> theme.overlayActiveLyric
            }
            AirColorUtils.multiplyAlpha(baseHighlight, Color.alpha(textColor))
        },
        noTranslationTextProvider = { getString(R.string.ui_no_translation_for_this_lyric) },
        durationMsProvider = { currentMedia.durationMs },
        glowStyleProvider = { renderedStyle?.glow ?: FloatingLyricsStyleStore.getGlowStyle(this) },
        hideUnsungWordsProvider = { LyricsSettingsStore.hideUnsungWords(this) },
        interludeSettingsProvider = { LyricsSettingsStore.getInterludeSettings(this) },
        animationSpecProvider = {
            val prefs = getSharedPreferences("overlay_layout_prefs", Context.MODE_PRIVATE)
            val presetName = prefs.getString(
                "anim_preset",
                prefs.getString("overlay_animation_preset", OverlayPreset.SOFT.name)
            )
            val preset = OverlayPreset.entries.firstOrNull { it.name == presetName } ?: OverlayPreset.SOFT
            val baseSpec = OverlayAnimationSpec.fromPreset(preset)
            val interludeName = prefs.getString("interlude_style", null)
            val interludeStyle = InterludeStyle.entries.firstOrNull { it.name == interludeName }
                ?: baseSpec.interludeStyle
            baseSpec.copy(interludeStyle = interludeStyle)
        },
        romanizationSettingsProvider = { RomanizationSettingsStore.getSettings(this) },
        mediaMetaProvider = { currentMedia.displayText },
        onPreLyricArtworkChanged = { visible, leadMs ->
            if (isWindowControllerReady()) {
                val trackKey = if (currentMedia.isEmpty) "" else currentMedia.playbackLyricsKey().value
                val artwork = com.andsi.airlyrics.ui.blackscreen.BlackScreenLyricsBus.state.value.albumArt
                windowController.setPreLyricArtwork(
                    visible = visible,
                    trackKey = trackKey,
                    bitmap = artwork,
                    leadMs = leadMs
                )
            }
        },
    )
    private val overlayLayoutPrefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "anim_preset" || key == "overlay_animation_preset" || key == "interlude_style" ||
            key == "is_vertical" || key == "is_vertical_strip" || key == "strip_edge" || key == "panel_mode"
        ) {
            syncHandler.post {
                if (::windowController.isInitialized) windowController.applyStyle()
                renderer.refresh(preserveTextAnimation = false)
            }
        }
    }
    private val romanizationPrefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        syncHandler.post {
            renderer.refresh(preserveTextAnimation = false)
        }
    }
    private val offsetPrefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        syncHandler.post {
            if (!currentMedia.isEmpty) {
                val offsetMs = com.andsi.airlyrics.settings.store.LyricsOffsetStore.getOffsetMs(
                    this,
                    SongIdentity(
                    title = currentMedia.title,
                    artist = currentMedia.artist,
                    album = currentMedia.album,
                    durationMs = currentMedia.durationMs
            )
                )
                applyLyricsOffset(offsetMs)
            }
        }
    }
    internal val syncHandler = Handler(Looper.getMainLooper())
    internal val lyricsLookupRunner: LyricsLookupRunner by lazy(LazyThreadSafetyMode.NONE) {
        createLyricsLookupRunner()
    }

    protected open fun createLyricsLookupRunner(): LyricsLookupRunner {
        return LyricsLookupRunner(threadNamePrefix = "AirLyrics-LyricsRepository")
    }

    internal open fun lookupLyricsForMedia(
        media: CurrentMediaInfo,
        settings: LyricsSettings,
        cancellationToken: LyricsLookupCancellationToken
    ): Result<LyricsProviderResult?> {
        return LyricsRepository.lookupLyricsForPlayback(
            context = this,
            settings = settings,
            title = media.title,
            artist = media.artist,
            album = media.album,
            durationMs = media.durationMs,
            spotifyTrackId = media.spotifyTrackId,
            cancellationToken = cancellationToken,
            onOnlineLookup = {
                syncHandler.post {
                    if (cancellationToken.isCancellationRequested ||
                        (activeLyricsLookupRequestKey?.value != cancellationToken.requestKey)
                    ) return@post
                    showTrackLoadingCard(media)
                }
            },
        )
    }

    private var manualSearchObservation: AutoCloseable? = null
    internal var currentMedia: CurrentMediaInfo = CurrentMediaInfo.Empty
    internal var lastPlaybackLyricsKey: PlaybackLyricsKey? = null
    internal var lastLookupSpotifyTrackId: String? = null
    internal var automaticOnlineLookupSuppressedSong: SongIdentity? = null
    internal var activeLyricsLookupRequestKey: LyricsLookupRequestKey? = null
    internal var selectedSourcePackage: String? = null
    internal val autoHideState = FloatingAutoHideState(SystemClock::uptimeMillis)
    internal var autoHiddenForDisplayScope = false
    internal var displayScopeBlockReason: DisplayScopeBlockReason? = null
    internal var displayScopeVisiblePackages: Set<String> = emptySet()
    internal var displayScopeUsageAccessGranted = false
    internal var displayScopeVisibilitySnapshotAvailable = false
    internal var displayScopeObservationActive = false
    internal var displayScopeMonitor: DisplayScopeMonitor? = null
    internal var mediaRestoreAttempt = 0
    internal val mediaSnapshotGate = MediaSnapshotGate()
    internal var isBlackScreenLyricsActive = false
        private set
    internal val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var audioModeListener: AudioManager.OnModeChangedListener? = null
    private val activityLifecycleCallbacks = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
        override fun onActivityStarted(activity: Activity) = Unit
        override fun onActivityResumed(activity: Activity) {
            if (activity is BlackScreenLyricsActivity && !isBlackScreenLyricsActive) {
                isBlackScreenLyricsActive = true
                syncHandler.post {
                    reevaluateAutoHide()
                    startLyricsSync()
                }
            }
        }
        override fun onActivityPaused(activity: Activity) {
            if (activity is BlackScreenLyricsActivity && isBlackScreenLyricsActive) {
                isBlackScreenLyricsActive = false
                syncHandler.post { reevaluateAutoHide() }
            }
        }
        override fun onActivityStopped(activity: Activity) {
            if (activity is BlackScreenLyricsActivity && isBlackScreenLyricsActive) {
                isBlackScreenLyricsActive = false
                syncHandler.post { reevaluateAutoHide() }
            }
        }
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) {
            if (activity is BlackScreenLyricsActivity && isBlackScreenLyricsActive) {
                isBlackScreenLyricsActive = false
                syncHandler.post { reevaluateAutoHide() }
            }
        }
    }

    internal fun isAudioCallActive(): Boolean {
        val audioManager = getSystemService(AudioManager::class.java) ?: return false
        return audioManager.mode == AudioManager.MODE_IN_CALL ||
            audioManager.mode == AudioManager.MODE_IN_COMMUNICATION ||
            audioManager.mode == AudioManager.MODE_RINGTONE
    }

    internal val syncRunnable = object : Runnable {
        override fun run() {
            if (!shouldSyncLyrics()) return

            renderer.tick()
            scheduleNextLyricsSync()
        }
    }

    internal val mediaRestoreRunnable = Runnable {
        restoreCurrentMediaOrRetry()
    }

    internal val autoHideRunnable = Runnable {
        reevaluateAutoHide()
    }

    internal val currentMediaRefreshRunnable = Runnable {
        refreshSelectedCurrentMediaInfo()
        reevaluateAutoHide()
        scheduleSelectedCurrentMediaInfoRefresh()
    }

    private val mediaReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            CurrentMediaBroadcast.readMediaSourceLost(intent)?.let { sourcePackage ->
                handleMediaSourceLost(sourcePackage)
                return
            }

            CurrentMediaBroadcast.readMediaUpdate(intent)?.let(::applyCurrentMediaInfo)
        }
    }

    private val lyricsChangedReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            LyricsChangedBroadcast.readChange(intent)?.let(::handleLyricsChanged)
        }
    }

    override fun onCreate() {
        super.onCreate()

        selectedSourcePackage = MediaSourceStore.getSelectedPackage(this)
        displayScopeMonitor = DisplayScopeMonitor(this, ::applyDisplayScopeSnapshot)
        windowController = FloatingLyricsWindow(
            this,
            onPreviewStyleChanged = { previous, current ->
                if (previous.textColor != current.textColor ||
                    previous.wordByWordHighlightColor != current.wordByWordHighlightColor ||
                    previous.glow.enabled != current.glow.enabled
                ) {
                    renderer.refresh(preserveTextAnimation = true)
                }
            },
            onCloseRequested = {
                QuickFloatingStore.setDesiredVisible(this, false)
                hideLyrics()
            },
        ) { visible ->
            if (!visible) {
                syncHandler.removeCallbacks(mediaRestoreRunnable)
                mediaRestoreAttempt = 0
                stopSelectedMediaObservation()
                stopLyricsSync()
            }
            broadcastWindowVisibility(visible)
        }

        stylePreviewObservation = FloatingStylePreview.observe(windowController::previewStyle)
        prepareDisplayScopeStateForServiceStart()
        startForeground(FloatingServiceNotification.NOTIFICATION_ID, FloatingServiceNotification.create(this, currentQuickControlState()))
        registerMediaReceiver()
        registerLyricsChangedReceiver()
        getSharedPreferences("overlay_layout_prefs", Context.MODE_PRIVATE)
            .registerOnSharedPreferenceChangeListener(overlayLayoutPrefsListener)
        getSharedPreferences("romanization_settings", Context.MODE_PRIVATE)
            .registerOnSharedPreferenceChangeListener(romanizationPrefsListener)
        getSharedPreferences("lyrics_offset_store", Context.MODE_PRIVATE)
            .registerOnSharedPreferenceChangeListener(offsetPrefsListener)
        application?.registerActivityLifecycleCallbacks(activityLifecycleCallbacks)
        if (Build.VERSION.SDK_INT >= 31) {
            val audioManager = getSystemService(AudioManager::class.java)
            val listener = AudioManager.OnModeChangedListener {
                syncHandler.post { reevaluateAutoHide() }
            }
            audioModeListener = listener
            runCatching { audioManager?.addOnModeChangedListener(mainExecutor, listener) }
        }
        serviceScope.launch(Dispatchers.IO) {
            com.andsi.airlyrics.settings.ota.OtaDictionaryManager.loadCachedOverrides(this@FloatingLyricsService)
            com.andsi.airlyrics.lyrics.romanization.IndicXlitEngine.init(this@FloatingLyricsService)
        }
        var lastThemeApplyMs = 0L
        var lastOverlayTextColors: Triple<Int, Int, Int>? = null
        serviceScope.launch {
            ThemeStateHolder.state.collectLatest { theme ->
                if (::windowController.isInitialized) {
                    val now = SystemClock.uptimeMillis()
                    if (now - lastThemeApplyMs >= 66L) {
                        lastThemeApplyMs = now
                        windowController.applyTheme()
                    }
                    val nextColors = Triple(
                        theme.overlayActiveLyric,
                        theme.overlaySecondaryLine,
                        theme.overlaySungWords
                    )
                    if (nextColors != lastOverlayTextColors) {
                        lastOverlayTextColors = nextColors
                        renderer.refresh(preserveTextAnimation = true)
                    }
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        runCatching {
            handleCommand(intent, startId)
        }.onFailure {
            // Keep the overlay's current truth intact for non-window command failures.
            // WindowManager operations already hide/broadcast from FloatingLyricsWindow.
            refreshQuickControls(getString(R.string.ui_overlay_update_failed))
        }

        return START_STICKY
    }

    private fun registerMediaReceiver() {
        ContextCompat.registerReceiver(
            this,
            mediaReceiver,
            CurrentMediaBroadcast.mediaStatusFilter(),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    private fun registerLyricsChangedReceiver() {
        manualSearchObservation = LyricsSearchCoordinator.observe { song ->
            syncHandler.post {
                if (manualSearchObservation != null && !currentMedia.isEmpty &&
                    SongIdentity(currentMedia.title, currentMedia.artist, currentMedia.album, currentMedia.durationMs).matchesTitleAndArtist(song)) {
                    if (LyricsSearchCoordinator.manualMode(song) == null) reloadCurrentLyrics()
                    else showManualLyricsSearch(song)
                }
            }
        }
        ContextCompat.registerReceiver(
            this,
            lyricsChangedReceiver,
            LyricsChangedBroadcast.lyricsChangedFilter(),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::windowController.isInitialized) {
            windowController.onConfigurationChanged()
        }
    }

    override fun onDestroy() {
        clearCachedTrackArtDrawable()
        serviceScope.cancel()
        runCatching { application?.unregisterActivityLifecycleCallbacks(activityLifecycleCallbacks) }
        if (Build.VERSION.SDK_INT >= 31) {
            val listener = audioModeListener
            audioModeListener = null
            if (listener != null) {
                runCatching { getSystemService(AudioManager::class.java)?.removeOnModeChangedListener(listener) }
            }
        }
        stylePreviewObservation?.close()
        stylePreviewObservation = null
        runCatching {
            getSharedPreferences("overlay_layout_prefs", Context.MODE_PRIVATE)
                .unregisterOnSharedPreferenceChangeListener(overlayLayoutPrefsListener)
        }
        runCatching {
            getSharedPreferences("romanization_settings", Context.MODE_PRIVATE)
                .unregisterOnSharedPreferenceChangeListener(romanizationPrefsListener)
        }
        runCatching {
            getSharedPreferences("lyrics_offset_store", Context.MODE_PRIVATE)
                .unregisterOnSharedPreferenceChangeListener(offsetPrefsListener)
        }
        manualSearchObservation?.close()
        manualSearchObservation = null
        if (feedbackDelegate.isInitialized()) feedback.dismiss()
        stopLyricsSync()
        renderer.clear()
        clearAutoHideVisibilityState()
        syncHandler.removeCallbacksAndMessages(null)
        stopSelectedMediaObservation()
        displayScopeMonitor?.close()
        displayScopeMonitor = null
        activeLyricsLookupRequestKey = null
        lyricsLookupRunner.shutdown()
        runCatching { unregisterReceiver(mediaReceiver) }
        runCatching { unregisterReceiver(lyricsChangedReceiver) }
        if (::windowController.isInitialized) {
            windowController.hide(notifyVisibilityChanged = false)
        }
        broadcastWindowVisibility(false)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        internal const val CURRENT_MEDIA_REFRESH_INTERVAL_MS = 1_000L
        internal val MEDIA_RESTORE_RETRY_DELAYS_MS = longArrayOf(
            250L,
            750L,
            2_000L,
            5_000L
        )
    }
}
