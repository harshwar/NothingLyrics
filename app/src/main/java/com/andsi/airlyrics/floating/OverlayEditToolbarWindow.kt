package com.andsi.airlyrics.floating

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import com.andsi.airlyrics.design.theme.ThemeStateHolder
import kotlin.math.roundToInt

/**
 * Compact Edit-state pill toolbar (Section 9.5 & 14.9):
 * 40 dp icon buttons (move, resize, orientation, side, lock, close, done)
 * on surface3 with a 1 dp outline and a 15 s inactivity timeout.
 */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
internal class OverlayEditToolbarWindow(
    private val context: Context,
    private val windowManager: WindowManager,
    private val onMoveBy: (dx: Int, dy: Int) -> Unit,
    private val onMoveEnd: () -> Unit,
    private val onResizeStep: (deltaSize: Int, deltaLines: Int) -> Unit,
    private val onToggleOrientation: () -> Unit,
    private val onToggleSide: () -> Unit,
    private val onToggleLock: () -> Unit,
    private val onClose: () -> Unit,
    private val onDone: () -> Unit,
) {
    private val density = context.resources.displayMetrics.density
    private val handler = Handler(Looper.getMainLooper())
    private var attached = false
    private var resizeExpanded = false
    var timeoutMs: Long = DEFAULT_TIMEOUT_MS
    var isVertical: Boolean = false
    var isLocked: Boolean = false

    private val timeoutRunnable = Runnable { onDone() }

    private val rootContainer = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
    }

    private val pillRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        val padH = dp(6)
        val padV = dp(4)
        setPadding(padH, padV, padH, padV)
    }

    private val resizeRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        val padH = dp(8)
        val padV = dp(4)
        setPadding(padH, padV, padH, padV)
        visibility = View.GONE
    }

    private lateinit var moveButton: TextView
    private lateinit var resizeButton: TextView
    private lateinit var orientButton: TextView
    private lateinit var sideButton: TextView
    private lateinit var lockButton: TextView
    private lateinit var closeButton: TextView
    private lateinit var doneButton: TextView
    private lateinit var linesDownButton: TextView
    private lateinit var linesUpButton: TextView

    init {
        buildButtons()
        rootContainer.addView(pillRow)
        val resizeLp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(6) }
        rootContainer.addView(resizeRow, resizeLp)
        applyTheme()
    }

    private fun buildButtons() {
        moveButton = makeIconButton("✥", "Move")
        var lastX = 0f
        var lastY = 0f
        moveButton.setOnTouchListener { _, event ->
            resetTimeout()
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lastX = event.rawX
                    lastY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - lastX).toInt()
                    val dy = (event.rawY - lastY).toInt()
                    lastX += dx
                    lastY += dy
                    if (dx != 0 || dy != 0) onMoveBy(dx, dy)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    onMoveEnd()
                    true
                }
                else -> false
            }
        }

        resizeButton = makeIconButton("⇔", "Resize") {
            resizeExpanded = !resizeExpanded
            resizeRow.visibility = if (resizeExpanded) View.VISIBLE else View.GONE
            if (attached) runCatching { windowManager.updateViewLayout(rootContainer, params) }
            resetTimeout()
        }
        orientButton = makeIconButton("⟲", "Orientation") {
            resetTimeout()
            onToggleOrientation()
        }
        sideButton = makeIconButton("⇄", "Side") {
            resetTimeout()
            onToggleSide()
        }
        lockButton = makeIconButton("🔓", "Lock") {
            resetTimeout()
            onToggleLock()
        }
        closeButton = makeIconButton("✕", "Close") {
            handler.removeCallbacks(timeoutRunnable)
            onClose()
        }
        doneButton = makeIconButton("✓", "Done") {
            handler.removeCallbacks(timeoutRunnable)
            onDone()
        }

        listOf(moveButton, resizeButton, orientButton, sideButton, lockButton, closeButton, doneButton)
            .forEach { pillRow.addView(it) }

        val sizeDown = makeIconButton("A-", "Smaller") {
            resetTimeout()
            onResizeStep(-1, 0)
        }
        val sizeUp = makeIconButton("A+", "Larger") {
            resetTimeout()
            onResizeStep(1, 0)
        }
        linesDownButton = makeIconButton("L-", "Fewer lines") {
            resetTimeout()
            onResizeStep(0, -1)
        }
        linesUpButton = makeIconButton("L+", "More lines") {
            resetTimeout()
            onResizeStep(0, 1)
        }
        listOf(sizeDown, sizeUp, linesDownButton, linesUpButton).forEach { resizeRow.addView(it) }
    }

    private fun makeIconButton(
        label: String,
        desc: String,
        onClick: (() -> Unit)? = null
    ): TextView = TextView(context).apply {
        val btnSize = dp(40)
        layoutParams = LinearLayout.LayoutParams(btnSize, btnSize)
        gravity = Gravity.CENTER
        text = label
        textSize = 15f
        typeface = Typeface.DEFAULT_BOLD
        contentDescription = desc
        if (onClick != null) setOnClickListener { onClick() }
    }

    private val params = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or Gravity.START
    }

    fun applyTheme() {
        val theme = ThemeStateHolder.current()
        val strokePx = dp(1).coerceAtLeast(1)
        pillRow.background = GradientDrawable().apply {
            cornerRadius = dp(24).toFloat()
            setColor(theme.overlayEditBg)
            setStroke(strokePx, theme.overlayEditOutline)
        }
        resizeRow.background = GradientDrawable().apply {
            cornerRadius = dp(20).toFloat()
            setColor(theme.overlayEditBg)
            setStroke(strokePx, theme.overlayEditOutline)
        }
        for (i in 0 until pillRow.childCount) {
            (pillRow.getChildAt(i) as? TextView)?.setTextColor(theme.overlayEditIcons)
        }
        for (i in 0 until resizeRow.childCount) {
            (resizeRow.getChildAt(i) as? TextView)?.setTextColor(theme.overlayEditIcons)
        }
        doneButton.setTextColor(theme.accent)
        lockButton.text = if (isLocked) "🔒" else "🔓"
        val lineVis = if (isVertical) View.VISIBLE else View.GONE
        linesDownButton.visibility = lineVis
        linesUpButton.visibility = lineVis
    }

    fun show(anchorX: Int, anchorY: Int, anchorWidth: Int, anchorHeight: Int) {
        applyTheme()
        rootContainer.measure(
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val toolbarW = rootContainer.measuredWidth.coerceAtLeast(dp(280))
        val toolbarH = rootContainer.measuredHeight.coerceAtLeast(dp(48))
        val (screenW, screenH, topInset, bottomInset) = displayBounds()

        val desiredX = anchorX + (anchorWidth - toolbarW) / 2
        val desiredY = if (anchorY + anchorHeight + dp(8) + toolbarH <= screenH - bottomInset) {
            anchorY + anchorHeight + dp(8)
        } else {
            (anchorY - toolbarH - dp(8)).coerceAtLeast(topInset)
        }

        params.x = desiredX.coerceIn(dp(8), (screenW - toolbarW - dp(8)).coerceAtLeast(dp(8)))
        params.y = desiredY.coerceIn(topInset, (screenH - toolbarH - bottomInset).coerceAtLeast(topInset))

        if (!attached) {
            runCatching {
                windowManager.addView(rootContainer, params)
                attached = true
            }
        } else {
            runCatching { windowManager.updateViewLayout(rootContainer, params) }
        }
        if (attached) resetTimeout()
    }

    fun resetTimeout() {
        handler.removeCallbacks(timeoutRunnable)
        handler.postDelayed(timeoutRunnable, timeoutMs)
    }

    fun hide() {
        handler.removeCallbacks(timeoutRunnable)
        resizeExpanded = false
        resizeRow.visibility = View.GONE
        if (!attached) return
        runCatching { windowManager.removeViewImmediate(rootContainer) }
        attached = false
    }

    private fun displayBounds(): IntArray {
        if (Build.VERSION.SDK_INT >= 30) {
            val metrics = windowManager.currentWindowMetrics
            val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
            )
            return intArrayOf(metrics.bounds.width(), metrics.bounds.height(), insets.top, insets.bottom)
        }
        val dm = context.resources.displayMetrics
        return intArrayOf(dm.widthPixels, dm.heightPixels, 0, 0)
    }

    private fun dp(value: Int): Int = (value * density).roundToInt()

    companion object {
        const val DEFAULT_TIMEOUT_MS = 15_000L
    }
}
