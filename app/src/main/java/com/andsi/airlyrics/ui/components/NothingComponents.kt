package com.andsi.airlyrics.ui.components

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.andsi.airlyrics.design.tokens.AirUiTokens
import com.andsi.airlyrics.ui.model.MainUiHost
import com.andsi.airlyrics.ui.theme.applyLabelStyle
import com.andsi.airlyrics.ui.theme.bindAppearance
import com.andsi.airlyrics.ui.theme.colorAccent
import com.andsi.airlyrics.ui.theme.colorCard
import com.andsi.airlyrics.ui.theme.colorOnPrimaryFill
import com.andsi.airlyrics.ui.theme.colorPrimaryFill
import com.andsi.airlyrics.ui.theme.colorStroke
import com.andsi.airlyrics.ui.theme.colorText
import com.andsi.airlyrics.ui.theme.colorTextStrong

internal fun nothingSectionHeader(host: MainUiHost, title: String): LinearLayout = with(host) {
    LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(24), 0, dp(8))
        val dot = View(host).apply {
            val size = dp(4)
            layoutParams = LinearLayout.LayoutParams(size, size).apply {
                marginEnd = dp(8)
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(colorAccent)
            }
            bindAppearance(this) { (it.background as GradientDrawable).setColor(colorAccent) }
        }
        val text = TextView(host).apply {
            this.text = title
            applyLabelStyle(host, uppercase = true, sizeSp = 12f)
            bindAppearance(this) { it.setTextColor(colorText) }
        }
        addView(dot)
        addView(text)
    }
}

internal fun nothingChip(
    host: MainUiHost,
    text: String,
    selected: Boolean,
    onClick: () -> Unit
): TextView = with(host) {
    TextView(this).apply {
        this.text = text
        isSelected = selected
        gravity = Gravity.CENTER
        applyLabelStyle(host, uppercase = true, sizeSp = 11f)
        minimumHeight = dp(32)
        setPadding(dp(14), dp(6), dp(14), dp(6))
        val bg = GradientDrawable().apply {
            cornerRadius = dp(AirUiTokens.Radius.Pill).toFloat()
        }
        background = bg
        fun applyColors() {
            if (isSelected) {
                bg.setColor(colorPrimaryFill)
                bg.setStroke(dp(1), colorPrimaryFill)
                setTextColor(colorOnPrimaryFill)
            } else {
                bg.setColor(Color.TRANSPARENT)
                bg.setStroke(dp(1), colorStroke)
                setTextColor(colorTextStrong)
            }
        }
        applyColors()
        bindAppearance(this) { applyColors() }
        setOnClickListener {
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            onClick()
        }
    }
}

internal fun nothingSegmentedControl(
    host: MainUiHost,
    options: List<String>,
    selectedIndex: Int,
    onSelected: (Int) -> Unit
): LinearLayout = with(host) {
    var currentIndex = selectedIndex.coerceIn(0, (options.size - 1).coerceAtLeast(0))
    val container = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        val pad = dp(3)
        setPadding(pad, pad, pad, pad)
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(44)
        )
        val bg = GradientDrawable().apply {
            cornerRadius = dp(AirUiTokens.Radius.Pill).toFloat()
        }
        background = bg
        bindAppearance(this) {
            bg.setColor(colorCard)
            bg.setStroke(dp(1), colorStroke)
        }
    }
    val segmentViews = mutableListOf<TextView>()
    fun updateSegments() {
        segmentViews.forEachIndexed { idx, tv ->
            val selected = idx == currentIndex
            val bg = tv.background as GradientDrawable
            if (selected) {
                bg.setColor(colorPrimaryFill)
                tv.setTextColor(colorOnPrimaryFill)
            } else {
                bg.setColor(Color.TRANSPARENT)
                tv.setTextColor(colorText)
            }
        }
    }
    options.forEachIndexed { index, label ->
        val seg = TextView(host).apply {
            text = label
            gravity = Gravity.CENTER
            applyLabelStyle(host, uppercase = true, sizeSp = 11f)
            maxLines = 1
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
            background = GradientDrawable().apply {
                cornerRadius = dp(AirUiTokens.Radius.Pill).toFloat()
            }
            setOnClickListener {
                if (currentIndex != index) {
                    currentIndex = index
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    updateSegments()
                    onSelected(index)
                }
            }
        }
        segmentViews += seg
        container.addView(seg)
    }
    host.bindAppearance(container) { updateSegments() }
    updateSegments()
    return container
}

internal class NothingDottedDividerView(context: Context) : View(context) {
    private val density = context.resources.displayMetrics.density
    private val radius = 1f * density
    private val pitch = 6f * density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var dotColor: Int = Color.DKGRAY

    fun setDotColor(color: Int) {
        if (dotColor != color) {
            dotColor = color
            invalidate()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val h = (12 * density).toInt()
        setMeasuredDimension(getDefaultSize(suggestedMinimumWidth, widthMeasureSpec), resolveSize(h, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        paint.color = dotColor
        val cy = height / 2f
        var x = radius
        while (x <= width - radius) {
            canvas.drawCircle(x, cy, radius, paint)
            x += pitch
        }
    }
}

internal fun nothingDottedDivider(host: MainUiHost): View = with(host) {
    NothingDottedDividerView(this).apply {
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            setMargins(0, dp(8), 0, dp(8))
        }
        bindAppearance(this) { it.setDotColor(colorStroke) }
    }
}
