# BitChord Minimal (Android)

A small standalone Android app with only:

- YouTube Music search
- Streaming playback with background media notification
- Local music scan, search, and playback
- Downloading YouTube tracks to `Music/BitChord`

The `shared` module is a trimmed Android-only copy of the core catalogue/stream
resolution code. There is no desktop, TV, Wear OS, backend, lyrics, login, or
social code in this project.

## Build

Requirements: JDK 17 and Android SDK 37.

```bash
./gradlew :app:assembleDebug
```

The APK is written to:

```text
app/build/outputs/apk/debug/app-debug.apk
```

GitHub Actions builds the same APK on push to `main`/`master` and on pull
requests (see `.github/workflows/build.yml`).
