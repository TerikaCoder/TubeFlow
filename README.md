# TubeFlow

TubeFlow is a simple Android client for watching, streaming and downloading public YouTube videos, Shorts, channels and playlists. It runs the real **yt-dlp** extraction engine on-device through an embedded Python runtime and plays media with **AndroidX Media3 ExoPlayer**. The UI is built with Kotlin, XML Views and Material 3 (no Jetpack Compose).

> TubeFlow is an independent project and is not affiliated with, endorsed by or sponsored by YouTube or Google. There's no **"Sign in"** button.

---

## Features

- **Home feed** — recommendations built from recent watch history and search history, with a configurable fallback search query, pull-to-refresh and on-device feed caching.
- **Continue watching** — recently played videos with accurated saved playback progress.
- **Search** — YouTube search, suggestions, recent-search history, and direct handling of pasted video, Shorts, playlist and channel links.
- **Shorts**(*BETA*) — dedicated vertical Shorts feed using real yt-dlp extraction (Shorts are excluded from the mini player).
- **Player** — Media3 ExoPlayer playback for progressive, HLS, DASH and audio-only streams; quality selection, audio-only mode, autoplay, fullscreen, Up Next, description, like/comment counts and read-only comments sheet.
- **Channel pages** — channel header and paginated channel videos.
- **Offline downloads** — download video or audio-only files to `Android/media/com.tubeflow.app/video`, with progress, cancel/delete, and offline playback from the Downloads tab.
- **History** — watch history stored locally in Room.
- **Playlists** — local playlist storage.
- **Mini player** — floating pill player above the navigation bar with play/pause, open player and swipe-down-to-stop.
- **Background media playback** — foreground `MediaSessionService` with notification controls and wake lock.
- **Appearance**
  - System / Light / Dark theme modes.
  - Material 3 accent palettes: presets, Material You wallpaper colors (Android 12+), or palette extracted from an image.
  - Custom app background photo with optional full-screen blur and theme-tinted scrim.
  - **Liquid glass UI** — glass cards and floating navigation use a RenderNode/RenderEffect + AGSL shader pipeline (frosted blur, 1.5× saturation, rim displacement bulge with chromatic fringe, tint gradient and rim highlight). Cards are glass only when a background image is applied and Liquid glass is enabled; otherwise they fall back to outlined boxes. The navigation bar stays glass, with a draggable selected-tab lens that follows the finger at 80% catch-up speed and drops onto the nearest tab on release.
- **Settings categories** — Appearance, Playback, Home feed, Extraction engine, Cookies and Credits.
- **Cookie support**(*OPTIONAL*) — import/remove a Netscape-format (for example `cookies.txt`) for content you are entitled to view. Cookies and request headers are never logged, or displayed.
- **Credits** — GitHub profile/social links loaded from a public GitHub profile.
- **No ads, analytics or telemetry.**: Because yt-dlp extract the exactly video stream, so there's **no ads**. This application's source code has exactly **NO** line showing the data users search going somewhere except yt-dlp uses it to load recommendation for users.

---

## Tech Stack

| Area | Technology |
| --- | --- |
| Language | Kotlin 2.x, Coroutines, Kotlinx Serialization |
| UI | XML Views, Material 3, Navigation Component, RecyclerView, ViewPager2 |
| Media | AndroidX Media3 ExoPlayer (progressive, HLS, DASH, session, UI) |
| Images | Coil 3 |
| Local storage | Room 2.8, SharedPreferences |
| Extraction | Embedded Python 3.14 via Chaquopy 17.2 |
| Extractors | `yt-dlp==2026.12.12`, `yt-dlp-ejs==0.9.0`, `certifi` |
| Build | Gradle 9.6.0 wrapper, Android Gradle Plugin 9.5.3, KSP 2.3.16 |
| SDK | compileSdk/targetSdk 36, minSdk 24, Java 21 toolchain |
| ABI | `arm64-v8a` only |
| Package | `com.tubeflow.app` |

yt-dlp and yt-dlp-ejs run on-device. No need to add something else.

---

## Architecture

Layered structure under `app/src/main/java/com/tubeflow/app/`:

- **`domain/`** — models (`VideoInfo`, `Channel`, `CommentInfo`, `PlaylistInfo`, `MediaSource`, …), repository interfaces, use cases and URL utilities.
- **`data/`**
  - `extraction/` — `YtDlpClient`, `PythonExecutor`, `FormatSelector`, bridge DTOs and the Kotlin side of the Chaquopy bridge.
  - `repository/` — video, history, playlist, search-history and search-suggestion repository implementations.
  - `database/` — Room database, entities and DAOs.
  - `settings/` — app settings, appearance, cookie store, home feed cache, image palette/background storage.
  - `github/` — public GitHub profile fetcher for Credits.
- **`playback/`** — `PlaybackManager`, `PlaybackService`, playback payload/state and Media3 media-source factory.
- **`download/`** — offline download manager and models.
- **`ui/`** — activities, fragments, adapters/view models (Home, Search, Shorts, Channel, Player, Downloads, History, Settings, Appearance) and custom widgets:
  - `GlassCardView.kt` — glass cards + `GlassBackdropStore` background bitmap/scrim/appearance state.
  - `LiquidGlassHost.kt` — live backdrop RenderNode for the navigation glass.
  - `LiquidNavBar.kt` — draggable tab lens and drop-to-tab selection.
