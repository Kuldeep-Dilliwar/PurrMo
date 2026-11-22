<div align="center">

<img src="app/src/main/res/drawable/ic_purrmo_logo.png" alt="PurrMo Logo" width="128" height="128" style="border-radius: 28px;" />

# PurrMo

**Silky Optical-Flow Slow-Motion Video Studio for Android**
*100% free of cost — just like how cats look cute free of cost.*

[![Android API 24+](https://img.shields.io/badge/Android-API%2024%2B-F9C7D3?style=for-the-badge&logo=android&logoColor=361F2A&labelColor=D84B7E)](https://developer.android.com)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.4-FFD8E6?style=for-the-badge&logo=kotlin&logoColor=361F2A&labelColor=8E5B72)](https://kotlinlang.org)
[![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-Material%203-FFE0D4?style=for-the-badge&logo=jetpackcompose&logoColor=361F2A&labelColor=E57A57)](https://developer.android.com/compose)
[![OpenGL ES 3.0](https://img.shields.io/badge/GPU-OpenGL%20ES%203.0-FDE4EC?style=for-the-badge&logo=opengl&logoColor=361F2A&labelColor=D84B7E)](https://www.khronos.org/opengles/)
[![Free APK Download](https://img.shields.io/badge/Download-Free%20APK-D84B7E?style=for-the-badge&logo=github&logoColor=FFFFFF&labelColor=361F2A)](../../releases/latest)

<br />

<img src="app/src/main/res/drawable/img_purrmo_hero_cat.jpg" alt="PurrMo Strawberry Milk Cat Studio Banner" width="760" />

</div>

---

## Download Free on Android

Anyone can install **PurrMo** directly on their Android device (Android 7.0+ / API 24+) completely free — no subscriptions, no watermarks, no cloud uploads, and zero invasive storage permissions.

1. Open the **[Latest GitHub Release](../../releases/latest)** (or grab the newest build from the **Actions → PurrMo Android CI & Free APK Release** artifacts).
2. Download **`PurrMo-*.apk`** to your Android phone.
3. Tap the downloaded `.apk` file and allow **Install unknown apps** if prompted.
4. Launch **PurrMo**, pick any video from your gallery (or tap **Try Sample Cat Clip**), and weave silky slow-motion magic!

---

## Features

- **Real GPU Optical-Flow Frame Interpolation**: Synthesizes brand-new intermediate frames (`0.5x`, `0.25x`, `0.125x` — up to **7 GPU-warped frames** between every pair of original frames) instead of choppy frame duplication.
- **Strawberry Milk & Blush Pink Cat Aesthetic**: Crafted with Material 3, rounded Fredoka & Quicksand typography, plush pastel elevation layers, cat-ear branding, animated paw-print rendering progress, and a one-tap **Velvet Berry** dark mode toggle.
- **Full Studio Controls**:
  - Visual filmstrip **Trim Timeline** with decoded video thumbnails and live `Original → Slow-Mo` output duration readout.
  - **Speed Presets**: `0.5x` (2× slower), `0.25x` (4× slower), and `0.125x` (8× slower).
  - **Optical-Flow Smoothness Presets**: `Fast`, `Balanced`, and `Silky` multi-scale pyramidal refinement.
  - **Soundtrack Control**: `Mute (Dreamy)` or `Slow-Mo Audio` (linear time-stretched PCM re-encoded to AAC).
  - **Before / After Comparison**: Instant Media3 ExoPlayer toggle between your trimmed original clip and the freshly rendered PurrMo result.
- **Built-In Sample Cat Clip**: Tap **Try Sample Cat Clip** on first launch to procedurally encode a real 2-second 30fps animated kitten MP4 on-device and test the full optical-flow pipeline immediately.
- **On-Device My Clips Gallery**: Room-backed local gallery with thumbnails, speed badges, full-screen playback modal, rename, delete, one-tap **Save to Android Gallery** (`Movies/PurrMo` via `MediaStore`), and native Android **Share Sheet** support.
- **Background & Screen-Off Rendering + Cute Notifications**: Powered by an Android Foreground Service (`mediaProcessing`) with a safe time-bounded wake lock, so you can switch apps or lock your screen while PurrMo weaves frames. Includes a live cat-icon progress notification with a quick Cancel button, plus a cute high-priority *"Meow! Your PurrMo is purr-fectly ready!"* alert with your video thumbnail that opens straight to your finished clip.
- **Privacy & Play Policy Friendly**: Uses the zero-permission Android Photo Picker (`PickVisualMedia`), scoped `MediaStore` export, and 100% on-device GPU processing.

---

## Under the Hood: Optical-Flow + OpenGL ES 3.0 Engine

PurrMo runs the complete slow-motion interpolation pipeline directly on-device:

```text
  Input Video (Photo Picker)
         │
         ▼
  MediaExtractor + MediaCodec (Hardware Decode · Rotation-Aware · Trimmed)
         │
         ├──► Luma Grayscale ──► Coarse-to-Fine Pyramidal DIS Optical Flow (dx, dy)
         │                                       │
         └──► RGBA8 Frame Pair (Prev, Curr)      ▼
                         │            Upload Prev, Curr & GL_RG32F Flow ONCE
                         └───────────────────────┤  (outside interpolation loop)
                                                 ▼
                              Headless EGL14 + GLES 3.0 Fragment Shader
                              coordPrev = vTexCoord - flow * uT / uTexSize
                              coordCurr = vTexCoord + flow * (1.0 - uT) / uTexSize
                              fragColor = mix(colorPrev, colorCurr, uT)
                                                 │
                                                 ▼
                         MediaCodec H.264 Surface Encoder + MediaMuxer (.mp4)
```

Key GPU & Codec engineering details baked in:
- **`GL_UNPACK_ALIGNMENT = 1` & `GL_PACK_ALIGNMENT = 1`** to handle cropped or non-standard video resolutions cleanly.
- **`GL_NEAREST` filtering on `GL_RG32F` float flow textures** for strict OpenGL ES 3.0 compliance (with automatic packed `RGBA8` fallback on exotic drivers).
- **Zero-copy rotation & surface encoding**: Renders warped frames directly into `MediaCodec.createInputSurface()` with display rotation applied in vertex texture coordinates — eliminating `glReadPixels` bottlenecks and BGR/RGB channel swaps.
- **Cooperative cancellation**: Pressing **Cancel Render** safely stops the loop, tears down EGL/MediaCodec resources, and deletes partial temporary files.

---

## Tech Stack

| Layer | Technology |
| --- | --- |
| **UI & Design** | Kotlin, Jetpack Compose, Material 3, Adaptive `NavigationBar` / `NavigationRail`, Edge-to-Edge Insets |
| **Typography & Media UI** | Bundled Google Fonts (`Fredoka` + `Quicksand`), Coil, Jetpack Media3 ExoPlayer |
| **Video & GPU Engine** | `MediaExtractor`, `MediaCodec`, `MediaMuxer`, `EGL14`, `GLES30` (`#version 300 es`), Pyramidal DIS Optical Flow |
| **Local Persistence & Export** | Room Database (KSP), Scoped `MediaStore` (`Movies/PurrMo`), `FileProvider` Share Sheet |

---

## Automated CI/CD & Free Releases

This repository includes a ready-to-run GitHub Actions workflow at **`.github/workflows/ci-release.yml`** that builds, tests, and publishes downloadable APKs automatically:

### 1. Automatic Build & Test on Every Push / PR
- Sets up **JDK 21**, **Android SDK (API 36)**, and **Gradle 9.3.1**.
- Runs the optical-flow and unit test suite (`DenseOpticalFlowTest` & `ExampleUnitTest`).
- Packages an installable `PurrMo.apk` and uploads it as a GitHub Actions artifact (`PurrMo-Android-APK`) with a `SHA256SUMS.txt` checksum.

### 2. Publishing a Public Free Download Release
You have two effortless ways to publish a public release anyone can download from the **Releases** page:

- **Option A — Push a version tag**:
  ```bash
  git tag v1.0.0
  git push origin v1.0.0
  ```
- **Option B — One-click manual release**:
  Go to **GitHub → Actions → PurrMo Android CI & Free APK Release → Run workflow**, enter a tag like `v1.0.0`, keep **Publish a public GitHub Release** checked, and click **Run workflow**.

### 3. Optional: Signed Production Release APK & Play Store AAB
Even with zero secrets configured, the pipeline publishes a ready-to-install APK immediately. When you're ready to sign production releases with your own upload keystore, add these three secrets under **GitHub Repository → Settings → Secrets and variables → Actions**:

| Secret Name | Description |
| --- | --- |
| `RELEASE_KEYSTORE_BASE64` | Base64-encoded `.jks` keystore (`base64 -w 0 my-upload-key.jks`) with key alias `upload` |
| `STORE_PASSWORD` | Keystore password |
| `KEY_PASSWORD` | Key password for the `upload` alias |

Once configured, CI automatically builds and attaches both a **signed release APK** and a **Google Play `.aab` bundle** (and shreds the temporary keystore file immediately after building).

---

## Building Locally

Requires **JDK 21**, **Android SDK (compileSdk 36)**, and **Gradle 9.3.1**.

```bash
# Run unit & optical-flow verification tests
gradle :app:testDebugUnitTest --tests "com.example.DenseOpticalFlowTest"

# Build an installable debug APK
gradle :app:assembleDebug
```

The generated APK will be output at `app/build/outputs/apk/debug/app-debug.apk`.

---

<div align="center">
Made with strawberry milk, optical flow, and cat purrs.
</div>
