package com.andsi.airlyrics.ui.components

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import com.andsi.airlyrics.design.theme.ThemeStateHolder
import kotlin.math.roundToInt

class DottedProgressBarView(context: Context) : View(context) {
    var progress: Float = 0f
        set(value) {
            val clamped = value.coerceIn(0f, 1f)
            if (field != clamped) {
                field = clamped
                invalidate()
            }
        }

    private val density = context.resources.displayMetrics.density
    private val dotRadius = 1.5f * density
    private val pitch = 6f * density
    private val playheadRadius = 3.5f * density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var dotXs = FloatArray(0)

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val usable = (w - playheadRadius * 2).coerceAtLeast(0f)
        val count = ((usable / pitch).toInt() + 1).coerceAtLeast(1)
        dotXs = FloatArray(count) { i -> playheadRadius + i * pitch }
    }

    override fun onDraw(canvas: Canvas) {
        val theme = ThemeStateHolder.current()
        val cy = height / 2f
        val playX = if (dotXs.isEmpty()) 0f else dotXs.first() + (dotXs.last() - dotXs.first()) * progress
        for (x in dotXs) {
            paint.color = if (x <= playX) theme.primaryFill else theme.outline
            canvas.drawCircle(x, cy, dotRadius, paint)
        }
        paint.color = theme.accent
        canvas.drawCircle(playX, cy, playheadRadius, paint)
    }
}

class DottedSliderView(context: Context) : View(context) {
    var value: Float = 0.5f
        set(v) {
            val clamped = v.coerceIn(0f, 1f)
            if (field != clamped) {
                field = clamped
                invalidate()
            }
        }
    var onValueChanged: ((Float) -> Unit)? = null
    var onDragStart: (() -> Unit)? = null
    var onDragEnd: (() -> Unit)? = null
    var onDragCancel: (() -> Unit)? = null

    private val density = context.resources.displayMetrics.density
    private val dotRadius = 1.5f * density
    private val pitch = 6f * density
    private val thumbRadius = 10f * density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var dotXs = FloatArray(0)
    private var lastHapticStep = -1

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val minH = (48 * density).toInt()
        setMeasuredDimension(getDefaultSize(suggestedMinimumWidth, widthMeasureSpec), resolveSize(minH, heightMeasureSpec))
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val usable = (w - thumbRadius * 2).coerceAtLeast(0f)
        val count = ((usable / pitch).toInt() + 1).coerceAtLeast(1)
        dotXs = FloatArray(count) { i -> thumbRadius + i * pitch }
    }

    override fun onDraw(canvas: Canvas) {
        val theme = ThemeStateHolder.current()
        val isRtl = layoutDirection == LAYOUT_DIRECTION_RTL
        val cy = height / 2f
        val thumbX = if (dotXs.isEmpty()) 0f else if (isRtl) {
            dotXs.last() - (dotXs.last() - dotXs.first()) * value
        } else {
            thumbRadius + ((width - thumbRadius * 2).coerceAtLeast(0f)) * value
        }
        for (x in dotXs) {
            paint.color = if (if (isRtl) x >= thumbX else x <= thumbX) theme.accent else theme.outline
            canvas.drawCircle(x, cy, dotRadius, paint)
        }
        paint.color = theme.primaryFill
        canvas.drawCircle(thumbX, cy, thumbRadius, paint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) return false
        val isRtl = layoutDirection == LAYOUT_DIRECTION_RTL
        val usable = (width - thumbRadius * 2).coerceAtLeast(1f)
        fun fractionForX(x: Float): Float {
            val raw = ((x - thumbRadius) / usable).coerceIn(0f, 1f)
            return if (isRtl) 1f - raw else raw
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                onDragStart?.invoke()
                val next = fractionForX(event.x)
                val step = (next * 20).roundToInt()
                if (step != lastHapticStep) {
                    lastHapticStep = step
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                }
                value = next
                onValueChanged?.invoke(next)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                val next = fractionForX(event.x)
                val step = (next * 20).roundToInt()
                if (step != lastHapticStep) {
                    lastHapticStep = step
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                }
                value = next
                onValueChanged?.invoke(next)
                return true
            }
            MotionEvent.ACTION_UP -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                onDragEnd?.invoke()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                onDragCancel?.invoke()
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}
