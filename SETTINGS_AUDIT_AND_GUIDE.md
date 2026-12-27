# Nothing Lyrics — Complete Settings Audit & Guide

This document inventories every setting and action button across **Floating**, **Black Screen**, and **Settings** in Nothing Lyrics (`v3.0+`), explains the exact purpose of each control, and records duplicates eradicated and fixes verified.

---

## 1. Floating Tab (`FloatingPageScope`)

Top bar: **`Search floating settings...`** — live-filters all collapsible category cards and auto-expands matching sections.

### Category 1: Window, Romanization & Updates
*Source: `OverlayLayoutAndAnimationSection.kt`*

| Control | Purpose |
|---|---|
| **MODE (`TRANSPARENT` / `PANEL`)** | Toggles floating bubble background (`style.backgroundEnabled`). |
| **LAYOUT (`HORIZONTAL` / `VERTICAL`)** | Switches between standard horizontal lyric bar and vertical edge strip. |
| **VERTICAL EDGE (`LEFT` / `RIGHT`)** | Chooses which screen edge the vertical strip attaches to. |
| **WINDOW WIDTH (`45%–100%`)** | Sets maximum overlay width as a percentage of screen width. |
| **CORNER RADIUS (`0–40 dp`)** | Controls bubble corner roundness. |
| **HORIZONTAL PADDING (`4–40 dp`)** | Sets left/right inner padding of the lyric bubble. |
| **VERTICAL PADDING (`4–32 dp`)** | Sets top/bottom inner padding of the lyric bubble. |
| **ROMANIZATION — DISPLAY MODE (`ORIGINAL` / `ROMANIZED` / `BOTH` / `AUTO`)** | Controls whether non-Latin lyrics show original script, romanized script, both, or automatic. |
| **INDIC STYLE (`CASUAL` / `ACADEMIC`)** | Chooses casual readable vs. strict academic IAST/ISO transliteration for Indic scripts. |
| **TRANSLITERATION ENGINE (`RULE-BASED` / `INDICXLIT`)** | Selects fast rule-based transliteration or neural IndicXlit model. |
| **DOWNLOAD / RE-CHECK / DELETE MODEL** | Downloads, verifies, or deletes the 13 MB IndicXlit neural model. |
| **ANIMATION PRESET (`INSTANT`, `MINIMAL`, `FAST`, `SPEED`, `SOFT`, `FLOW`, `COOL`, `BOUNCE`, `WAVE`, `TYPEWRITER`, `CINEMATIC`, `KARAOKE`)** | Selects the line-transition motion curve, travel distance, scale pop, typewriter reveal, or stepped LED style. |
| **INTERLUDE EFFECT** | Chooses the `•••` instrumental interlude animation (`Dot Row Filling`, etc.). |
| **SYNC DICT OTA / SET DICT URL** | Fetches over-the-air romanization dictionary overrides or configures a custom URL. |
| **CHECK APP UPDATE** | Queries GitHub Releases for a newer APK and opens the download/install confirmation dialog. |

### Category 2: Appearance
*Source: `FloatingAppearanceSection.kt`*

| Control | Purpose |
|---|---|
| **SKIN PRESET** | Applies or saves a complete floating style preset. |
| **TEXT COLOR** | Sets the lyric text color (used when Overlay Album Colours is off or artwork is unavailable). |
| **BACKGROUND BUBBLE** | Opens panel to toggle bubble, adjust **Opacity (`0%–100%`)**, and pick bubble color. (`0%` = transparent with no stroke; `100%` = solid `0xFF`). |
| **SHADOW / STROKE** | Opens panel to set shadow **Radius (`0–24`)**, **Opacity (`0%–100%`)**, and shadow color. Clamped to Android's 25px `setShadowLayer` limit so `100%` opacity renders truly opaque. |
| **FONT SIZE (`4–56 sp`)** | Adjusts lyric text size. |
| **FONT** | Picks system fonts, downloaded CJK fonts, imported `.ttf`/`.otf` fonts, or bundled presets (**Geist Sans**, **Doto**, **Space Mono**, **Space Mono Bold**). |
| **FONT WEIGHT (`1–9`)** | Sets variable weight (`100–900`). |
| **FONT OPACITY (`0%–100%`)** | Adjusts lyric ink transparency. |

### Category 3: Lyrics Display
*Source: `FloatingLyricsDisplaySection.kt`*

| Control | Purpose |
|---|---|
| **LINE MODE (`SINGLE` / `TWO` / `MULTI`)** | Controls how many lyric lines are shown simultaneously. |
| **ALIGNMENT (`LEFT` / `CENTER` / `RIGHT`)** | Sets horizontal text gravity inside the floating window. |
| **OFFSET (`LYRICS OFFSET`)** | Opens per-song timing offset adjuster (`±ms`) to fix early/late lyrics. |

*(Content Conversion was intentionally removed from Floating Lyrics Display.)*

### Category 4: Animation
*Source: `FloatingAnimationSection.kt`*

| Control | Purpose |
|---|---|
| **SWITCH ANIMATION** | Selects transition style (`NONE`, `FADE`, `SLIDE`, `SPICY`). |
| **WORD-BY-WORD LYRICS (`OFF` / `ON`)** | Enables karaoke/word-level highlighting when word timings exist (from providers or Word Sync Editor). |
| **WORD OPTIONS** | Opens panel for word-by-word mode (`Classic`, `Scale Pop In`, `Spicy`, etc.) and hide-unsung-words toggle. |
| **GLOW OPTIONS** | Configures word glow strength and spread. |

