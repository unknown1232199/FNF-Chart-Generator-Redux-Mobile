# FNF Chart Generator Redux Mobile

Native Android application for generating **Psych Engine** charts from audio.

## Android build
The `mobile` branch contains a Kotlin + Jetpack Compose Android application. GitHub Actions builds a debug APK on pushes affecting Android sources or through manual workflow dispatch.

## Planned milestones
- Native audio import and decoding.
- Port the original onset, sustain and pitch analysis pipeline to Android.
- Psych Engine JSON generation and export using Android's Storage Access Framework.
- Separate AI Chart Maker and AI Chart Reviewer with shared persistent learning memory.
- Offline-first chart analysis; online AI providers remain optional.

The original Python/PySide6 desktop application and web version remain available on `main`. The Android app is not a WebView wrapper.
