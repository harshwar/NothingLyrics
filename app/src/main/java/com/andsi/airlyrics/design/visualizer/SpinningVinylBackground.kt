package com.andsi.airlyrics.design.visualizer

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * D1: Spinning vinyl record background with centered circular album artwork.
 */
internal class SpinningVinylBackground {
    private val discPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val groovePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f
    }
    private val artPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val clipPath = Path()
    private val artRect = RectF()

    private var angleDeg = 0f
    private var angularVelDegPerSec = 0f
    private var albumArt: Bitmap? = null

    fun setAlbumArt(bitmap: Bitmap?) {
        albumArt = bitmap
    }

    fun update(dtMs: Long, isPlaying: Boolean) {
        val dtSec = dtMs.coerceIn(0L, 250L) / 1000f
        val targetVel = if (isPlaying) 72f else 0f // ~12 RPM
        angularVelDegPerSec += (targetVel - angularVelDegPerSec) * (dtSec * 4f).coerceIn(0f, 1f)
        angleDeg = (angleDeg + angularVelDegPerSec * dtSec) % 360f
    }

    fun draw(canvas: Canvas, width: Int, height: Int, brightnessCap: Float, globalDim: Float) {
        if (width <= 0 || height <= 0) return
        val cx = width / 2f
        val cy = height / 2f
        val radius = min(width, height) * 0.39f
        val masterAlpha = (brightnessCap * globalDim).coerceIn(0f, 1f)
        val byteAlpha = (masterAlpha * 255f).roundToInt().coerceIn(0, 255)
        if (byteAlpha <= 2) return

        canvas.save()
        canvas.rotate(angleDeg, cx, cy)

        // Outer vinyl disc
        discPaint.color = Color.argb((byteAlpha * 0.45f).roundToInt(), 20, 20, 20)
        canvas.drawCircle(cx, cy, radius, discPaint)

        // Concentric vinyl grooves
        groovePaint.color = Color.argb((byteAlpha * 0.38f).roundToInt(), 90, 90, 90)
        val grooveStep = (radius * 0.06f).coerceAtLeast(6f)
        var r = radius * 0.44f
        while (r < radius * 0.96f) {
            canvas.drawCircle(cx, cy, r, groovePaint)
            r += grooveStep
        }

        // Subtle specular sheen arc
        groovePaint.color = Color.argb((byteAlpha * 0.55f).roundToInt(), 180, 180, 180)
        artRect.set(cx - radius * 0.8f, cy - radius * 0.8f, cx + radius * 0.8f, cy + radius * 0.8f)
        canvas.drawArc(artRect, -35f, 45f, false, groovePaint)
        canvas.drawArc(artRect, 145f, 45f, false, groovePaint)

        // Centered circular album artwork label
        val artRadius = radius * 0.38f
        val art = albumArt
        if (art != null && !art.isRecycled) {
            clipPath.rewind()
            clipPath.addCircle(cx, cy, artRadius, Path.Direction.CW)
            canvas.save()
            canvas.clipPath(clipPath)
            artRect.set(cx - artRadius, cy - artRadius, cx + artRadius, cy + artRadius)
            artPaint.alpha = (byteAlpha * 0.95f).roundToInt().coerceIn(0, 255)
            canvas.drawBitmap(art, null, artRect, artPaint)
            canvas.restore()
        } else {
            discPaint.color = Color.argb((byteAlpha * 0.65f).roundToInt(), 215, 25, 33)
            canvas.drawCircle(cx, cy, artRadius, discPaint)
        }

        // Center spindle hole
        discPaint.color = Color.BLACK
        canvas.drawCircle(cx, cy, radius * 0.06f, discPaint)
        canvas.restore()
    }
}
