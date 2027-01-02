<div align="center">

# TubeFlow

**A private, on-device YouTube experience for Android**

Watch, search, download, and listen to public YouTube content from a clean Material 3 interface.

[Features](#features) · [Screenshots](#screenshots) · [Build](#build) · [Privacy](#privacy) · [Architecture](#architecture)

![Android](https://img.shields.io/badge/Android-7.0%2B-3DDC84?logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-2.5-7F52FF?logo=kotlin&logoColor=white)
[![License: PolyForm Noncommercial](https://img.shields.io/badge/License-PolyForm%20Noncommercial-blue.svg)](LICENSE)
![Platform](https://img.shields.io/badge/ABI-arm64--v8a-000000)

</div>

> [!NOTE]
> TubeFlow is an independent project and is not affiliated with, endorsed by, or sponsored by YouTube or Google.
>
> The current version is licensed under PolyForm Noncommercial 1.0.0. Earlier versions published under MIT remain available under their original license.

## Why TubeFlow

TubeFlow uses a local `yt-dlp` engine and Android-native playback instead of sending browsing activity through a TubeFlow account or analytics service.

- No account or sign-in flow
- No analytics or telemetry
- No server-side TubeFlow backend
- Local history, playlists, settings, and downloads
- Real-time on-device media extraction

## Features

| | Feature | Details |
| --- | --- | --- |
| 🏠 | **Personal home feed** | Recommendations based on local watch and search history, configurable fallback search, pull-to-refresh, and feed caching |
| 🔍 | **Powerful search** | Suggestions, recent history, direct video, Shorts, playlist, and channel links |
| ▶️ | **Modern player** | Media3 ExoPlayer with progressive, HLS, DASH, audio-only, quality selection, Up Next, fullscreen, and autoplay |
| 🎬 | **Shorts** | Dedicated beta vertical feed powered by `yt-dlp` extraction |
| 📺 | **Channels** | Channel details and paginated video feeds |
| 💬 | **Comments** | Read-only comments view with channel and engagement details |
| ⏯️ | **Continue watching** | Local history with saved playback progress |
| 📥 | **Offline downloads** | Video or audio-only downloads with progress, cancellation, deletion, and offline playback |
| 📚 | **Local playlists** | Organize saved videos entirely on-device |
| 🎧 | **Background playback** | Media session controls and foreground playback service |
| 🎨 | **Appearance** | System, light, and dark themes, custom palettes, wallpaper colors, and custom backgrounds |
| 🍪 | **Optional cookies** | Import a Netscape-format cookie file for content you are entitled to access |

## Preview

Coming soon...

## Tech Stack

| Area | Technology |
| --- | --- |
| Language | Kotlin 2.5, Kotlin Coroutines, Kotlinx Serialization |
| UI | XML Views, Material 3, Navigation Component, RecyclerView, ViewPager2 |
| Media | AndroidX Media3 ExoPlayer and MediaSession |
| Images | Coil 3 |
| Local data | Room 2.8, SharedPreferences |
| Extraction | Embedded Python 3.14 through Chaquopy 17.2 |
| Extractors | `yt-dlp 2026.12.12`, `yt-dlp-ejs 0.9.0`, and `certifi` |
| Build | Gradle 9.6, Android Gradle Plugin 9.5.3, KSP 2.3.16 |
| SDK | `minSdk 24`, `targetSdk 36`, `compileSdk 36`, Java 21 |
| Package | `com.tubeflow.app` |

## Requirements

- JDK 21
- Android SDK Platform 36
- Android 7.0 or newer
- An `arm64-v8a` device or emulator
- Python 3.14 available to Chaquopy
- A valid `local.properties` file with `sdk.dir`

## Build

### 1. Configure Android SDK

Create `local.properties` in the repository root:

```properties
sdk.dir=/path/to/Android/Sdk
```

Set your JDK and Android environment variables:

```bash
export JAVA_HOME=/path/to/jdk21
export ANDROID_HOME=/path/to/Android/Sdk
export PATH="$JAVA_HOME/bin:$PATH"
```

### 2. Configure Python

Update `buildPython(...)` in `app/build.gradle.kts` to use a Python 3.14 interpreter on your machine:

```kotlin
buildPython("/absolute/path/to/python3")
```

### 3. Build and install

**Debug APK**

```bash
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

**Release APK**

```bash
./gradlew :app:assembleRelease
adb install -r app/build/outputs/apk/release/app-release.apk
```

The release build uses a local keystore when `keystore/keystore.properties` and the referenced keystore exist. Otherwise, Gradle uses the debug signing configuration.

Both builds enable R8 code minification and resource shrinking.

### Limited-memory build

```bash
./gradlew :app:assembleRelease --no-daemon --max-workers=1 \
  -Dorg.gradle.jvmargs="-Xmx1g -XX:MaxMetaspaceSize=512m -Dfile.encoding=UTF-8"
```

## Permissions

| Permission | Purpose |
| --- | --- |
| `INTERNET` | Fetch metadata, streams, thumbnails, and public GitHub credit data |
| `ACCESS_NETWORK_STATE` | Detect network availability |
| `FOREGROUND_SERVICE` | Keep media playback active |
| `FOREGROUND_SERVICE_MEDIA_PLAYBACK` | Identify the foreground media service |
| `WAKE_LOCK` | Keep playback running when the screen is off |
| `POST_NOTIFICATIONS` | Display playback and download notifications on Android 13+ |

TubeFlow does not request location, contacts, camera, or microphone permissions.

## Privacy

- Playback history, search history, playlists, settings, cookies, and downloads are stored locally.
- TubeFlow has no account system or analytics/telemetry integration.
- Requests are made to YouTube and supporting media services for app functionality.
- Cookie files are optional and may contain sensitive login information.
- Import cookies only for content and accounts you are authorized to access.
- Cookie values and request headers are not written to application logs or exposed in the UI.
- Download location:

```text
/storage/emulated/0/Android/media/com.tubeflow.app/video
```

## Architecture

```text
app/src/main/java/com/tubeflow/app/
├── domain/          # Models, repository contracts, use cases, URL utilities
├── data/
│   ├── extraction/  # yt-dlp client, Python bridge, format selection
│   ├── repository/  # Video, history, playlist, and search repositories
│   ├── database/    # Room database, entities, and DAOs
│   ├── settings/    # Preferences, cookies, cache, and appearance storage
│   └── github/      # Public credits profile fetcher
├── playback/        # ExoPlayer manager, media source factory, session service
├── download/        # Offline download manager and models
└── ui/              # Activities, fragments, view models, adapters, and widgets
```

The Python bridge in `app/src/main/python/tubeflow_bridge.py` calls `yt-dlp` and returns structured JSON:

```json
{"ok": true, "data": "..."}
```

Failures return a sanitized `{"ok": false, "error": "..."}` response. Room schemas are stored in `app/schemas/`.

## Compatibility Notes

- Liquid glass visual effects require an Android 12+ device for blur and RenderEffect support.
- The full AGSL shader effects require Android 13+.
- Shorts are a beta feature and may be incomplete or change in a future release.
- Downloads and playback depend on source availability and the current `yt-dlp`/YouTube compatibility.

## Third-Party Components

- [yt-dlp](https://github.com/yt-dlp/yt-dlp)
- [yt-dlp-ejs](https://github.com/yt-dlp/yt-dlp-ejs)
- [Chaquopy](https://chaquo.com/chaquopy/)
- [AndroidX Media3](https://developer.android.com/media/media3)
- [AndroidX Room](https://developer.android.com/training/data-storage/room)
- [Coil](https://coil-kt.github.io/coil/)
- [Material Components for Android](https://github.com/material-components/material-components-android)

Third-party components remain under their respective licenses.
