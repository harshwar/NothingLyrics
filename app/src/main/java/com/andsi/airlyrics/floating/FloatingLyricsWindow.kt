package com.andsi.airlyrics.floating

import android.app.Dialog
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Region
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.widget.TextView
import androidx.core.graphics.drawable.toDrawable
import com.andsi.airlyrics.R
import com.andsi.airlyrics.core.color.AirColorUtils
import com.andsi.airlyrics.core.model.FloatingLyricsLayout
import com.andsi.airlyrics.core.model.FloatingLyricsStyle
import com.andsi.airlyrics.core.model.FloatingLyricsTextSize
import com.andsi.airlyrics.core.model.FloatingPosition
import com.andsi.airlyrics.design.RotatingContentLayout
import com.andsi.airlyrics.design.theme.ThemeStateHolder
import com.andsi.airlyrics.settings.store.FloatingLyricsFontStore
import com.andsi.airlyrics.settings.store.FloatingLyricsStyleStore
import kotlin.math.abs
import kotlin.math.roundToInt

internal class FloatingLyricsWindow(
    private val context: Context,
    private val windowAreaProvider: (() -> FloatingWindowArea)? = null,
    private val onPreviewStyleChanged: ((FloatingLyricsStyle, FloatingLyricsStyle) -> Unit)? = null,
    private val onCloseRequested: (() -> Unit)? = null,
    private val onVisibilityChanged: (Boolean) -> Unit,
) {
    private val windowContext = if (Build.VERSION.SDK_INT >= 30) {
        val manager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        @Suppress("DEPRECATION")
        context.createDisplayContext(manager.defaultDisplay)
            .createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
    } else context
    private val windowManager = windowContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    private var content: OverlayContent? = null
    private val lyricsView get() = content?.lyrics
    private var overlayDialog: Dialog? = null
    private var params: WindowManager.LayoutParams? = null
    private var position: FloatingPosition? = null
    private var positionUsesLegacyBasis = false
    private var geometry: FloatingWindowGeometry? = null
    private var gestureActive = false
    private var dragging = false
    private var grabActive = false
    private var grabStartX = 0
    private var grabStartY = 0
    var isEditMode = false
        private set
    private val layoutPrefs = context.getSharedPreferences("overlay_layout_prefs", Context.MODE_PRIVATE)
    private var isVerticalStrip: Boolean
        get() = layoutPrefs.getBoolean("is_vertical", layoutPrefs.getBoolean("is_vertical_strip", false))
        set(value) {
            layoutPrefs.edit()
                .putBoolean("is_vertical", value)
                .putBoolean("is_vertical_strip", value)
                .apply()
        }
    private var stripEdge: StripEdge
        get() = if (layoutPrefs.getString("strip_edge", "RIGHT") == "LEFT") StripEdge.LEFT else StripEdge.RIGHT
        set(value) { layoutPrefs.edit().putString("strip_edge", value.name).apply() }
    var stripVisibleLines: Int
        get() = layoutPrefs.getInt("strip_visible_lines", 1).coerceIn(1, 3)
        set(value) { layoutPrefs.edit().putInt("strip_visible_lines", value.coerceIn(1, 3)).apply() }
    private val layoutPrefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "is_vertical" || key == "is_vertical_strip" || key == "strip_edge" || key == "panel_mode") {
            lyricsView?.post {
                applyStyle()
                scheduleLayout(remap = true, refreshArea = true)
            }
        }
    }
    private var grabHandleWindow: GrabHandleWindow? = null
    private var editToolbarWindow: OverlayEditToolbarWindow? = null
    private var viewAttached = false
    private var layoutRefreshPosted = false
    private var remapPending = false
    private var areaRefreshPending = false
    private var dragRelayoutPending = false
    private var dragInsetsRefreshPosted = false
    private data class StylePreview(
        val source: Any,
        val transform: (FloatingLyricsStyle) -> FloatingLyricsStyle,
    )
    private var stylePreview: StylePreview? = null
    private var stylePreviewPosted = false
    private val refreshPreviewStyle = Runnable {
        stylePreviewPosted = false
        updatePreviewStyle()
    }
    private val refreshLayout = Runnable {
        val remap = remapPending
        val refreshArea = areaRefreshPending
        layoutRefreshPosted = false
        remapPending = false
        areaRefreshPending = false
        updateLayout(remap, refreshArea)
    }
    private val refreshDragInsets = Runnable {
        dragInsetsRefreshPosted = false
        scheduleLayout(refreshArea = true)
    }
    private var lastPreDrawRelayoutMs = 0L
    private var consecutivePreDrawCancels = 0
    private val commitMeasuredSize = ViewTreeObserver.OnPreDrawListener {
        val frame = content ?: return@OnPreDrawListener true
        val current = geometry ?: return@OnPreDrawListener true
        val layoutParams = params ?: return@OnPreDrawListener true
        val width = frame.preferredWidth
        val height = frame.preferredHeight
        val dw = kotlin.math.abs(width - current.width)
        val dh = kotlin.math.abs(height - current.height)
        if (dw <= 2 && dh <= 2) {
            consecutivePreDrawCancels = 0
            return@OnPreDrawListener true
        }
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastPreDrawRelayoutMs < 48L && consecutivePreDrawCancels >= 2) {
            // Break pre-draw cancel/relayout ping-pong loops; schedule async layout instead.
            scheduleLayout(remap = false)
            consecutivePreDrawCancels = 0
            return@OnPreDrawListener true
        }
        lastPreDrawRelayoutMs = now

        // The current surface still has its old bounds. Let WindowManager resize it before drawing.
        runCatching {
            val area = if (Build.VERSION.SDK_INT < 30) availableWindowArea(frame) else current.area
            val next = if (area == current.area) {
                current.copy(width = width, height = height)
            } else {
                measureGeometry(frame, area)
            }
            val changed = updateGeometry(frame, layoutParams, next, remap = false)
            if (changed) {
                consecutivePreDrawCancels++
                if (com.andsi.airlyrics.BuildConfig.DEBUG) {
                    Log.d("FloatingRenderDiag", "preDraw resize ${current.width}x${current.height} -> ${next.width}x${next.height} (#$consecutivePreDrawCancels)")
                }
            } else {
                consecutivePreDrawCancels = 0
            }
            !changed
        }.getOrElse {
            Log.w("FloatingLyricsWindow", "Unable to resize overlay", it)
            hideAfterFailure()
            false
        }
    }

    fun onConfigurationChanged() {
        gestureActive = false
        dragging = false
        grabActive = false
        if (isEditMode) {
            setEditMode(false)
        }
        grabHandleWindow?.hide()
        grabHandleWindow = null
        editToolbarWindow?.hide()
        editToolbarWindow = null
        dragRelayoutPending = false
        scheduleLayout(remap = true, refreshArea = true)
        ensureGrabHandle()
        updateGrabHandlePosition()
    }

    private fun onInsetsApplied() {
        val mayBeFromDrag = gestureActive && (dragRelayoutPending || dragInsetsRefreshPosted)
        dragRelayoutPending = false
        if (!mayBeFromDrag) {
            scheduleLayout(refreshArea = true)
        } else if (!areaRefreshPending && !dragInsetsRefreshPosted) {
            // A move and a display inset change can share one dispatch, and local insets can clip the change.
            dragInsetsRefreshPosted = lyricsView?.postDelayed(refreshDragInsets, DRAG_INSETS_REFRESH_DELAY_MS) == true
        }
    }

    private fun scheduleLayout(remap: Boolean = false, refreshArea: Boolean = false) {
        val view = lyricsView ?: return
        remapPending = remapPending || remap
        areaRefreshPending = areaRefreshPending || refreshArea
        if (refreshArea && dragInsetsRefreshPosted) {
            view.removeCallbacks(refreshDragInsets)
            dragInsetsRefreshPosted = false
        }
        if (!layoutRefreshPosted) layoutRefreshPosted = view.post(refreshLayout)
    }

    private var startX = 0
    private var startY = 0
    private var touchStartX = 0f
    private var touchStartY = 0f

    val textView: TextView?
        get() = lyricsView

    val verticalStripView: VerticalStripView?
        get() = content?.strip

    val isVisible: Boolean
        get() = lyricsView != null

    internal val renderedStyle: FloatingLyricsStyle?
        get() = content?.style

    fun show(): Boolean {
        if (!Settings.canDrawOverlays(context)) {
            hideAfterFailure()
            return false
        }

        lyricsView?.let {
            val refreshed = applyStyle()
            if (refreshed) onVisibilityChanged(true)
            return refreshed
        }

        // A Window is required for public, rounded background blur. Blur-behind on
        // LayoutParams would blur the entire screen rather than just the bubble.
        val dialog = if (Build.VERSION.SDK_INT >= 31) {
            Dialog(windowContext, R.style.Theme_AirLyrics_FloatingOverlay).apply {
                setCancelable(false)
                setCanceledOnTouchOutside(false)
            }
        } else null
        val view = FloatingLyricsTextView(windowContext).apply {
            text = this@FloatingLyricsWindow.context.getString(R.string.ui_waiting_for_media_message)
            includeFontPadding = false
        }
        val artworkView = com.andsi.airlyrics.features.album_animation.AlbumArtworkAnimationView(windowContext).apply {
            visibility = View.GONE
            setCornerRadiusDp(12f)
        }

        val layoutParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            windowFlagsForCurrentBehavior(),
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= 30) {
                setFitInsetsIgnoringVisibility(true)
            }
        }

        view.setOnTouchListener(::handleTouch)

        return runCatching {
            val style = FloatingLyricsStyleStore.getStyle(context)
            val strip = VerticalStripView(windowContext).apply {
                visibility = if (isVerticalStrip) View.VISIBLE else View.GONE
            }
            val frame = OverlayContent(view, strip, artworkView, style)
            content = frame
            overlayDialog = dialog
            position = FloatingLyricsStyleStore.getRelativePosition(context)
            positionUsesLegacyBasis = position != null && FloatingLyricsStyleStore.usesLegacyVerticalPosition(context)
            if (dialog != null) {
                val window = requireNotNull(dialog.window)
                window.attributes = layoutParams
                val attributes = window.attributes
                params = attributes
                dialog.setContentView(
                    frame,
                    ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                )
                applyStyle(frame, style)
                window.decorView.setPadding(0, 0, 0, 0)
                applyGeometry(frame, attributes, measureGeometry(frame, availableWindowArea(frame)), remap = true)
                dialog.show()
                viewAttached = true
            } else {
                params = layoutParams
                applyStyle(frame, style)
                applyGeometry(frame, layoutParams, measureGeometry(frame, availableWindowArea(frame)), remap = true)
                windowManager.addView(frame, layoutParams)
                viewAttached = true
            }
            view.onWindowConfigurationChanged = ::onConfigurationChanged
            val root = view.rootView
            root.viewTreeObserver.addOnPreDrawListener(commitMeasuredSize)
            root.setOnApplyWindowInsetsListener { windowView, insets ->
                onInsetsApplied()
                windowView.onApplyWindowInsets(insets)
            }
            root.requestApplyInsets()
            layoutPrefs.registerOnSharedPreferenceChangeListener(layoutPrefsListener)
            ensureGrabHandle()
            updateGrabHandlePosition()
            onVisibilityChanged(true)
            true
        }.getOrElse {
            hideAfterFailure()
            false
        }
    }

    fun hide(notifyVisibilityChanged: Boolean = true): Boolean {
        val frame = content
        val view = frame?.lyrics
        runCatching { layoutPrefs.unregisterOnSharedPreferenceChangeListener(layoutPrefsListener) }
        view?.removeCallbacks(refreshLayout)
        view?.removeCallbacks(refreshDragInsets)
        frame?.removeCallbacks(refreshPreviewStyle)
        stylePreview = null
        stylePreviewPosted = false
        view?.rootView?.viewTreeObserver?.removeOnPreDrawListener(commitMeasuredSize)
        view?.rootView?.setOnApplyWindowInsetsListener(null)
        view?.onWindowConfigurationChanged = null
        gestureActive = false
        dragging = false
        grabActive = false
        isEditMode = false
        grabHandleWindow?.hide()
        grabHandleWindow = null
        editToolbarWindow?.hide()
        editToolbarWindow = null
        dragRelayoutPending = false
        dragInsetsRefreshPosted = false
        layoutRefreshPosted = false
        remapPending = false
        areaRefreshPending = false
        geometry = null
        position = null
        positionUsesLegacyBasis = false
        val wasAttached = viewAttached
        viewAttached = false
        val removed = if (!wasAttached) {
            false
        } else {
            runCatching {
                val dialog = overlayDialog
                if (dialog != null) dialog.dismiss()
                else frame?.takeIf { it.isAttachedToWindow }?.let(windowManager::removeView)
            }.isSuccess
        }

        overlayDialog = null
        content = null
        params = null
        if (notifyVisibilityChanged) {
            onVisibilityChanged(false)
        }
        return removed
    }

    fun applyStyle(): Boolean {
        val frame = content ?: return true
        val p = params ?: return true
        return runCatching {
            applyStyle(frame)
            updateLayout(frame, p, remap = true)
            true
        }.getOrElse {
            hideAfterFailure()
            false
        }
    }

    internal fun previewStyle(source: Any, transform: ((FloatingLyricsStyle) -> FloatingLyricsStyle)?) {
        val frame = content ?: return
        if (transform == null && stylePreview?.source !== source) return
        stylePreview = transform?.let { StylePreview(source, it) }
        if (!stylePreviewPosted) {
            stylePreviewPosted = true
            frame.postOnAnimation(refreshPreviewStyle)
        }
    }

    private fun updatePreviewStyle() {
        val frame = content ?: return
        val p = params ?: return
        runCatching {
            val preview = stylePreview
            if (preview == null) frame.savedStyle = FloatingLyricsStyleStore.getStyle(context)
            val next = preview?.transform?.invoke(frame.savedStyle) ?: frame.savedStyle
            val previous = frame.style
            if (previous == next) return
            val remeasure = renderStyle(frame, next)
            onPreviewStyleChanged?.invoke(previous, next)
            if (remeasure) updateLayout(frame, p, remap = true)
        }.onFailure {
            Log.w("FloatingLyricsWindow", "Unable to preview overlay style", it)
            hideAfterFailure()
        }
    }

    fun setLocked(locked: Boolean): Boolean {
        val previousLocked = FloatingLyricsStyleStore.isLocked(context)
        FloatingLyricsStyleStore.setLocked(context, locked)
        grabHandleWindow?.locked = locked
        grabHandleWindow?.refreshTheme()
        editToolbarWindow?.apply {
            isLocked = locked
            applyTheme()
        }
        val updated = updateWindowBehavior()
        if (!updated) FloatingLyricsStyleStore.setLocked(context, previousLocked)
        return updated
    }

    fun setClickThrough(clickThrough: Boolean): Boolean {
        FloatingLyricsStyleStore.setClickThrough(context, clickThrough)
        return setEditMode(!clickThrough)
    }

    fun setEditMode(editMode: Boolean): Boolean {
        if (isEditMode == editMode) {
            FloatingLyricsStyleStore.setClickThrough(context, !editMode)
            return true
        }
        val prevEditMode = isEditMode
        isEditMode = editMode
        FloatingLyricsStyleStore.setClickThrough(context, !editMode)
        content?.setOutlineState(grabActive = grabActive, editActive = editMode)
        val updated = updateWindowBehavior()
        if (!updated) {
            isEditMode = prevEditMode
            FloatingLyricsStyleStore.setClickThrough(context, !prevEditMode)
            content?.setOutlineState(grabActive = grabActive, editActive = prevEditMode)
            return false
        }
        if (editMode) {
            showEditToolbar()
        } else {
            editToolbarWindow?.hide()
        }
        return true
    }

    fun applyTheme(): Boolean {
        val frame = content ?: return true
        val ok = runCatching {
            renderStyle(frame, frame.style, force = true)
            if (isVerticalStrip) frame.strip.invalidate()
            true
        }.getOrDefault(false)
        grabHandleWindow?.refreshTheme()
        editToolbarWindow?.applyTheme()
        return ok
    }

    private fun handleTouch(view: View, event: MotionEvent): Boolean {
        val p = params ?: return false
        val isLocked = FloatingLyricsStyleStore.isLocked(context)
        val screenEvent = content?.windowTouchEvent ?: event

        return when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                gestureActive = true
                dragging = false
                dragRelayoutPending = false
                startX = p.x
                startY = p.y
                touchStartX = screenEvent.rawX
                touchStartY = screenEvent.rawY
                true
            }

            MotionEvent.ACTION_MOVE -> {
                if (isLocked || !gestureActive) {
                    true
                } else {
                    if (!dragging && isClick(screenEvent)) return true
                    dragging = true
                    val bounds = geometry ?: return true
                    val dx = (screenEvent.rawX - touchStartX).toInt() *
                        if (view.layoutDirection == View.LAYOUT_DIRECTION_RTL) -1 else 1
                    val x = bounds.clampX(startX + dx)
                    val y = bounds.clampY(startY + (screenEvent.rawY - touchStartY).toInt())
                    if (p.x == x && p.y == y) return true
                    p.x = x
                    p.y = y
                    dragRelayoutPending = true
                    runCatching { windowManager.updateViewLayout(view.rootView, p) }
                        .onFailure { hideAfterFailure() }
                        .isSuccess
                }
            }

            MotionEvent.ACTION_UP -> {
                if (!gestureActive) return true
                if (!dragging && isClick(screenEvent)) {
                    val textView = view as? TextView
                    val layout = textView?.layout
                    val text = textView?.text as? android.text.Spanned
                    val x = event.x - (textView?.totalPaddingLeft ?: 0) + (textView?.scrollX ?: 0)
                    val y = event.y - (textView?.totalPaddingTop ?: 0) + (textView?.scrollY ?: 0)
                    val link = if (!isLocked && layout != null && text != null && y >= 0 && y < layout.height) {
                        val line = layout.getLineForVertical(y.toInt())
                        if (x >= layout.getLineLeft(line) && x <= layout.getLineRight(line)) {
                            val offset = layout.getOffsetForHorizontal(line, x)
                            text.getSpans(offset, offset, android.text.style.URLSpan::class.java).firstOrNull()
                        } else null
                    } else null
                    if (link != null && link.url.startsWith("https://")) {
                        runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(link.url)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    } else view.performClick()
                }
                if (!isLocked && dragging) saveDraggedPosition(p)
                dragging = false
                gestureActive = false
                if (dragInsetsRefreshPosted) scheduleLayout(refreshArea = true)
                true
            }

            MotionEvent.ACTION_CANCEL -> {
                if (gestureActive) scheduleLayout(remap = true, refreshArea = true)
                dragging = false
                gestureActive = false
                true
            }

            else -> true
        }
    }

    private fun isClick(event: MotionEvent): Boolean {
        val threshold = touchSlop.toFloat()
        return abs(event.rawX - touchStartX) <= threshold &&
            abs(event.rawY - touchStartY) <= threshold
    }

    private var lastPreLyricTrackKey: String? = null
    private var lastPreLyricArtworkId: Int = 0

    fun setPreLyricArtwork(visible: Boolean, trackKey: String, bitmap: android.graphics.Bitmap?, leadMs: Long) {
        val frame = content ?: return
        val art = frame.artworkView
        val reserveSlot = visible && !isVerticalStrip
        if (!reserveSlot) {
            if (art.visibility != View.GONE || frame.reservePreLyricArtworkSlot) {
                frame.reservePreLyricArtworkSlot = false
                art.visibility = View.GONE
                art.setArtwork(null)
                frame.lyrics.alpha = 1f
                frame.syncArtworkPadding(dp(frame.layout.paddingHorizontalDp), dp(frame.layout.paddingVerticalDp), frame.style.gravity)
                lastPreLyricTrackKey = null
                lastPreLyricArtworkId = 0
                scheduleLayout(remap = false)
            }
            return
        }
        frame.reservePreLyricArtworkSlot = true
        if (bitmap == null) {
            if (art.visibility != View.INVISIBLE) {
                art.visibility = View.INVISIBLE
                art.setArtwork(null)
                frame.lyrics.alpha = 1f
                frame.syncArtworkPadding(dp(frame.layout.paddingHorizontalDp), dp(frame.layout.paddingVerticalDp), frame.style.gravity)
                lastPreLyricTrackKey = trackKey
                lastPreLyricArtworkId = 0
                scheduleLayout(remap = false)
            }
            return
        }
        val bmpId = System.identityHashCode(bitmap)
        if (art.visibility == View.VISIBLE &&
            lastPreLyricTrackKey == trackKey &&
            lastPreLyricArtworkId == bmpId
        ) {
            return
        }
        lastPreLyricTrackKey = trackKey
        lastPreLyricArtworkId = bmpId
        val theme = ThemeStateHolder.current()
        art.setWavePalette(intArrayOf(theme.accent, theme.overlaySungWords, theme.overlayActiveLyric))
        art.visibility = View.VISIBLE
        frame.lyrics.alpha = 1f
        frame.syncArtworkPadding(dp(frame.layout.paddingHorizontalDp), dp(frame.layout.paddingVerticalDp), frame.style.gravity)
        art.setArtwork(bitmap, availableLeadMs = leadMs)
        scheduleLayout(remap = false)
    }

    private fun applyStyle(frame: OverlayContent, style: FloatingLyricsStyle = FloatingLyricsStyleStore.getStyle(context)) {
        frame.savedStyle = style
        renderStyle(frame, stylePreview?.transform?.invoke(style) ?: style, force = true)
    }

    private fun renderStyle(frame: OverlayContent, style: FloatingLyricsStyle, force: Boolean = false): Boolean {
        val previous = frame.style.takeUnless { force }
        val previousLayout = frame.layout.takeUnless { force }
        frame.style = style
        val view = frame.lyrics
        val sizeChanged = previous?.textSizeSp != style.textSizeSp
        if (sizeChanged) view.textSize = style.textSizeSp
        val fontChanged = previous?.fontFamily != style.fontFamily ||
            previous.fontWeight != style.fontWeight || previous.customFontId != style.customFontId
        if (fontChanged) {
            FloatingLyricsFontStore.applyTypeface(view, style.fontFamily, style.fontWeight, style.customFontId)
        }
        val theme = ThemeStateHolder.current()
        val useAlbumPalette = com.andsi.airlyrics.ui.theme.ColourEnginePreferences
            .load(windowContext, theme.isDark).overlayColoursEnabled && theme.artworkHash.isNotEmpty()
        val activeTextColor = when {
            useAlbumPalette -> theme.overlayActiveLyric
            style.textColor != 0 -> style.textColor
            else -> theme.overlayActiveLyric
        }
        if (force || previous?.textColor != style.textColor || view.currentTextColor != activeTextColor) {
            view.setTextColor(activeTextColor)
        }
        if (previous?.gravity != style.gravity) {
            view.gravity = style.gravity
            view.textAlignment = View.TEXT_ALIGNMENT_GRAVITY
        }
        val effectivePanelMode = style.backgroundEnabled
        val textAlpha = Color.alpha(activeTextColor)
        if (style.shadowRadius > 0f && Color.alpha(style.shadowColor) > 0) {
            val haloRadius = (style.shadowRadius * windowContext.resources.displayMetrics.density * 0.65f).coerceIn(1f, 25f)
            val resolvedShadowColor = if (textAlpha >= 255) {
                style.shadowColor
            } else {
                AirColorUtils.multiplyAlpha(style.shadowColor, textAlpha)
            }
            view.setShadowLayer(haloRadius, 0f, 0f, resolvedShadowColor)
        } else {
            view.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        }
        val glowChanged = previous?.glow != style.glow
        if (glowChanged) view.updateLyricsGlow(style.glow)

        val verticalChanged = force || frame.isVerticalStrip != isVerticalStrip
        frame.isVerticalStrip = isVerticalStrip

        val layout = style.layout
        val layoutChanged = previousLayout != layout
        if (layoutChanged || verticalChanged) applyWindowLayout(frame, layout)

        frame.lyrics.visibility = if (isVerticalStrip) View.GONE else View.VISIBLE
        frame.strip.visibility = if (isVerticalStrip) View.VISIBLE else View.GONE
        frame.strip.edge = stripEdge
        frame.strip.panelMode = effectivePanelMode
        frame.strip.panelAlpha = style.backgroundAlpha
        frame.strip.textSizeSp = style.textSizeSp
        if (isVerticalStrip) frame.strip.invalidate()

        val backgroundPlacementChanged =
            previous?.backgroundEnabled != effectivePanelMode || previousLayout?.isAxisAligned != layout.isAxisAligned
        if (force || backgroundPlacementChanged ||
            (effectivePanelMode && (previous?.backgroundColor != style.backgroundColor ||
                previous.backgroundAlpha != style.backgroundAlpha ||
                previous.backgroundBlurPercent != style.backgroundBlurPercent ||
                previousLayout?.cornerRadiusDp != layout.cornerRadiusDp))
        ) {
            applyBackground(frame, effectivePanelMode)
        }
        if (backgroundPlacementChanged || previous?.backgroundBlurPercent != style.backgroundBlurPercent ||
            previousLayout?.cornerRadiusDp != layout.cornerRadiusDp || verticalChanged
        ) {
            applyBackgroundBlur(frame, effectivePanelMode)
        }
        return sizeChanged || fontChanged || glowChanged || layoutChanged || verticalChanged
    }

    private fun applyWindowLayout(frame: OverlayContent, layout: FloatingLyricsLayout) {
        frame.layout = layout
        val targetRotation = if (isVerticalStrip) 0 else layout.rotationDegrees
        if (frame.rotationDegrees != targetRotation) {
            gestureActive = false
            frame.rotationDegrees = targetRotation
        }
        val horizontal = if (isVerticalStrip) 0 else dp(layout.paddingHorizontalDp)
        val vertical = if (isVerticalStrip) 0 else dp(layout.paddingVerticalDp)
        frame.syncArtworkPadding(horizontal, vertical, frame.style.gravity)
    }

    private fun applyBackground(frame: OverlayContent, panelMode: Boolean = frame.style.backgroundEnabled) {
        val style = frame.style
        val theme = ThemeStateHolder.current()
        val density = windowContext.resources.displayMetrics.density
        val blurFrac = style.backgroundBlurPercent.coerceIn(0, 100) / 100f
        val userAlpha = style.backgroundAlpha.coerceIn(0, 255)
        val background = if (panelMode && !isVerticalStrip) {
            val radiusDp = if (frame.layout.cornerRadiusDp > 0) frame.layout.cornerRadiusDp else 20
            val useAlbumPalette = com.andsi.airlyrics.ui.theme.ColourEnginePreferences
                .load(windowContext, theme.isDark).overlayColoursEnabled && theme.artworkHash.isNotEmpty()
            val baseBg = when {
                useAlbumPalette -> theme.overlayPanelBg
                style.backgroundColor != 0 -> style.backgroundColor
                else -> theme.overlayPanelBg
            }
            val panelColor = when (userAlpha) {
                0 -> Color.TRANSPARENT
                255 -> AirColorUtils.opaqueRgb(baseBg)
                else -> AirColorUtils.withAlpha(baseBg, userAlpha)
            }
            val isFrostedGlass = blurFrac > 0f && userAlpha in 1..254
            GradientDrawable().apply {
                cornerRadius = dp(radiusDp).toFloat()
                if (isFrostedGlass) {
                    // Smooth iOS-style frosted sheen (top highlight -> tinted glass body).
                    val topSheen = androidx.core.graphics.ColorUtils.blendARGB(
                        panelColor,
                        Color.argb((userAlpha * 0.35f + 42f).roundToInt().coerceIn(28, 160), 255, 255, 255),
                        0.28f
                    )
                    orientation = GradientDrawable.Orientation.TOP_BOTTOM
                    colors = intArrayOf(topSheen, panelColor)
                    setStroke(
                        (1f * density).roundToInt().coerceAtLeast(1),
                        Color.argb((38 + blurFrac * 42).roundToInt().coerceIn(32, 96), 255, 255, 255)
                    )
                } else {
                    setColor(panelColor)
                    if (userAlpha > 0) {
                        val strokeColor = if (useAlbumPalette) theme.overlayPanelOutline
                        else AirColorUtils.withAlpha(theme.overlayPanelOutline, userAlpha)
                        setStroke((1f * density).roundToInt().coerceAtLeast(1), strokeColor)
                    } else {
                        setStroke(0, Color.TRANSPARENT)
                    }
                }
            }
        } else null
        val window = overlayDialog?.window
        // Only attach background to window when frosted blur is active (alpha < 255 && blur > 0).
        // When opacity is 100% (255) or blur is 0%, draw directly on frame.lyrics so it is 100% solid.
        val useWindowBackground = background != null && window != null &&
            frame.layout.isAxisAligned && blurFrac > 0f && userAlpha in 1..254
        frame.lyrics.background = if (useWindowBackground) null else background
        window?.setBackgroundDrawable(if (useWindowBackground) background else Color.TRANSPARENT.toDrawable())
    }

    private fun applyBackgroundBlur(frame: OverlayContent, panelMode: Boolean = frame.style.backgroundEnabled) {
        val window = overlayDialog?.window ?: return
        if (Build.VERSION.SDK_INT >= 31) {
            val style = frame.style
            val pm = context.getSystemService(android.os.PowerManager::class.java)
            val screenInteractive = pm?.isInteractive ?: true
            val userAlpha = style.backgroundAlpha.coerceIn(0, 255)
            // Keep blur radius <= 36px so SurfaceFlinger produces smooth glass without grainy downsampling.
            val radius = if (panelMode && !isVerticalStrip && screenInteractive &&
                style.backgroundBlurPercent > 0 && userAlpha in 1..254
            ) {
                (12f * windowContext.resources.displayMetrics.density * style.backgroundBlurPercent.coerceIn(0, 100) / 100f)
                    .roundToInt().coerceIn(4, 36)
            } else 0
            val axisAligned = frame.layout.isAxisAligned
            frame.setObliqueBlur(
                radius = if (axisAligned) 0 else radius,
                cornerRadius = dp(frame.layout.cornerRadiusDp).toFloat()
            )
            window.setBackgroundBlurRadius(if (axisAligned) radius else 0)
        }
    }

    private fun saveDraggedPosition(p: WindowManager.LayoutParams) {
        val bounds = geometry ?: return
        val previous = position ?: return
        saveRelativePosition(
            bounds.position(p.x, p.y, previous),
            usesLegacyBasis = positionUsesLegacyBasis && !bounds.hasVerticalTravel,
        )
    }

    private fun saveRelativePosition(relative: FloatingPosition, usesLegacyBasis: Boolean = false) {
        FloatingLyricsStyleStore.saveRelativePosition(context, relative, usesLegacyBasis)
        position = relative
        positionUsesLegacyBasis = usesLegacyBasis
    }

    private fun updateLayout(remap: Boolean, refreshArea: Boolean) {
        val frame = content ?: return
        val p = params ?: return
        runCatching {
            if (remap) renderStyle(frame, frame.style, force = true)
            updateLayout(frame, p, remap, refreshArea)
        }.onFailure {
            Log.w("FloatingLyricsWindow", "Unable to update overlay geometry", it)
            hideAfterFailure()
        }
    }

    private fun updateLayout(
        frame: OverlayContent,
        p: WindowManager.LayoutParams,
        remap: Boolean,
        refreshArea: Boolean = false,
    ) {
        val previous = geometry
        val area = if (refreshArea || previous == null) availableWindowArea(frame) else previous.area
        val next = if (!remap && previous?.area == area) previous else measureGeometry(frame, area)
        updateGeometry(frame, p, next, remap)
    }

    private fun updateGeometry(
        frame: OverlayContent,
        p: WindowManager.LayoutParams,
        next: FloatingWindowGeometry,
        remap: Boolean,
    ): Boolean {
        if (!applyGeometry(frame, p, next, remap)) return false
        windowManager.updateViewLayout(frame.rootView, p)
        updateGrabHandlePosition()
        if (isEditMode) {
            editToolbarWindow?.show(p.x, p.y, p.width, p.height)
        }
        return true
    }

    @Suppress("DEPRECATION")
    private fun availableWindowArea(view: View): FloatingWindowArea {
        windowAreaProvider?.let { return it() }
        if (Build.VERSION.SDK_INT >= 30) {
            val metrics = windowManager.currentWindowMetrics
            return FloatingWindowArea.fromInsets(
                metrics.bounds.width(), metrics.bounds.height(), metrics.windowInsets
            )
        }
        // Before WindowMetrics, the attached view exposes the display frame fitted by WM.
        // Subtracting rootWindowInsets again would double-count already fitted system bars.
        if (view.isAttachedToWindow) {
            val frame = Rect()
            view.getWindowVisibleDisplayFrame(frame)
            if (!frame.isEmpty) return FloatingWindowArea(frame.width(), frame.height())
        }
        val size = Point()
        windowManager.defaultDisplay.getSize(size)
        return FloatingWindowArea(size.x.coerceAtLeast(1), size.y.coerceAtLeast(1))
    }

    private fun measureGeometry(frame: OverlayContent, area: FloatingWindowArea): FloatingWindowGeometry {
        if (isVerticalStrip) {
            val stripWidth = dp(52 * stripVisibleLines).coerceIn(dp(48), dp(64 * stripVisibleLines)).coerceAtMost(area.width / 2)
            val stripHeight = (area.height * 0.6f).roundToInt().coerceIn(dp(120), area.height)
            frame.strip.measure(
                View.MeasureSpec.makeMeasureSpec(stripWidth, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(stripHeight, View.MeasureSpec.EXACTLY)
            )
            frame.measure(
                View.MeasureSpec.makeMeasureSpec(stripWidth, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(stripHeight, View.MeasureSpec.EXACTLY)
            )
            return FloatingWindowGeometry(area, stripWidth, stripHeight)
        }
        val width = FloatingWindowGeometry.width(
            area.width, frame.layout.maxWidthPercent
        )
        val view = frame.lyrics
        if (view.maxHeight != area.height) view.maxHeight = area.height
        frame.measureForWindow(width, area.width, area.height)
        return FloatingWindowGeometry(area, frame.preferredWidth, frame.preferredHeight)
    }

    private fun initialPosition(view: View, geometry: FloatingWindowGeometry): FloatingPosition {
        val area = geometry.area
        val (x, y) = FloatingLyricsStyleStore.getPosition(context)
        val initialY = y.coerceIn(0, area.height) + area.legacyTopOffset
        val initial = if (FloatingLyricsStyleStore.hasLegacyPosition(context)) {
            geometry.migrate(x, initialY, touchSlop)
        } else {
            geometry.position(0, initialY, FloatingPosition(0.5f, 0f)).copy(horizontalTravelFraction = 0.5f)
        }
        // Pre-30 must wait for the fitted frame before migrating pixels permanently.
        if (Build.VERSION.SDK_INT >= 30 || view.isAttachedToWindow) saveRelativePosition(initial)
        return initial
    }

    private fun applyGeometry(
        frame: OverlayContent,
        p: WindowManager.LayoutParams,
        next: FloatingWindowGeometry,
        remap: Boolean,
    ): Boolean {
        val view = frame.lyrics
        val area = next.area
        val areaChanged = geometry?.area != area
        if (areaChanged) gestureActive = false

        val saved = position
        val positionBasis = if (frame.rotationDegrees != 0 && (saved == null || positionUsesLegacyBasis)) {
            next.copy(width = view.measuredWidth, height = view.measuredHeight)
        } else next
        val migrated = if (positionUsesLegacyBasis && saved != null) positionBasis.rebaseLegacyPosition(saved) else null
        if (migrated != null && view.isAttachedToWindow) saveRelativePosition(migrated)
        val relative = migrated ?: saved ?: initialPosition(view, positionBasis)
        val (x, y) = if (isVerticalStrip) {
            val inset = dp(6)
            val stripX = if (stripEdge == StripEdge.RIGHT) {
                (area.width - next.width - inset).coerceAtLeast(0)
            } else {
                inset.coerceAtMost((area.width - next.width).coerceAtLeast(0))
            }
            val stripY = if (remap || areaChanged) {
                ((area.height - next.height) / 2).coerceAtLeast(0)
            } else {
                next.clampY(p.y)
            }
            stripX to stripY
        } else if (remap || areaChanged || migrated != null) {
            next.coordinates(relative)
        } else next.clampX(p.x) to next.clampY(p.y)
        val fitChanged = if (Build.VERSION.SDK_INT >= 30 && p.fitInsetsTypes != area.fitInsetsTypes) {
            p.fitInsetsTypes = area.fitInsetsTypes
            true
        } else false
        val changed = fitChanged || p.width != next.width || p.height != next.height || p.x != x || p.y != y
        p.width = next.width
        p.height = next.height
        p.x = x
        p.y = y
        geometry = next
        return changed
    }

    private fun updateWindowBehavior(): Boolean {
        val view = lyricsView ?: return true
        val p = params ?: return true
        return runCatching {
            p.flags = windowFlagsForCurrentBehavior()
            windowManager.updateViewLayout(view.rootView, p)
            true
        }.getOrElse {
            hideAfterFailure()
            false
        }
    }

    private fun hideAfterFailure() {
        hide(notifyVisibilityChanged = true)
    }

    private fun windowFlagsForCurrentBehavior(): Int {
        var flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        if (Build.VERSION.SDK_INT >= 31) {
            flags = flags or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
        }
        // Two touch-through modes only: lyrics window is always touch-through except in Edit state.
        return if (isEditMode) {
            flags
        } else {
            flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }
    }

    private fun ensureGrabHandle() {
        if (grabHandleWindow != null) return
        val handle = GrabHandleWindow(
            context = windowContext,
            windowManager = windowManager,
            onDragStart = {
                val p = params ?: return@GrabHandleWindow
                grabActive = true
                grabStartX = p.x
                grabStartY = p.y
                content?.setOutlineState(grabActive = true, editActive = isEditMode)
                content?.animate()?.scaleX(1.02f)?.scaleY(1.02f)?.setDuration(120)?.start()
            },
            onDragMove = { dx, dy ->
                moveOverlayBy(dx, dy)
            },
            onDragEnd = {
                grabActive = false
                content?.setOutlineState(grabActive = false, editActive = isEditMode)
                content?.animate()?.scaleX(1f)?.scaleY(1f)?.setDuration(120)?.start()
                params?.let(::saveDraggedPosition)
            },
            onDragCancel = {
                grabActive = false
                content?.setOutlineState(grabActive = false, editActive = isEditMode)
                content?.animate()?.scaleX(1f)?.scaleY(1f)?.setDuration(120)?.start()
                val p = params ?: return@GrabHandleWindow
                val frame = content ?: return@GrabHandleWindow
                p.x = grabStartX
                p.y = grabStartY
                runCatching { windowManager.updateViewLayout(frame.rootView, p) }
                updateGrabHandlePosition()
            },
            onDoubleTapEdit = {
                setEditMode(!isEditMode)
            }
        ).apply {
            locked = FloatingLyricsStyleStore.isLocked(this@FloatingLyricsWindow.context)
        }
        grabHandleWindow = handle
    }

    private fun moveOverlayBy(dx: Int, dy: Int) {
        val p = params ?: return
        val frame = content ?: return
        val bounds = geometry ?: return
        val nx = bounds.clampX(p.x + dx)
        val ny = bounds.clampY(p.y + dy)
        if (nx != p.x || ny != p.y) {
            p.x = nx
            p.y = ny
            runCatching { windowManager.updateViewLayout(frame.rootView, p) }
            updateGrabHandlePosition()
            if (isEditMode) {
                editToolbarWindow?.show(p.x, p.y, p.width, p.height)
            }
        }
    }

    private fun updateGrabHandlePosition() {
        val handle = grabHandleWindow ?: return
        val p = params ?: return
        val g = geometry ?: return
        val hSize = handle.handleSizePx
        val hx: Int
        val hy: Int
        if (isVerticalStrip) {
            hx = if (stripEdge == StripEdge.RIGHT) p.x - hSize else p.x + g.width
            hy = p.y + (g.height - hSize) / 2
        } else {
            hx = if (p.x + g.width + hSize <= g.area.width) p.x + g.width else (p.x - hSize).coerceAtLeast(0)
            hy = p.y + (g.height - hSize) / 2
        }
        handle.show(hx, hy)
    }

    private fun showEditToolbar() {
        val p = params ?: return
        val g = geometry ?: return
        val toolbar = editToolbarWindow ?: OverlayEditToolbarWindow(
            context = windowContext,
            windowManager = windowManager,
            onMoveBy = { dx, dy -> moveOverlayBy(dx, dy) },
            onMoveEnd = { params?.let(::saveDraggedPosition) },
            onResizeStep = { deltaSize, deltaLines ->
                if (deltaSize != 0) {
                    val current = FloatingLyricsStyleStore.getStyle(context).textSizeSp
                    val next = (current + deltaSize * 2f).coerceIn(12f, 36f)
                    FloatingLyricsStyleStore.setTextSize(context, next)
                    applyStyle()
                }
                if (deltaLines != 0 && isVerticalStrip) {
                    stripVisibleLines = (stripVisibleLines + deltaLines).coerceIn(1, 3)
                    scheduleLayout(remap = true, refreshArea = true)
                }
            },
            onToggleOrientation = {
                isVerticalStrip = !isVerticalStrip
                editToolbarWindow?.isVertical = isVerticalStrip
                editToolbarWindow?.applyTheme()
                applyStyle()
                scheduleLayout(remap = true, refreshArea = true)
            },
            onToggleSide = {
                if (isVerticalStrip) {
                    stripEdge = if (stripEdge == StripEdge.RIGHT) StripEdge.LEFT else StripEdge.RIGHT
                    applyStyle()
                    scheduleLayout(remap = true, refreshArea = true)
                } else {
                    val current = FloatingLyricsStyleStore.getStyle(context)
                    val nextGravity = when (current.gravity and Gravity.HORIZONTAL_GRAVITY_MASK) {
                        Gravity.START, Gravity.LEFT -> Gravity.CENTER
                        Gravity.CENTER_HORIZONTAL -> Gravity.END
                        else -> Gravity.START
                    }
                    FloatingLyricsStyleStore.setGravity(context, nextGravity)
                    applyStyle()
                }
            },
            onToggleLock = {
                setLocked(!FloatingLyricsStyleStore.isLocked(context))
            },
            onClose = {
                setEditMode(false)
                onCloseRequested?.invoke() ?: hide()
            },
            onDone = {
                setEditMode(false)
            }
        ).also { editToolbarWindow = it }

        toolbar.isVertical = isVerticalStrip
        toolbar.isLocked = FloatingLyricsStyleStore.isLocked(context)
        toolbar.show(p.x, p.y, p.width.coerceAtLeast(g.width), p.height.coerceAtLeast(g.height))
    }

    private fun dp(value: Int): Int {
        return (value * windowContext.resources.displayMetrics.density).toInt()
    }

    private class OverlayContent(
        val lyrics: FloatingLyricsTextView,
        val strip: VerticalStripView,
        val artworkView: com.andsi.airlyrics.features.album_animation.AlbumArtworkAnimationView,
        var savedStyle: FloatingLyricsStyle,
    ) : RotatingContentLayout(lyrics) {
        var style = savedStyle
        var layout = style.layout
        var isVerticalStrip = false
        var reservePreLyricArtworkSlot = false
        private var grabActiveOutline = false
        private var editActiveOutline = false
        private val outlineRect = RectF()
        private val outlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.5f * resources.displayMetrics.density
            val dash = 4f * resources.displayMetrics.density
            pathEffect = DashPathEffect(floatArrayOf(dash, dash), 0f)
        }

        init {
            addView(strip, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            addView(artworkView, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
            setWillNotDraw(false)
        }

        fun setOutlineState(grabActive: Boolean, editActive: Boolean) {
            if (grabActiveOutline == grabActive && editActiveOutline == editActive) return
            grabActiveOutline = grabActive
            editActiveOutline = editActive
            invalidate()
        }

        override fun dispatchDraw(canvas: android.graphics.Canvas) {
            super.dispatchDraw(canvas)
            if (grabActiveOutline || editActiveOutline) {
                val density = resources.displayMetrics.density
                val inset = 1f * density
                outlineRect.set(inset, inset, width - inset, height - inset)
                outlinePaint.color = ThemeStateHolder.current().accent
                val r = 20f * density
                canvas.drawRoundRect(outlineRect, r, r, outlinePaint)
            }
        }

        private val origin = IntArray(2)
        private val outline = Path()
        private val clip = Region()
        private val touchRegion = Region()
        private val appliedTouchRegion = Region()
        private var obliqueBlur: FloatingBubbleBlurView? = null

        var windowTouchEvent: MotionEvent? = null
            private set

        fun setObliqueBlur(radius: Int, cornerRadius: Float) {
            // SurfaceView blur regions became available in Android 17 QPR2.
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.CINNAMON_BUN ||
                Build.VERSION.SDK_INT_FULL < Build.VERSION_CODES_FULL.CINNAMON_BUN + 2
            ) return
            if (radius == 0) {
                obliqueBlur?.let { removeView(it) }
                obliqueBlur = null
                return
            }
            val blur = obliqueBlur ?: FloatingBubbleBlurView(context).also {
                obliqueBlur = it
                addView(it, 0, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            }
            blur.setEffect(radius, cornerRadius)
        }

        var basePaddingH = 0
        var basePaddingV = 0

        fun syncArtworkPadding(horizontal: Int, vertical: Int, defaultGravity: Int) {
            basePaddingH = horizontal
            basePaddingV = vertical
            val density = resources.displayMetrics.density
            if (!isVerticalStrip && (artworkView.visibility == View.VISIBLE || reservePreLyricArtworkSlot)) {
                val artSize = (56f * density).roundToInt()
                val gap = (12f * density).roundToInt()
                lyrics.setPadding(horizontal + artSize + gap, vertical, horizontal, vertical)
                lyrics.minHeight = artSize + vertical * 2
                lyrics.gravity = Gravity.START or Gravity.CENTER_VERTICAL
                lyrics.textAlignment = View.TEXT_ALIGNMENT_GRAVITY
            } else {
                lyrics.setPadding(horizontal, vertical, horizontal, vertical)
                lyrics.minHeight = 0
                lyrics.gravity = defaultGravity
                lyrics.textAlignment = View.TEXT_ALIGNMENT_GRAVITY
            }
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            if (isVerticalStrip) {
                strip.measure(widthMeasureSpec, heightMeasureSpec)
                preferredWidth = strip.measuredWidth
                preferredHeight = strip.measuredHeight
                setMeasuredDimension(preferredWidth, preferredHeight)
                obliqueBlur?.measure(
                    MeasureSpec.makeMeasureSpec(measuredWidth, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(measuredHeight, MeasureSpec.EXACTLY)
                )
                return
            }
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            if (artworkView.visibility == View.VISIBLE || reservePreLyricArtworkSlot) {
                val artSize = (56f * resources.displayMetrics.density).roundToInt()
                artworkView.measure(
                    MeasureSpec.makeMeasureSpec(artSize, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(artSize, MeasureSpec.EXACTLY)
                )
                val minW = artSize + basePaddingH * 2
                val minH = artSize + basePaddingV * 2
                val w = maxOf(preferredWidth, minW)
                val h = maxOf(preferredHeight, minH)
                if (w != preferredWidth || h != preferredHeight) {
                    preferredWidth = w
                    preferredHeight = h
                    setMeasuredDimension(preferredWidth, preferredHeight)
                }
            }
            obliqueBlur?.measure(
                MeasureSpec.makeMeasureSpec(measuredWidth, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(measuredHeight, MeasureSpec.EXACTLY)
            )
        }

        override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
            if (isVerticalStrip) {
                strip.layout(0, 0, width, height)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.CINNAMON_BUN) {
                    obliqueBlur?.let { blur ->
                        blur.layout(0, 0, width, height)
                        blur.updateRegion(strip)
                    }
                }
                if (Build.VERSION.SDK_INT >= 33 && !appliedTouchRegion.isEmpty) {
                    rootSurfaceControl?.setTouchableRegion(null)
                    appliedTouchRegion.setEmpty()
                }
                return
            }
            super.onLayout(changed, left, top, right, bottom)
            if (artworkView.visibility == View.VISIBLE || reservePreLyricArtworkSlot) {
                val aw = artworkView.measuredWidth
                val ah = artworkView.measuredHeight
                val ax = (lyrics.left + basePaddingH).coerceIn(0, (width - aw).coerceAtLeast(0))
                val ay = ((height - ah) / 2).coerceAtLeast(0)
                artworkView.layout(ax, ay, ax + aw, ay + ah)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.CINNAMON_BUN) {
                obliqueBlur?.let { blur ->
                    blur.layout(0, 0, width, height)
                    blur.updateRegion(lyrics)
                }
            }
            if (Build.VERSION.SDK_INT < 33) return
            val surface = rootSurfaceControl ?: return
            if (layout.isAxisAligned) {
                if (!appliedTouchRegion.isEmpty) {
                    surface.setTouchableRegion(null)
                    appliedTouchRegion.setEmpty()
                }
                return
            }

            getLocationInWindow(origin)
            outline.rewind()
            outline.addRect(0f, 0f, lyrics.width.toFloat(), lyrics.height.toFloat(), Path.Direction.CW)
            outline.transform(lyrics.matrix)
            outline.offset((origin[0] + lyrics.left).toFloat(), (origin[1] + lyrics.top).toFloat())
            clip.set(origin[0], origin[1], origin[0] + width, origin[1] + height)
            touchRegion.setPath(outline, clip)
            // Setting a touch region schedules another layout pass.
            if (touchRegion != appliedTouchRegion) {
                surface.setTouchableRegion(touchRegion)
                appliedTouchRegion.set(touchRegion)
            }
        }

        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            // Some Android versions derive raw coordinates from the event's child transform.
            windowTouchEvent = event
            return try {
                super.dispatchTouchEvent(event)
            } finally {
                windowTouchEvent = null
            }
        }
    }

    private companion object {
        const val DRAG_INSETS_REFRESH_DELAY_MS = 80L
    }
}
