package com.andsi.airlyrics.floating

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import android.util.TypedValue
import android.view.View
import androidx.core.graphics.withRotation
import com.andsi.airlyrics.design.theme.ThemeStateHolder
import com.andsi.airlyrics.ui.theme.NothingTypography

enum class StripEdge { LEFT, RIGHT }

/**
 * Vertical side strip renderer following Section 9.6:
 * - Right edge: 90 deg CCW (-90f), bottom-to-top, letter bottoms face right bezel.
 * - Left edge: 90 deg CW (+90f), top-to-bottom, letter bottoms face left bezel.
 * - Multiple lines sit in columns from centre toward the bezel.
 */
class VerticalStripView(context: Context) : View(context) {
    var edge: StripEdge = StripEdge.RIGHT
        set(value) {
            field = value
            invalidate()
        }
    var panelMode: Boolean = true
        set(value) {
            field = value
            invalidate()
        }
    var panelAlpha: Int = 204
        set(value) {
            field = value.coerceIn(0, 255)
            invalidate()
        }
    var lines: List<String> = emptyList()
        set(value) {
            field = value
            invalidate()
        }
    var activeIndex: Int = 0
        set(value) {
            field = value
            invalidate()
        }
    var textSizeSp: Float = 16f
        set(value) {
            field = value
            invalidate()
        }

    private val density = context.resources.displayMetrics.density
    private val baseTypeface = NothingTypography.geistSans(context)
    private val boldTypeface = Typeface.create(baseTypeface, Typeface.BOLD)
    private val panelPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val outlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
    }
    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val panelRect = RectF()

    override fun onDraw(canvas: Canvas) {
        val theme = ThemeStateHolder.current()
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        if (panelMode) {
            val radius = 18f * density
            panelRect.set(0f, 0f, w, h)
            val baseBg = theme.overlayPanelBg
            panelPaint.color = android.graphics.Color.argb(
                panelAlpha,
                android.graphics.Color.red(baseBg),
                android.graphics.Color.green(baseBg),
                android.graphics.Color.blue(baseBg)
            )
            outlinePaint.color = theme.overlayPanelOutline
            canvas.drawRoundRect(panelRect, radius, radius, panelPaint)
            canvas.drawRoundRect(panelRect, radius, radius, outlinePaint)
        }

        if (lines.isEmpty()) return
        val padV = 12f * density
        val maxTextLen = (h - padV * 2).coerceAtLeast(1f)
        val colCount = lines.size.coerceAtLeast(1)
        val colWidth = w / colCount

        for ((index, rawLine) in lines.withIndex()) {
            val isActive = index == activeIndex
            textPaint.color = if (isActive) theme.overlayActiveLyric else theme.overlayNeighbourLines
            textPaint.typeface = if (isActive) boldTypeface else baseTypeface
            textPaint.textSize = TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP,
                textSizeSp * if (isActive) 1f else 0.85f,
                resources.displayMetrics
            )
            if (!panelMode) {
                textPaint.setShadowLayer(4f * density, 0f, 0f, theme.overlayHalo)
            } else {
                textPaint.clearShadowLayer()
            }

            val minTextPx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 10f, resources.displayMetrics)
            val stepPx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 1f, resources.displayMetrics)
            var display = rawLine
            while (textPaint.measureText(display) > maxTextLen && textPaint.textSize > minTextPx) {
                textPaint.textSize -= stepPx
            }
            display = TextUtils.ellipsize(display, textPaint, maxTextLen, TextUtils.TruncateAt.END).toString()

            // First line nearest centre, later lines closer to bezel
            val colCenterX = if (edge == StripEdge.RIGHT) {
                colWidth * (index + 0.5f)
            } else {
                w - colWidth * (index + 0.5f)
            }
            val fm = textPaint.fontMetrics
            val baselineOffset = -(fm.ascent + fm.descent) / 2f

            if (edge == StripEdge.RIGHT) {
                canvas.withRotation(-90f, colCenterX, h / 2f) {
                    textPaint.textAlign = Paint.Align.LEFT
                    val startX = colCenterX - maxTextLen / 2f
                    canvas.drawText(display, startX, h / 2f + baselineOffset, textPaint)
                }
            } else {
                canvas.withRotation(90f, colCenterX, h / 2f) {
                    textPaint.textAlign = Paint.Align.LEFT
                    val startX = colCenterX - maxTextLen / 2f
                    canvas.drawText(display, startX, h / 2f + baselineOffset, textPaint)
                }
            }
        }
    }
}
