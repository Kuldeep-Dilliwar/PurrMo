<div align="center">

<img src="app/src/main/res/drawable/ic_purrmo_logo.webp" alt="PurrMo Logo" width="128" height="128" />

# PurrMo

**Silky Optical-Flow Slow-Motion & High-FPS Boost Video Studio for Android**
*100% free of cost — just like how cats look cute free of cost.*

[![Android API 24+](https://img.shields.io/badge/Android-API%2024%2B-F9C7D3?style=for-the-badge&logo=android&logoColor=361F2A&labelColor=D84B7E)](https://developer.android.com)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.4-FFD8E6?style=for-the-badge&logo=kotlin&logoColor=361F2A&labelColor=8E5B72)](https://kotlinlang.org)
[![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-Material%203-FFE0D4?style=for-the-badge&logo=jetpackcompose&logoColor=361F2A&labelColor=E57A57)](https://developer.android.com/compose)
[![OpenGL ES 3.0](https://img.shields.io/badge/GPU-OpenGL%20ES%203.0-FDE4EC?style=for-the-badge&logo=opengl&logoColor=361F2A&labelColor=D84B7E)](https://www.khronos.org/opengles/)
[![Up to 240 FPS](https://img.shields.io/badge/Output-Up%20to%20240%20FPS-FFD8E6?style=for-the-badge&logo=android&logoColor=361F2A&labelColor=D84B7E)](../../releases/latest)
[![Lightweight APK](https://img.shields.io/badge/APK-~9%20MB-E9F5DB?style=for-the-badge&logo=android&logoColor=2B4022&labelColor=5E8B48)](../../releases/latest)
[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-F9C7D3?style=for-the-badge&logo=gnu&logoColor=361F2A&labelColor=8E5B72)](LICENSE)
[![Free APK Download](https://img.shields.io/badge/Download-Free%20APK-D84B7E?style=for-the-badge&logo=github&logoColor=FFFFFF&labelColor=361F2A)](../../releases/latest)

<br />

<img src="app/src/main/res/drawable/img_purrmo_hero_cat.webp" alt="PurrMo Strawberry Milk Cat Studio Banner" width="760" />

</div>

---

## Download Free on Android

Anyone can install **PurrMo** (~9 MB) directly on their Android device (Android 7.0+ / API 24+) completely free — no subscriptions, no watermarks, no cloud uploads, and zero invasive storage permissions.

1. Open the **[Latest GitHub Release](../../releases/latest)** (always synced with the newest code & APK).
2. Download **`PurrMo-latest.apk`** (or the latest tagged **`PurrMo-v*.apk`**) to your Android phone.
3. Tap the downloaded `.apk` file and allow **Install unknown apps** if prompted.
4. Launch **PurrMo**, pick any video (or **Share** / **Open With** straight from your Gallery or another app!), and weave silky slow-motion or high-FPS magic!

---

## Features

- **Real GPU Optical-Flow Frame Interpolation**: Synthesizes brand-new intermediate frames instead of choppy frame duplication — supporting both **1× FPS Boost** (`30 → 60 / 120 / 240 fps` at normal playback speed) and **High-FPS Slow Motion** (`0.5x`, `0.25x`, `0.125x`).
- **Up to 240 fps (*Zoomies*) with Resolution-First Hardware Guard**:
  - Choose **Match** (native FPS), **60 fps** (*Silky*), **120 fps** (*Purr*), or **240 fps** (*Zoomies*) with theme-matched monochrome vector icons beside every preset.
  - Prioritizes crisp native resolution first and automatically steps down a resolution-first hardware encoder FPS ladder (`240 → 120 → 60 → 30 fps`) if a phone's H.264 encoder cannot sustain 240 fps at 1080p/4K — showing a friendly hardware-cap note on the Result Card when capped.
- **Frame-Locked Audio Sync**:
  - **1× FPS Boost**: Bit-exact original audio passthrough anchored to the exact first decoded video frame timestamp (`videoOriginPtsUs`) and trimmed cleanly to rendered video duration, so lip-sync stays locked at 60 / 120 / 240 fps with zero quality or pitch loss.
  - **Slow-Mo Soundtrack**: Linear PCM time-stretching locked directly to the actual rendered video duration (`actualVideoDurationUs`) and interleaved in ascending PTS order with the video track inside `MediaMuxer`.
  - **Mute (Dreamy)**: Instant silent slow-motion export when you want pure visuals.
- **Instant 0%–100% Real-Time Progress & Live ETA**:
  - Timestamp-accurate variable-frame-rate (VFR) progress tracking (`RenderProgressTracker`) that starts immediately at 0% and transitions straight to your finished Result Card the moment saving completes — with zero artificial startup or completion delays.
  - Shows live elapsed time, live estimated time remaining (`ETA`), generated frame counter, and real-time render speed (`fps`).
- **3-Tier Output Quality (Original Quality by Default)**:
  - **Original**: Preserves full native HD / 4K resolution and high source bitrate (guarded by `MediaCodecInfo.VideoCapabilities`).
  - **Full HD**: Crisp up-to-1080p output with balanced file sizes.
  - **Compact**: Fast, lightweight 720p exports ideal for quick sharing.
  - Displays live projected resolution & FPS before rendering, live `fps` while rendering, and crisp **output resolution + FPS + render speed** stat badges when finished.
- **Theme-Matched Strawberry Milk & Velvet Berry Aesthetic**:
  - Crafted with Material 3, rounded `Fredoka` & `Quicksand` typography, plush pastel elevation layers, cat-ear branding, snappy animated paw-print progress meter, theme-tinted `PurrMoIcons` vector iconography across all Studio controls (including FPS presets), and a one-tap **Velvet Berry** dark mode toggle.
- **Full Studio Controls**:
  - Scroll-safe handle-only **Trim Filmstrip Timeline** with decoded video thumbnails, reset button, and live `Original → Output` duration readout.
  - **Speed Presets**: `1x` (FPS Boost), `0.5x` (2× slower), `0.25x` (4× slower), and `0.125x` (8× slower).
  - **Optical-Flow Smoothness Presets**: `Fast`, `Balanced`, and `Silky` multi-scale pyramidal refinement.
  - **Before / After Comparison**: Instant native `MediaPlayer` + `TextureView` toggle between your trimmed original clip and the freshly rendered PurrMo result.
- **Multi-Video Priority Render Queue & Screen-Off Rendering**:
  - Queue multiple videos back-to-back without waiting — tap the live top banner anytime to open the **Priority Render Queue** sheet to reorder (`Bump to Next`, `Up`, `Down`) or cancel individual jobs.
  - Powered by an Android Foreground Service (`mediaProcessing`) with per-clip WakeLock renewal and automatic player decoder release when your screen turns off.
  - Delivers a cute per-video completion alert with thumbnail plus an **All Done!** batch summary notification.
- **Android Share Sheet & Open With Target**: Send any video straight into PurrMo from Google Photos, Gallery, Files, or messaging apps.
- **Built-In Sample Cat Clip**: Tap **Try Sample Cat Clip** on first launch to procedurally encode a real 2-second 30fps animated kitten MP4 on-device and test the full optical-flow pipeline immediately.
- **On-Device My Clips Gallery**: Room-backed local gallery with LRU-cached thumbnails, speed & FPS badges, full-screen playback modal, rename, delete, one-tap **Save to Android Gallery** (`Movies/PurrMo` via `MediaStore`), and native Android **Share Sheet** support.
- **Ultra-Lightweight (~9 MB) & Privacy-Friendly**: Uses Android's zero-permission Photo Picker (`PickVisualMedia`), scoped `MediaStore` export, lightweight native player/thumbnail/icon components, and 100% on-device GPU processing.

---

## Under the Hood: Turbo Optical-Flow + OpenGL ES 3.0 Engine

PurrMo runs a zero-quality-loss, memory-recycled video interpolation & audio-sync pipeline directly on-device:

```text
  Input Video (Photo Picker / Share Sheet / Open With)
         │
         ▼
  MediaExtractor + MediaCodec (Hardware Decode · Rotation-Aware · Trimmed)
         │
         ├──► FrameRateScheduler (Exact Source PTS · 1x Boost & Slow-Mo · Up to 240 fps)
         │
         ├──► Compact Base-Grid Luma ──► Multi-Core Pyramidal DIS Optical Flow
         │    (bulk-row YUV extract)     (Single Reused FlowWorkspace · Zero GC Churn)
         │                                       │
         └──► Planar YUV420 (Y, U, V)            ▼
                  │                   Upload ONLY Incoming Frame (Ping-Pong GL_R8)
                  │                   + GL_RG32F Flow Texture ONCE per Frame Pair
                  └──────────────────────────────┤
                                                 ▼
                              Headless EGL14 + GLES 3.0 Fragment Shader
                              • Bidirectional pixel warping (t ∈ (0, 1))
                              • Native GPU YUV420 → RGB (BT.709 HD / BT.601 SD)
                              • Zero-copy vertex rotation directly to encoder surface
                                                 │
                                                 ▼
            Resolution-First H.264 Encoder Ladder (240 → 120 → 60 → 30 fps cap)
                                                 │
                                                 ▼
        SlowMoAudioMuxer (1x Passthrough or Duration-Locked Stretch · PTS-Interleaved MP4)
```

Key GPU & Codec engineering details baked in:
- **GPU Planar YUV420 + O(1) Ping-Pong Texture Swapping**: Uploads raw `GL_R8` luma/chroma planes via `glTexSubImage2D` and flips texture slot indices in O(1) — cutting CPU→GPU upload bandwidth by **5.3×** at 1080p while keeping exact ITU-R **BT.709** (HD) / **BT.601** (SD) color accuracy.
- **Single Reused `FlowWorkspace` + O(1) Integral-Image Structure Tensors**: Pre-allocates all pyramid buffers once per render to eliminate per-frame heap churn and GC pauses.
- **Exact PTS Scheduling & Frame-Locked Audio Muxing**: `FrameRateScheduler` maps variable-frame-rate input timestamps directly to target 60 / 120 / 240 fps slots, while `SlowMoAudioMuxer` anchors passthrough or stretched AAC packets to `videoOriginPtsUs` / `actualVideoDurationUs` and interleaves both tracks in ascending PTS order.
- **Strict GLES 3.0 & Hardware Encoder Compliance**: Uses `GL_UNPACK_ALIGNMENT = 1`, `GL_NEAREST` on `GL_RG32F` (with automatic packed `RGBA8` fallback on exotic GPUs), keyframe-gated 0-based MP4 muxing, and queries `MediaCodecInfo.VideoCapabilities` so Original 1080p/4K and 240 fps exports stay safe across devices.
- **Cooperative Cancellation**: Pressing **Cancel Render** safely stops the render thread, releases EGL/MediaCodec surfaces, and deletes partial temporary files.

---

## Tech Stack

| Layer | Technology |
| --- | --- |
| **UI & Design** | Kotlin, Jetpack Compose, Material 3, Adaptive `NavigationBar` / `NavigationRail`, Edge-to-Edge Insets |
| **Typography & Lightweight Media** | Bundled WebP Cat Art & Google Fonts (`Fredoka` + `Quicksand`), Theme-Matched `PurrMoIcons` Vector Registry, Native `MediaPlayer` + `TextureView`, LRU-Cached `LocalThumbnailImage` |
| **Video, Audio & GPU Engine** | `MediaExtractor`, `MediaCodec`, `MediaMuxer`, `EGL14`, `GLES30` (`#version 300 es`), Multi-Core Pyramidal DIS Optical Flow, `FrameRateScheduler`, `SlowMoAudioMuxer` |
| **Persistence, Background & Export** | Room Database (KSP), `mediaProcessing` Foreground Service + Priority Queue, Scoped `MediaStore` (`Movies/PurrMo`), `FileProvider` Share Sheet |

---

## Automated CI/CD & Free Releases

This repository includes a ready-to-run GitHub Actions workflow at **`.github/workflows/ci-release.yml`** that builds, tests, and publishes downloadable APKs automatically:

### 1. Automatic Build, Test & Rolling Release on Every Push to `main`
- Sets up **JDK 21**, **Android SDK (API 36.1)**, and **Gradle 9.3.1** in headless CI mode.
- Runs all **6 PurrMo unit test suites**:
  - `DenseOpticalFlowTest`
  - `OutputResolutionHelperTest`
  - `RenderQueueOperationsTest`
  - `SharedVideoIntentParserTest`
  - `RenderProgressTrackerTest`
  - `FrameRateSchedulerTest`
- Packages the lightweight installable **`PurrMo-latest.apk`** (~9 MB) with a `SHA256SUMS.txt` checksum.
- Cleanly refreshes the rolling **`latest`** tag and GitHub Release so the release date, commit SHA, source code archive, and APK always match the exact newest build.

### 2. Publishing a Permanent Versioned Release
- **Option A — Push a version tag**:
  ```bash
  git tag v1.0.0
  git push origin v1.0.0
  ```
- **Option B — One-click manual release**:
  Go to **GitHub → Actions → PurrMo Android CI & Free APK Release → Run workflow**, enter a tag like `v1.0.0`, keep **Publish a public GitHub Release** checked, and click **Run workflow**.

### 3. Optional: Signed Production Release APK & Play Store AAB
Even with zero secrets configured, CI publishes a ready-to-install APK immediately. When you're ready to publish a Play Store release with your own upload keystore, add these three secrets under **GitHub Repository → Settings → Secrets and variables → Actions**:

| Secret Name | Description |
| --- | --- |
| `RELEASE_KEYSTORE_BASE64` | Base64-encoded `.jks` keystore (`base64 -w 0 my-upload-key.jks`) with key alias `upload` |
| `STORE_PASSWORD` | Keystore password |
| `KEY_PASSWORD` | Key password for the `upload` alias |

Once configured, CI automatically builds an R8-minified signed **release APK** and **Google Play `.aab` bundle** (and shreds the temporary keystore file immediately after building).

---

## Building Locally

Requires **JDK 21**, **Android SDK (compileSdk 36.1)**, and **Gradle 9.3.1**.

```bash
# Run all 6 PurrMo unit test suites
gradle :app:testDebugUnitTest \
  --tests "com.example.DenseOpticalFlowTest" \
  --tests "com.example.OutputResolutionHelperTest" \
  --tests "com.example.RenderQueueOperationsTest" \
  --tests "com.example.SharedVideoIntentParserTest" \
  --tests "com.example.RenderProgressTrackerTest" \
  --tests "com.example.FrameRateSchedulerTest"

# Build the lightweight installable APK
gradle :app:assembleDebug
```

The generated APK will be output at `app/build/outputs/apk/debug/app-debug.apk`.

---

## License

Copyright © 2026 **Kuldeep Dilliwar**

**PurrMo** is free and open-source software licensed under the **GNU General Public License v3.0 (GPL-3.0)**. You are free to use, study, share, and modify PurrMo under the terms of the GPLv3 — and any distributed modifications or forks must also remain open source under the same license.

See the full license text in [`LICENSE`](LICENSE).

---

<div align="center">
Made with strawberry milk, optical flow, and cat purrs.
</div>
