package com.andsi.airlyrics.floating

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import com.andsi.airlyrics.design.theme.ThemeStateHolder
import kotlin.math.hypot

@SuppressLint("ViewConstructor")
internal class GrabHandleWindow(
    private val context: Context,
    private val windowManager: WindowManager,
    private val onDragStart: () -> Unit,
    private val onDragMove: (dx: Int, dy: Int) -> Unit,
    private val onDragEnd: () -> Unit,
    private val onDragCancel: () -> Unit,
    private val onDoubleTapEdit: () -> Unit
) {
    private val density = context.resources.displayMetrics.density
    val handleSizePx = (48 * density).toInt()
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val handler = Handler(Looper.getMainLooper())

    var holdDurationMs: Long = 600L
    var locked: Boolean = false
    var fadeWhenIdle: Boolean = true
    private var attached = false
    private var dragging = false

    private val handleView = object : View(context) {
        private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val lockPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.5f * density
        }

        override fun onDraw(canvas: Canvas) {
            val theme = ThemeStateHolder.current()
            dotPaint.color = theme.overlayGrip
            val cx = width / 2f
            val cy = height / 2f
            val r = 2f * density
            val gap = 8f * density
            if (locked) {
                lockPaint.color = theme.overlayGrip
                canvas.drawCircle(cx, cy, 6f * density, lockPaint)
            } else {
                canvas.drawCircle(cx - gap, cy, r, dotPaint)
                canvas.drawCircle(cx, cy, r, dotPaint)
                canvas.drawCircle(cx + gap, cy, r, dotPaint)
            }
        }
    }.apply {
        contentDescription = "Move or edit lyrics overlay"
        var downX = 0f
        var downY = 0f
        var lastRawX = 0f
        var lastRawY = 0f
        var lastTapTime = 0L

        val longPressRunnable = Runnable {
            if (!locked) {
                dragging = true
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                alpha = 1f
                onDragStart()
            }
        }

        val idleFadeRunnable = Runnable {
            if (fadeWhenIdle && !dragging) {
                animate().alpha(0.25f).setDuration(200).start()
            }
        }

        setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    handler.removeCallbacks(idleFadeRunnable)
                    v.animate().alpha(1f).setDuration(120).start()
                    downX = event.rawX
                    downY = event.rawY
                    lastRawX = downX
                    lastRawY = downY
                    dragging = false
                    handler.postDelayed(longPressRunnable, holdDurationMs.coerceIn(300L, 1000L))
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dxTotal = event.rawX - downX
                    val dyTotal = event.rawY - downY
                    if (!dragging && hypot(dxTotal, dyTotal) > touchSlop) {
                        handler.removeCallbacks(longPressRunnable)
                    } else if (dragging) {
                        val dx = (event.rawX - lastRawX).toInt()
                        val dy = (event.rawY - lastRawY).toInt()
                        lastRawX += dx
                        lastRawY += dy
                        if (dx != 0 || dy != 0) onDragMove(dx, dy)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    handler.removeCallbacks(longPressRunnable)
                    if (dragging) {
                        dragging = false
                        onDragEnd()
                    } else {
                        val now = System.currentTimeMillis()
                        if (now - lastTapTime < 300L) {
                            lastTapTime = 0L
                            onDoubleTapEdit()
                        } else {
                            lastTapTime = now
                        }
                    }
                    handler.postDelayed(idleFadeRunnable, 3000L)
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    handler.removeCallbacks(longPressRunnable)
                    if (dragging) {
                        dragging = false
                        onDragCancel()
                    }
                    handler.postDelayed(idleFadeRunnable, 3000L)
                    true
                }
                else -> false
            }
        }
    }

    private val params = WindowManager.LayoutParams(
        handleSizePx,
        handleSizePx,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or Gravity.START
    }

    private val externalIdleFade = Runnable {
        if (fadeWhenIdle && !dragging) {
            handleView.animate().alpha(0.25f).setDuration(200).start()
        }
    }

    fun show(x: Int, y: Int) {
        val (clampedX, clampedY) = clampOutsideGestureInsets(x, y)
        params.x = clampedX
        params.y = clampedY
        if (!attached) {
            runCatching {
                windowManager.addView(handleView, params)
                attached = true
            }
        } else {
            runCatching { windowManager.updateViewLayout(handleView, params) }
        }
        handleView.invalidate()
        handler.removeCallbacks(externalIdleFade)
        if (fadeWhenIdle) {
            handler.postDelayed(externalIdleFade, 3000L)
        } else {
            handleView.alpha = 1f
        }
    }

    fun refreshTheme() {
        if (attached) handleView.invalidate()
    }

    private fun clampOutsideGestureInsets(x: Int, y: Int): Pair<Int, Int> {
        if (Build.VERSION.SDK_INT >= 30) {
            val metrics = windowManager.currentWindowMetrics
            val bounds = metrics.bounds
            val gestureInsets = metrics.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.systemGestures() or WindowInsets.Type.displayCutout()
            )
            val sysInsets = metrics.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars()
            )
            val minX = (bounds.left + maxOf(gestureInsets.left, sysInsets.left)).coerceAtMost(bounds.right - handleSizePx)
            val maxX = (bounds.right - maxOf(gestureInsets.right, sysInsets.right) - handleSizePx).coerceAtLeast(minX)
            val minY = (bounds.top + maxOf(gestureInsets.top, sysInsets.top)).coerceAtMost(bounds.bottom - handleSizePx)
            val maxY = (bounds.bottom - maxOf(gestureInsets.bottom, sysInsets.bottom) - handleSizePx).coerceAtLeast(minY)
            return x.coerceIn(minX, maxX) to y.coerceIn(minY, maxY)
        }
        val dm = context.resources.displayMetrics
        val maxX = (dm.widthPixels - handleSizePx).coerceAtLeast(0)
        val maxY = (dm.heightPixels - handleSizePx).coerceAtLeast(0)
        return x.coerceIn(0, maxX) to y.coerceIn(0, maxY)
    }

    fun hide() {
        handler.removeCallbacksAndMessages(null)
        handleView.animate().cancel()
        if (dragging) {
            dragging = false
            onDragCancel()
        }
        if (!attached) return
        runCatching { windowManager.removeViewImmediate(handleView) }
        attached = false
    }
}
