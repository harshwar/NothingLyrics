package com.andsi.airlyrics.ui.pages.settings

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.doOnPreDraw
import com.andsi.airlyrics.R
import com.andsi.airlyrics.ui.model.MainUiHost
import com.andsi.airlyrics.ui.components.bigText
import com.andsi.airlyrics.ui.components.card
import com.andsi.airlyrics.ui.components.enableSoftPressFeedback
import com.andsi.airlyrics.ui.components.label
import com.andsi.airlyrics.ui.components.normalText
import com.andsi.airlyrics.ui.components.nothingDottedDivider
import com.andsi.airlyrics.ui.components.showAirDialog
import com.andsi.airlyrics.ui.components.playTinyPulse
import com.andsi.airlyrics.ui.components.scroll
import com.andsi.airlyrics.ui.components.secondaryActionButton
import com.andsi.airlyrics.ui.theme.applyCaptionStyle
import com.andsi.airlyrics.ui.theme.applyDisplayStyle
import com.andsi.airlyrics.ui.theme.bindAppearance
import com.andsi.airlyrics.ui.theme.colorStroke
import com.andsi.airlyrics.ui.theme.colorSurfaceLight
import com.andsi.airlyrics.ui.theme.colorTextMuted
import com.andsi.airlyrics.ui.theme.colorTextStrong
import com.andsi.airlyrics.design.tokens.AirUiTokens



// Motion Prompt #002 · MIT License (c) 2026 Shohei Ohtaki · https://showheyohtaki.github.io/motion-prompt/#002
// Motion Prompt #005 · MIT License (c) 2026 Shohei Ohtaki · https://showheyohtaki.github.io/motion-prompt/#005
// Motion Prompt #049 · MIT License (c) 2026 Shohei Ohtaki · https://showheyohtaki.github.io/motion-prompt/#049
internal fun createAboutSettingsPage(activity: MainUiHost, animateChildren: Boolean): View = with(activity) {
    val container = com.andsi.airlyrics.ui.components.pageContainer(activity)
    val aboutHeader = aboutLogoHeader()
    container.addView(settingsBackHeader(getString(R.string.ui_about)))
    container.addView(aboutHeader)
    container.addView(card(activity) {
        addView(label(activity, "RELEASE NOTES", colorTextMuted))
        addView(bigText(activity, "Nothing Lyrics v${getAppVersionName()}"))
        addView(normalText(activity, "See all new features and improvements added since v2.0."))
        addView(secondaryActionButton(activity, "WHAT'S NEW") {
            showAirDialog(
                title = "WHAT'S NEW (SINCE v2.0)",
                message = WHATS_NEW_SINCE_V2_TEXT,
                scrollStateKey = "about.whats_new.scroll"
            )
        })
    })
    container.addView(card(activity) {
        addView(label(activity, "CREDITS & LICENSES", colorTextMuted))
        addView(bigText(activity, "Nothing Lyrics"))
        addView(normalText(activity, "Based on AirLyrics (MIT License)."))
        addView(nothingDottedDivider(activity))
        addView(normalText(activity, "Fonts: Geist Sans, Doto, Space Mono (SIL Open Font License 1.1). Icons: Material Symbols Outlined (Apache 2.0)."))
        addView(secondaryActionButton(activity, "AIRLYRICS ON GITHUB") {
            openUrl("https://github.com/AirLyrics/AirLyrics")
        })
    })
    val page = scroll(activity, container, animateChildren = false)
    if (animateChildren) {
        revealAboutContent(page, aboutHeader.getChildAt(1), aboutHeader.getChildAt(2))
    }
    return page
}

