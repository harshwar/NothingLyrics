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
import com.andsi.airlyrics.ui.theme.colorTextMuted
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
        applyLabelStyle(host, uppercase = true, sizeSp = 13f)
        minimumHeight = dp(46)
        setPadding(dp(18), dp(10), dp(18), dp(10))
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

internal fun nothingSearchBar(
    host: MainUiHost,
    hintText: String = "Search settings...",
    onQueryChanged: (String) -> Unit
): LinearLayout = with(host) {
    LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        val bg = GradientDrawable().apply { cornerRadius = dp(AirUiTokens.Radius.Card).toFloat() }
        background = bg
        setPadding(dp(16), dp(6), dp(12), dp(6))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(12) }

        val input = android.widget.EditText(this@with).apply {
            hint = hintText
            background = null
            textSize = 14f
            isSingleLine = true
            layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f)
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    onQueryChanged(s?.toString()?.trim().orEmpty())
                }
                override fun afterTextChanged(s: android.text.Editable?) = Unit
            })
        }
        val clearBtn = TextView(this@with).apply {
            text = "✕"
            textSize = 14f
            visibility = View.GONE
            setPadding(dp(10), dp(8), dp(10), dp(8))
            setOnClickListener { input.setText("") }
        }
        input.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                clearBtn.visibility = if (s.isNullOrEmpty()) View.GONE else View.VISIBLE
            }
            override fun afterTextChanged(s: android.text.Editable?) = Unit
        })
        bindAppearance(this) {
            bg.setColor(colorCard)
            bg.setStroke(dp(1), colorStroke)
            input.setTextColor(colorTextStrong)
            input.setHintTextColor(host.colorTextMuted)
            clearBtn.setTextColor(host.colorTextMuted)
        }
        addView(input)
        addView(clearBtn)
    }
}

internal fun nothingDropdownCard(
    host: MainUiHost,
    title: String,
    summary: String = "",
    defaultExpanded: Boolean = false,
    keywords: String = "",
    contentBuilder: LinearLayout.() -> Unit
): Pair<LinearLayout, (String) -> Unit> = with(host) {
    var expanded = defaultExpanded
    val body = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        visibility = if (expanded) View.VISIBLE else View.GONE
        setPadding(dp(14), dp(10), dp(14), dp(14))
        contentBuilder()
    }
    // Flatten inner wireframe card borders so dropdowns look tonal instead of skeletony.
    fun flattenInnerCards(v: View) {
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) {
                val child = v.getChildAt(i)
                val bg = child.background
                if (child is LinearLayout && bg is GradientDrawable) {
                    bg.setStroke(0, Color.TRANSPARENT)
                    bg.setColor(0x0DFFFFFF)
                    bg.cornerRadius = dp(16).toFloat()
                }
                flattenInnerCards(child)
            }
        }
    }
    flattenInnerCards(body)

    val chevron = TextView(this@with).apply {
        text = if (expanded) "▾" else "▸"
        textSize = 14f
        gravity = Gravity.CENTER
        setPadding(dp(10), dp(4), dp(10), dp(4))
        background = GradientDrawable().apply {
            cornerRadius = dp(99).toFloat()
            setColor(0x14FFFFFF)
        }
    }
    val titleView = TextView(this@with).apply {
        text = title
        applyLabelStyle(host, uppercase = true, sizeSp = 13.5f)
    }
    val summaryView = TextView(this@with).apply {
        text = summary
        textSize = 12f
        visibility = if (summary.isNotBlank()) View.VISIBLE else View.GONE
    }
    val headerBg = GradientDrawable().apply {
        cornerRadius = dp(20).toFloat()
    }
    val header = LinearLayout(this@with).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(54)
        setPadding(dp(16), dp(12), dp(14), dp(12))
        background = headerBg
        isClickable = true
        isFocusable = true
        addView(LinearLayout(this@with).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            addView(titleView)
            addView(summaryView)
        })
        addView(chevron)
        setOnClickListener {
            expanded = !expanded
            body.visibility = if (expanded) View.VISIBLE else View.GONE
            chevron.text = if (expanded) "▾" else "▸"
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
    }
    val cardBg = GradientDrawable().apply {
        cornerRadius = dp(22).toFloat()
    }
    val cardView = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = cardBg
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            bottomMargin = dp(12)
        }
        addView(header)
        addView(body)
    }
    bindAppearance(cardView) {
        cardBg.setColor(colorCard)
        headerBg.setColor(androidx.core.graphics.ColorUtils.blendARGB(colorCard, colorTextStrong, 0.06f))
        titleView.setTextColor(colorTextStrong)
        summaryView.setTextColor(host.colorTextMuted)
        chevron.setTextColor(colorTextStrong)
    }
    fun collectTexts(v: View, out: StringBuilder) {
        if (v is TextView) out.append(' ').append(v.text)
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) collectTexts(v.getChildAt(i), out)
        }
    }
    val filter: (String) -> Unit = { q ->
        if (q.isBlank()) {
            cardView.visibility = View.VISIBLE
            body.visibility = if (expanded) View.VISIBLE else View.GONE
            chevron.text = if (expanded) "▾" else "▸"
        } else {
            val haystack = StringBuilder(title).append(' ').append(summary).append(' ').append(keywords)
            collectTexts(body, haystack)
            val matched = haystack.toString().contains(q, ignoreCase = true)
            cardView.visibility = if (matched) View.VISIBLE else View.GONE
            if (matched) {
                body.visibility = View.VISIBLE
                chevron.text = "▾"
            }
        }
    }
    cardView to filter
}
