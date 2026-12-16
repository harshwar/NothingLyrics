package com.andsi.airlyrics.ui.theme

import android.content.Context
import android.graphics.Typeface
import android.util.TypedValue
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import com.andsi.airlyrics.R

internal object NothingTypography {
    @Volatile private var geistSansCache: Typeface? = null
    @Volatile private var dotoCache: Typeface? = null
    @Volatile private var spaceMonoCache: Typeface? = null
    @Volatile private var spaceMonoBoldCache: Typeface? = null

    fun geistSans(context: Context): Typeface =
        geistSansCache ?: ResourcesCompat.getFont(context, R.font.geist_sans)
            ?.also { geistSansCache = it } ?: Typeface.SANS_SERIF

    fun doto(context: Context): Typeface =
        dotoCache ?: ResourcesCompat.getFont(context, R.font.doto)
            ?.also { dotoCache = it } ?: Typeface.DEFAULT_BOLD

    fun spaceMono(context: Context): Typeface =
        spaceMonoCache ?: ResourcesCompat.getFont(context, R.font.space_mono_regular)
            ?.also { spaceMonoCache = it } ?: Typeface.MONOSPACE

    fun spaceMonoBold(context: Context): Typeface =
        spaceMonoBoldCache ?: ResourcesCompat.getFont(context, R.font.space_mono_bold)
            ?.also { spaceMonoBoldCache = it } ?: Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
}

internal fun TextView.applyDisplayStyle(context: Context, sizeSp: Float = 32f) {
    typeface = Typeface.create(NothingTypography.doto(context), Typeface.BOLD)
    setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
    letterSpacing = 0f
}

internal fun TextView.applyTitleStyle(context: Context, sizeSp: Float = 20f, bold: Boolean = false) {
    typeface = if (bold) Typeface.create(NothingTypography.geistSans(context), Typeface.BOLD)
    else NothingTypography.geistSans(context)
    setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
    letterSpacing = if (sizeSp >= 26f) -0.01f else 0f
}

internal fun TextView.applyBodyStyle(context: Context, sizeSp: Float = 14f) {
    typeface = NothingTypography.geistSans(context)
    setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
    letterSpacing = 0f
}

internal fun TextView.applyLabelStyle(context: Context, uppercase: Boolean = true, sizeSp: Float = 12f) {
    typeface = NothingTypography.spaceMonoBold(context)
    setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
    letterSpacing = 0.08f
    isAllCaps = uppercase
}

internal fun TextView.applyCaptionStyle(context: Context, sizeSp: Float = 11f, uppercase: Boolean = false) {
    typeface = NothingTypography.spaceMono(context)
    setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
    letterSpacing = 0.04f
    isAllCaps = uppercase
}

internal fun TextView.applyMonoEditorStyle(context: Context, sizeSp: Float = 14f) {
    typeface = NothingTypography.spaceMono(context)
    setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
    letterSpacing = 0f
}