private fun MainUiHost.revealAboutContent(page: View, title: View, details: View) {
    if (!ValueAnimator.areAnimatorsEnabled()) return
    val titleOffset = dp(8).toFloat()
    val contentOffset = dp(6).toFloat()
    title.clipBounds = Rect()
    title.translationY = titleOffset
    details.alpha = 0f
    details.translationY = contentOffset
    var titleAnimator: ValueAnimator? = null

    fun settle() {
        titleAnimator?.cancel()
        titleAnimator = null
        title.clipBounds = null
        title.translationY = 0f
        details.animate().cancel()
        details.animate().startDelay = 0L
        details.alpha = 1f
        details.translationY = 0f
    }

    page.addOnAttachStateChangeListener(
        object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit
            override fun onViewDetachedFromWindow(v: View) = settle()
        },
    )
    page.doOnPreDraw {
        if ((!page.isAttachedToWindow) || (!ValueAnimator.areAnimatorsEnabled()) || (title.height == 0)) {
            settle()
            return@doOnPreDraw
        }
        titleAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            startDelay = 95L
            duration = 180L
            interpolator = PathInterpolator(0.2f, 0f, 0f, 1f)
            addUpdateListener { animation ->
                val progress = animation.animatedValue as Float
                title.clipBounds = Rect(0, 0, title.width, (title.height * progress).toInt())
                title.translationY = titleOffset * (1f - progress)
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    title.clipBounds = null
                    title.translationY = 0f
                    titleAnimator = null
                }
            })
            start()
        }
        details.animate()
            .alpha(1f)
            .translationY(0f)
            .setStartDelay(135L)
            .setDuration(165L)
            .setInterpolator(DecelerateInterpolator(1.2f))
            .withEndAction { details.animate().setStartDelay(0L) }
            .start()
    }
}

private fun MainUiHost.aboutLogoHeader(): LinearLayout {
    val activity = this
    return LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        val params = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        params.setMargins(0, 0, 0, dp(AboutTokens.HEADER_BOTTOM_MARGIN_DP))
        layoutParams = params
        setPadding(0, dp(AirUiTokens.Space.Xxs), 0, dp(AirUiTokens.Space.Lg))

        addView(ImageView(activity).apply {
            setImageResource(R.mipmap.ic_launcher)
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = LinearLayout.LayoutParams(dp(AboutTokens.LOGO_SIZE_DP), dp(AboutTokens.LOGO_SIZE_DP))
        })

        addView(TextView(activity).apply {
            text = "nothing lyrics"
            applyDisplayStyle(activity, sizeSp = 32f)
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(AirUiTokens.Space.Xl), 0, 0)
            bindAppearance(this) { it.setTextColor(colorTextStrong) }
        })

        addView(LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(AirUiTokens.Space.Xxl), 0, 0)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )

            addView(com.andsi.airlyrics.ui.components.statusPill(activity, "v${getAppVersionName()}", playing = true).apply {
                applyCaptionStyle(activity, sizeSp = 11f, uppercase = true)
            }, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                marginEnd = dp(AirUiTokens.Space.Xl)
            })

            addView(githubIconButton(activity))
        })
    }
}

private fun MainUiHost.githubIconButton(activity: MainUiHost): View {
    return FrameLayout(activity).apply {
        layoutParams = LinearLayout.LayoutParams(dp(AboutTokens.GITHUB_BUTTON_WIDTH_DP), dp(AboutTokens.GITHUB_BUTTON_HEIGHT_DP))
        val bg = GradientDrawable().apply {
            cornerRadius = dp(AirUiTokens.Radius.Pill).toFloat()
        }
        background = bg
        val icon = ImageView(activity).apply {
            setImageResource(R.drawable.ic_air_github)
            scaleType = ImageView.ScaleType.CENTER
            layoutParams = FrameLayout.LayoutParams(dp(AboutTokens.GITHUB_ICON_SIZE_DP), dp(AboutTokens.GITHUB_ICON_SIZE_DP), Gravity.CENTER)
            contentDescription = "GitHub"
        }
        bindAppearance(this) {
            bg.setColor(colorSurfaceLight)
            bg.setStroke(dp(AirUiTokens.Stroke.Hairline), colorStroke)
            icon.setColorFilter(colorTextStrong)
        }
        isClickable = true
        isFocusable = true
        enableSoftPressFeedback(AirUiTokens.Motion.StrongPressScale)
        setOnClickListener {
            playTinyPulse(this)
            openUrl("https://github.com/AirLyrics/AirLyrics")
        }

        addView(icon)
    }
}