### Category 5: Behavior
*Source: `FloatingBehaviorSection.kt`*

| Control | Purpose |
|---|---|
| **POSITION LOCK (`UNLOCKED` / `LOCKED`)** | Locks the floating window position so it cannot be dragged accidentally. |
| **SHOW / HIDE** | Manually shows or hides the floating lyrics overlay. |
| **APP SCOPE** | Restricts floating lyrics to appear only over selected apps (requires Usage Access). |
| **AUTO-HIDE OPTIONS** | Opens panel for **Auto-hide when paused** and **Auto-hide when lyrics unavailable**. |
| **VIEW CURRENT SETUP** | Opens a read-only summary sheet of all active floating settings. |

---

## 2. Black Screen Tab (`BlackScreenSettingsPage.kt`)

Top bar: **`Search black-screen settings...`** + **`LAUNCH BLACK SCREEN MODE`** primary button.

| Category | Controls & Purpose |
|---|---|
| **Visualizer & Pattern** | **BACKGROUND** (`Procedural`, `Vinyl`, `Off`), **PATTERN** (`Auto`, `Dot Field`, `Flow`, `Terrain`, etc.), **COLOR MODE** (`Album` palette vs `Nothing` monochrome/red). |
| **Visuals & Performance** | **ENERGY (`20%–100%`)**, **BRIGHTNESS CAP (`20%–70%`)**, **FPS CAP (`10–30 FPS`)**, **Dim Visualizer Behind Lyrics** toggle. |
| **Audio & Adaptive Motion** | **Audio Reactive (Live Mic / Mix)** toggle, **Adaptive Motion** toggle, **Text Shake / Kick Bounce** toggle, **TEXT SHAKE INTENSITY (`0%–100%`, default 25%)**, **MOTION & SHAKE STRENGTH (`0%–100%`)**, **AUDIO SYNC OFFSET (`-200..+200 ms`)**. |
| **Album Artwork Animation** | **ANIMATION STYLE** (9 styles: `Full Sequence 1.3s`, `Particle Reconstruction`, `Monochrome to Colour`, `Particle Disintegration`, `Colour Diffusion`, `RGB Separation`, `Light Sweep`, `Minimal Transition`, `No Animation`), **DURATION (`400–3000 ms`)**, **PARTICLE COUNT**, **PARTICLE SIZE**, **COLOUR WAVE OPACITY**, **Adaptive Speed & Auto-Skip for Lyrics**, **RGB Chromatic Separation**, **Light-Sweep Reveal**, **Persistent Colour Waves**. |
| **Visualizer Diagnostics** | **OPEN VISUALIZER DEBUGGER** button for live BPM, paceFactor, beat phase, and FFT telemetry. |

---

## 3. Settings Tab (`SettingsHomePage.kt` + Subpages)

Top bar: **`Search settings...`**

| Item | Purpose |
|---|---|
| **Lyrics** (`LyricsSettingsPage`) | Configure lyric providers & priority order, auto-save local cache, view/search saved lyrics, and preview `.lrc` timestamps. |
| **System** (`SystemSettingsPage`) | Grant & verify Notification Listener, Display Over Other Apps (Overlay), Audio Record, and Usage Access permissions. |
| **Logs** (`LogsPage`) | Inspect live diagnostic logs (button taps, lyrics lookups, OTA update checks) and refresh/copy logs. |
| **About** (`AboutPage`) | App version, **What's New (Since v2.0)** changelog dialog, and **Check Update** button. |
| **App Appearance, Accent & Startup** | **Album colours in app**, **Overlay colours** (toggles album palette on floating overlay), **AMOLED black background**, **ACCENT SOURCE** (`RED` / `MONO`), **APP DEPTH**, **OVERLAY DEPTH**, **COLOUR VARIANT**, **Startup Intro Animation** toggle & duration (`250–1000 ms`). |
| **Word Synchronization** | **Auto-Loop Current Line**, **Auto-Advance on Line Complete**, **Auto-Save Every Word Tap**, **Word-Level Highlighting in Playback**, and **Nudge Precision (`10ms` / `25ms` / `50ms`)**. |

---

## 4. Duplicates Eradicated & Real-Behaviour Fixes

1. **Duplicate `Window Layout` chip removed** from `FloatingAppearanceSection` (replaced by the single inline `WINDOW WIDTH`, `CORNER RADIUS`, `HORIZONTAL PADDING`, and `VERTICAL PADDING` sliders in `OverlayLayoutAndAnimationSection`).
2. **Duplicate `AUTO-HIDE WHEN PAUSED` segmented control removed** from `FloatingBehaviorSection` (consolidated into the `AUTO-HIDE OPTIONS` panel alongside `Auto-hide when lyrics unavailable`).
3. **Duplicate `LAUNCH BLACK-SCREEN MODE` button removed** from `AppearanceColoursSection` in Settings (owned cleanly by the `Black Screen` tab and `Media` tab).
4. **Shadow 100% Opacity Fixed (`FloatingLyricsWindow.kt`):** Clamped `setShadowLayer` blur radius to `<= 25px` and avoided unnecessary alpha multiplication at `255` text alpha so `100%` shadow opacity renders truly solid.
5. **Animation Presets Differentiated (`OverlayAnimationSpec.kt` & `FloatingLyricsRenderer.kt`):** Fixed `BOUNCE` (`SPRING_POP`), `CINEMATIC` (`SCALE_FOCUS`), `FLOW` (`SCROLL_STACK`), `WAVE`, `FAST`, `SPEED`, and `SOFT` so each preset visibly animates its distinct scale, travel distance, and easing curve.