- **`python/tubeflow_bridge.py`** — Python entry points that call yt-dlp and return structured JSON (`{"ok": true, "data": ...}` / `{"ok": false, "error": ...}`). Errors are sanitized; cookies and headers are never logged.
- **Room schema** — `app/schemas/`.

---

## Requirements

- **JDK 21**
- **Android SDK Platform 36** and matching build-tools
- Android device/emulator with **arm64-v8a**, Android 7.0+ (API 24+); liquid glass effects require Android 12+ (blur/RenderEffect) and AGSL on Android 13+ for the full shader rim refraction
- **Python 3.14** with pip for Chaquopy at the path configured in `app/build.gradle.kts`:
  ```kotlin
  buildPython("/home/$USERS/tools/py314/bin/python3")
  ```
  Change this path to your local Python 3.14 install before building on another machine.
- Gradle wrapper downloads Gradle 9.6.0 automatically.
- A `local.properties` file with `sdk.dir=/path/to/Android/Sdk` (gitignored).

Example environment setup:

```bash
export JAVA_HOME=/path/to/jdk21
export PATH="$JAVA_HOME/bin:$PATH"
export ANDROID_HOME=/path/to/Android/Sdk
```

---

## Build & Run

Debug build:

```bash
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Release build (minified + resource-shrunk, signed with the local release key):

```bash
./gradlew :app:assembleRelease
adb install -r app/build/outputs/apk/release/app-release.apk
```

The release APK is written to:

```
app/build/outputs/apk/release/app-release.apk
```

Both debug and release builds enable R8 minification and resource shrinking. If your machine has limited RAM, limit Gradle/Kotlin daemon memory, for example:

```bash
./gradlew :app:assembleRelease --no-daemon --max-workers=1 \
  -Dorg.gradle.jvmargs="-Xmx1g -XX:MaxMetaspaceSize=512m -Dfile.encoding=UTF-8"
```

---

## Release Signing

A random RSA 4096 release key was generated locally and is stored outside version control:

```
keystore/tubeflow-release.jks
keystore/keystore.properties
```

- Alias: `tubeflow`
- Password: randomly generated and stored only in `keystore/keystore.properties`
- Validity: 10,000 days
- Signature: SHA384withRSA

`app/build.gradle.kts` loads `keystore/keystore.properties` at build time. If both files are present, `assembleRelease` signs with this release key; if they are missing (for example in a fresh clone), release falls back to the debug signing config so the project still builds. The `keystore/` directory, `*.jks`, `*.keystore` and `keystore.properties` are listed in `.gitignore` so the private key and passwords are not pushed.

To create your own release key on another machine:

```bash
mkdir -p keystore
keytool -genkeypair -v -keystore keystore/tubeflow-release.jks \
  -alias tubeflow -keyalg RSA -keysize 4096 -validity 10000 \
  -storepass "YOUR_RANDOM_PASSWORD" -keypass "YOUR_RANDOM_PASSWORD" \
  -dname "CN=TubeFlow, OU=Release, O=TubeFlow, L=Unknown, ST=Unknown, C=US"

cat > keystore/keystore.properties <<'PROPS'
storeFile=keystore/tubeflow-release.jks
storePassword=YOUR_RANDOM_PASSWORD
keyAlias=tubeflow
keyPassword=YOUR_RANDOM_PASSWORD
PROPS
chmod 600 keystore/tubeflow-release.jks keystore/keystore.properties
```

Verify a built APK with Android build-tools:

```bash
apksigner verify --print-certs app/build/outputs/apk/release/app-release.apk
```

---

## Permissions

- `INTERNET`, `ACCESS_NETWORK_STATE` — fetch videos, thumbnails, metadata and the public GitHub profile.
- `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MEDIA_PLAYBACK`, `WAKE_LOCK` — background audio/video playback with the screen off.
- `POST_NOTIFICATIONS` — playback/download notifications on Android 13+.

No location, contacts, camera or microphone permissions are requested.

---

## Privacy & Restrictions

- History, search history, playback progress, playlists, settings, cookies and downloads stay on-device.
- Cookies are **OPTIONAL** and no needs to import. So don't import in unless you can't access any videos.
- Content that requires access you do not have is rejected with an explanatory error.
- Downloads and playback depend on the source content being publicly accessible and on yt-dlp/youtube support; failures are surfaced as structured errors.

---

## Warning

- **Short**, which is beta, and useless, this one in the future will be delete or keep with improvement, so stay patient for update

---

## Third-Party Components

- [yt-dlp](https://github.com/yt-dlp/yt-dlp) and [yt-dlp-ejs](https://github.com/yt-dlp/yt-dlp-ejs)
- Chaquopy Python for Android
- AndroidX, Material Components for Android, Navigation, Room, Lifecycle
- AndroidX Media3 ExoPlayer
- Coil image loader
- Kotlin, Kotlinx Coroutines and Kotlinx Serialization

All third-party components remain under their respective licenses.