private const val WHATS_NEW_SINCE_V2_TEXT = """v3.2.5
• Fixed missing/delayed album art by retrying MediaMetadata (120/350/700ms) even when an art URI is present and supporting https:// artwork URIs.
• Stopped floating overlay title from glitching between center and left when album art is unavailable or theme colors update.

v3.2.4
• Bundled 15 new fonts: VT323, Oxanium, Audiowide, Silkscreen, DotGothic16, Tiny5, Handjet, Sixtyfour, Nabla, Jacquard 12, Coral Pixels, Monoton, Blaka, Bungee Shade, and Honk.
• Added compressed 512px WebP (85% quality) album art disk + memory LRU cache (50 MB / 1,000 covers, keyed by album|artist) for instant album art display on repeat/skip.

v3.2.3
• Fixed floating overlay album art delay & title jumping (reserves artwork slot immediately, decodes artwork URIs, and retries faster at 120ms/350ms).
• Reduced pause/interruption auto-hide delay from 10s to 2.5s.
• Added Persistent Lyrics Storage in Documents/NothingLyrics (when All Files Access is enabled in Permissions) so cached, romanized, and word-sync lyrics survive app uninstalls.

v3.2.2
• Fixed mixed Hindi-English romanization (only Devanagari runs are transliterated; English words, punctuation, and spacing are preserved verbatim, and Cyrillic lookalikes are normalized).
• Added persistent Original + Romanized local lyrics cache (RomanizedLyricsCacheStore) with a Clear Romanized Cache action in Lyrics Settings and an Original / Romanized switch inside the Lyrics Preview dialog.
• Fixed intermittent floating lyrics flickering with pre-draw size hysteresis and an async relayout loop-breaker.
• Added animated Album Artwork pre-lyric display in the Floating Overlay (holds album artwork with AlbumArtworkAnimationView until 0.2s before the first lyric timestamp, with consistent padding and deduplicated playback).

v3.1.2
• Fixed Background Opacity at 100% being overridden when Blur > 0%; 100% opacity is now always 100% solid.
• Fixed grainy/pixelated blur by capping SurfaceFlinger blur radius to <= 36px and adding a smooth iOS-style frosted sheen gradient + specular border.
• Fixed FloatingController.notifyStyleChanged() so live style updates always reach FloatingLyricsService.

v3.1.1
• Fixed Background Blur slider not triggering background redraw in FloatingLyricsWindow and preview card glass/shadow parity.
• Tuned iOS glassmorphism alpha curve so 100% blur lets blurred background shine through cleanly while 0% blur + 100% opacity stays solid.
• Selecting a Skin Preset, Text Color, or Background Color now immediately disables album-colour override so custom choices apply live.

v3.1
• Redesigned Settings & dropdown cards with tonal surface layers (removed nested wireframe borders) and live iOS-style glassmorphism preview backdrop.
• Upgraded Background Bubble blur & opacity: 0% blur + 100% opacity is 100% solid; higher blur produces iOS frosted glass with smart idle battery guard.
• Updated Startup Intro Animation (>= 1000ms options, 1200ms default) with clean SplashScreen handoff.
• Streamlined Floating Animation Presets to 6 distinct styles (Instant, Slide Up, Bounce, Typewriter, Cinematic, LED Step).
• Added Reset Line, Reset All, Temp Audio URL download/cleanup, and Tap Reaction Compensation (-50ms) to Word Sync Editor.
• Added Android Quick Settings Tile (Nothing Lyrics) and fixed GitHub Actions OTA manifest push.

v3.0.1
• Audited and deduplicated settings across Floating, Black Screen, and Settings (removed duplicate Window Layout, Auto-Hide When Paused, and Launch Black-Screen controls).
• Fixed Shadow 100% opacity rendering in FloatingLyricsWindow (clamped blur radius to 25px and preserved full alpha).
• Differentiated all Floating Animation Presets (Bounce, Cinematic, Flow, Wave, Fast, Speed, Soft, Typewriter, Cool) so each renders distinct motion.

v3.0
• Added Word Synchronization Editor (tap-to-sync words, auto-loop, local 0.5x-1.0x speed, Spotify/MediaSession sync, undo/redo, fine-tune adjuster, global offset, Enhanced LRC export/import, live word highlighting).
• Added Album Artwork Animation System in Black Screen mode (1.3s adaptive particle reconstruction/disintegration, monochrome-to-colour, organic diffusion, RGB separation, light-sweep reveal, persistent colour waves).
• Fixed Floating overlay album colour adaptation, 0%-100% opacity parity, live Media seekbar ticker, and track/artwork consistency.
• Added non-blocking Nothing-style startup intro animation and centralized AppSettingsRegistry.

v2.1.1
• Fixed bundled font selection (Geist Sans, Doto, Space Mono, Space Mono Bold) in Floating font picker.
• Added Text Shake / Kick Bounce toggle and intensity slider (25% minimal default) in Black Screen settings.
• Added 2-second tap-and-hold Black Screen lock/unlock with subtle corner state symbol and keep-screen-awake.

v2.1
• Added interactive seekbar & PREV / PLAY-PAUSE / NEXT transport controls on the Media screen.
• Separated Black Screen & Visualizer settings into its own 4th bottom tab (Media, Floating, Black Screen, Settings).
• Added top Search bar & collapsible dropdown categories across Floating, Black Screen, and Settings; enlarged buttons and chips.
• Fixed Background Bubble 100% opacity, custom background/text colors, Shadow/Stroke live rendering, and Word Highlight Color & Glow.
• Bundled Geist Sans, Doto, Space Mono, and Space Mono Bold in the Floating font picker; added inline window layout sliders (width, corner radius, padding).
• Removed Content Conversion from Floating Lyric Display.
• Replaced random 20 Hz shake with uniform 120 Hz SpringAnimation vertical kick bounce & symmetric drop micro-wobble.

v2.0.5
• Fixed missed beats between 20 Hz capture/render loops (pendingBeat latch, raw bass flux, faster AGC).
• Musical shake tiers: light & tight on steady grooves, progressive on build-ups, impactful up to 9dp on drops.
• Made Check Update main-thread handler resilient when view detaches mid-check.

v2.0.4
• Upgraded Flow & Dot Terrain visualizers (higher density, starfield sky, 3D depth, and fixed edge-sticking).
• Added dynamic kick/bass screen & lyric shake (up to 9dp on heavy drops), beat scale punch, vocal glow, and breakdown contrast.

v2.0.3
• Fixed Check Update modal not opening when host context is wrapped.

v2.0.2
• Fixed "Required value was null" / "Lyrics not found" when index.json is created for the first time.

v2.0.1
• Fixed "Lyrics not found" when duration mismatches or after pressing Apply to current song.
• Added Settings -> Logs page with Refresh, Copy, and Clear.

v2.0
• Smart Album-Art Visualizers: OKLab color extraction with continuous wave flow, AMOLED black preservation, and Nothing Red + white fallback on B&W covers.
• Adaptive Motion: Lyric transitions, ••• interlude pulse, and visualizer speed adapt to lyric pace, live audio BPM, and energy drops/breakdowns.
• Black Screen Mode Upgrades: Volume slider & silent hardware volume keys, pre-intro album art & track card, display-cutout safe padding, and pocket/pause battery saving.
• Lyrics & Reliability: 3-attempt automatic lyrics retry across all pre-selected providers, LRC file preview dialog, and atomic index/backup safety.
• Pre-Configured Setup & OTA Updater: Ready-to-go defaults on install/update, quick startup permission setup, and locked modal OTA update progress."""
