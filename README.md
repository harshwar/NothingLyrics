# Nothing Lyrics

<div align="center">

<!-- Replace with your own logo when available -->
<img src="docs/assets/nothing-lyrics-logo.png" width="120" alt="Nothing Lyrics Logo" />

# Nothing Lyrics

**Your music. Your lyrics. Nothing in the way.**

A customizable floating lyrics app for Android. Automatically detects the music playing on your device, retrieves matching lyrics, and displays them in a clean, minimal overlay.

Designed around a distraction-free experience, with flexible layouts, synchronized lyrics, romanization, and album-art-inspired appearance.

[Features](#features) · [Installation](#installation) · [Building](#building-from-source) · [Roadmap](#roadmap) · [Contributing](#contributing)

![Platform](https://img.shields.io/badge/platform-Android-brightgreen?style=flat-square)
![Language](https://img.shields.io/badge/language-Kotlin-blueviolet?style=flat-square)
![Status](https://img.shields.io/badge/status-in%20development-orange?style=flat-square)
![License](https://img.shields.io/badge/license-MIT-blue?style=flat-square)

</div>

---

## About

Nothing Lyrics brings synchronized lyrics directly to your screen while you listen to music.

It detects active media playback through Android's MediaSession system, retrieves lyrics from supported providers, and displays them through a customizable floating window.

The interface takes inspiration from Nothing's minimalist design language: monochrome surfaces, restrained typography, simple controls, and colours derived from album artwork.

The goal is simple: make lyrics accessible without interrupting the music experience.

## Features

### Floating Lyrics

- Automatically detects currently playing media.
- Displays synchronized lyrics in a floating overlay.
- Supports customizable positioning, sizing, typography, and alignment.
- Supports horizontal and vertical display layouts.
- Allows lyrics to remain visible while using other applications.
- Provides controls for moving, resizing, and locking the overlay.

### Lyrics Providers

Nothing Lyrics supports three lyrics sources:

| Provider | Description |
|---|---|
| LRCLIB | Search and retrieve synchronized or plain lyrics |
| Liriqo | Additional lyrics source |
| Apple Music LRCLIB | Additional lyrics source |

Provider selection and fallback behaviour help find matching lyrics when the first source does not return a suitable result.

### Lyrics Synchronization

- Updates lyrics according to playback position.
- Supports synchronized LRC lyrics.
- Supports plain, unsynchronized lyrics.
- Allows manual timing adjustments.
- Preserves original lyrics and timestamps.
- Supports manual lyric editing and corrections.

### Romanization

Read lyrics written in scripts you may not understand.

- Romanizes supported non-Latin scripts.
- Keeps original lyrics available.
- Allows original and romanized text to be displayed together.
- Romanization is transliteration, not translation.

### Album Artwork Colour Engine

A colour system designed around the currently playing album artwork.

- Extracts colours from album artwork.
- Generates coordinated overlay colour palettes.
- Assigns colours to lyrics, highlights, backgrounds, and controls.
- Adjusts colours for readability and contrast.
- Supports manual colour adjustments and palette regeneration.

### Display Modes

**Horizontal Overlay**

A compact floating lyrics window designed for the top or bottom of your screen.

**Vertical Overlay**

A dedicated vertical lyrics strip that can be positioned along either screen edge.

**Black-Screen Mode**

A separate full-screen lyrics experience with a black background, designed for AMOLED displays and low-light listening.

### Customization

- Transparent and non-transparent overlay modes.
- Adjustable background opacity.
- Custom text and highlight colours.
- Font and text-size controls.
- Position and layout adjustments.
- Overlay locking and interactive editing.

---

## Installation

1. Download the latest available APK from the project's GitHub Releases.
2. Install the APK on your Android device.
3. Grant the required Android permissions.
4. Enable notification access and display-over-other-apps permission.
5. Start playing music and configure your preferred lyrics overlay.

Some features may require additional permissions depending on your Android version and device manufacturer.

## Screenshots

Screenshots will be added as the interface develops.

<div align="center">

<!-- Add screenshots here when available -->

</div>

---

## Roadmap

| Feature | Status |
|---|---|
| Media session detection | In development |
| Lyrics retrieval | In development |
| Multiple lyrics providers | In development |
| Synchronized lyrics | In development |
| Floating horizontal overlay | In development |
| Vertical edge overlay | Planned |
| Romanization | Planned |
| Album-art colour engine | In development |
| Manual lyrics editing | Planned |
| Black-screen lyrics mode | In development |
| Cross-device settings synchronization | Planned |
| Windows desktop companion | Planned |

The roadmap may change as development progresses.

---

## Building from Source

### Requirements

- Android Studio
- JDK 17
- Android SDK
- Gradle wrapper included in the repository

Additional native build requirements may apply depending on the current project configuration.

### Clone the Repository

```bash
git clone https://github.com/harshwar/NothingLyrics.git
cd NothingLyrics
```

### Build a Debug APK

**Windows:**

```powershell
.\gradlew.bat assembleDebug
```

**Linux / macOS:**

```bash
./gradlew assembleDebug
```

The generated APK can be found in:

```text
app/build/outputs/apk/debug/
```

---

## Permissions

Nothing Lyrics may request the following Android permissions and system access:

| Permission | Purpose |
|---|---|
| Notification access | Detect currently playing media |
| Display over other apps | Display floating lyrics |
| Notifications | Maintain playback-related foreground services |
| Network access | Retrieve lyrics from online providers |
| File access / picker | Import local lyrics where supported |

Permissions are used for their stated application functions.

---

## Contributing

Contributions, bug reports, and suggestions are welcome.

If you encounter a problem, please include:

- Device model.
- Android version.
- Music player being used.
- Steps to reproduce the issue.
- Screenshots or logs, if available.

You can report issues through the repository's [Issues](https://github.com/harshwar/NothingLyrics/issues) page.

---

## Acknowledgements

Nothing Lyrics builds upon the existing work and open-source foundations of:

- [AirLyrics](https://github.com/AirLyrics/AirLyrics)
- [LRCLIB](https://lrclib.net/)
- [waylyrics](https://github.com/waylyrics/waylyrics)

Credit and licence notices for inherited code and third-party components should be retained in the repository.

---

## License

This project is distributed under the MIT License. See [LICENSE](LICENSE) for details.

