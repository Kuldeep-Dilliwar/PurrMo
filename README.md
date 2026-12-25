<div align="center">

<img src="app/src/main/res/drawable/ic_purrmo_logo.webp" alt="PurrMo Logo" width="128" height="128" />

# PurrMo

**Silky Optical-Flow Slow-Motion & High-FPS Boost Video Studio for Android**
*100% free of cost — just like how cats look cute free of cost.*

[![Android API 24+](https://img.shields.io/badge/Android-API%2024%2B-F9C7D3?style=for-the-badge&logo=android&logoColor=361F2A&labelColor=D84B7E)](https://developer.android.com)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.4-FFD8E6?style=for-the-badge&logo=kotlin&logoColor=361F2A&labelColor=8E5B72)](https://kotlinlang.org)
[![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-Material%203-FFE0D4?style=for-the-badge&logo=jetpackcompose&logoColor=361F2A&labelColor=E57A57)](https://developer.android.com/compose)
[![OpenGL ES 3.0 Zero-Copy](https://img.shields.io/badge/Zero--Copy%20GPU-OpenGL%20ES%203.0-FDE4EC?style=for-the-badge&logo=opengl&logoColor=361F2A&labelColor=D84B7E)](https://www.khronos.org/opengles/)
[![Up to 240 FPS](https://img.shields.io/badge/Output-Up%20to%20240%20FPS-FFD8E6?style=for-the-badge&logo=android&logoColor=361F2A&labelColor=D84B7E)](#download-free-on-android-google-play)
[![Play Store Size](https://img.shields.io/badge/Play%20Store-1.78%20MB-E9F5DB?style=for-the-badge&logo=googleplay&logoColor=2B4022&labelColor=5E8B48)](#download-free-on-android-google-play)
[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-F9C7D3?style=for-the-badge&logo=gnu&logoColor=361F2A&labelColor=8E5B72)](LICENSE)
[![Get it on Google Play](https://img.shields.io/badge/Google%20Play-Early%20Access-D84B7E?style=for-the-badge&logo=googleplay&logoColor=FFFFFF&labelColor=361F2A)](#download-free-on-android-google-play)

<br />

<img src="app/src/main/res/drawable/img_purrmo_hero_cat.webp" alt="PurrMo Strawberry Milk Cat Studio Banner" width="760" />

</div>

---

## Download Free on Android (Google Play)

Install **PurrMo** (**1.78 MB** on Google Play, Android 7.0+ / API 24+) completely free — no subscriptions, no ads, no watermarks, no cloud uploads, and zero invasive storage permissions.

> **Help PurrMo launch publicly on Google Play!** Google Play requires **12 Early Access testers for 14 days** before opening the store page to everyone. Direct GitHub APK downloads are paused in favor of Google Play so every install counts toward public launch — and you get a smaller **1.78 MB** Play-verified build with automatic updates!

1. **Join the PurrMo Testers Google Group:** Open **[groups.google.com/g/purrmo-testers](https://groups.google.com/g/purrmo-testers)** and click **Join group** (using the same Google account as your Play Store).
2. **Opt in & Install from Google Play:** Open **[play.google.com/apps/testing/com.aistudio.purrmo.ktnpqr](https://play.google.com/apps/testing/com.aistudio.purrmo.ktnpqr)**, tap **Become a tester**, and install directly from the **[Google Play Store](https://play.google.com/store/apps/details?id=com.aistudio.purrmo.ktnpqr)**.
3. **Keep PurrMo installed for 14 days** to help unlock the public Play Store launch — thank you so much!
4. Launch **PurrMo**, pick any video (or **Share** / **Open With** straight from your Gallery or another app!), and weave silky slow-motion or high-FPS magic!

*(Prefer to audit or compile yourself? PurrMo is 100% open-source GPLv3 — see [Building Locally](#building-locally) below.)*

---

## What's New

- **Zero-Bloat Fullscreen Video Player & Controls (v1.0.6)**: Watch original previews, newly rendered slow-motion/high-FPS results, and saved clips in edge-to-edge fullscreen right inside PurrMo — with zero heavy third-party media libraries! Includes auto-hiding scrub bar & play/pause, screen-awake playback, double-tap `±5s`/`±10s` seek bursts, smooth vertical brightness & media-volume swipes, Fit/Fill scaling + pinch-to-zoom (`1×–4×`) & pan, `0.25×–2×` playback speed toggle, audio track & zero-copy soft subtitle picker, one-tap portrait/landscape rotation toggle, single-decoder handoff with playhead resume, hardened render-cancellation & queue recovery, and full TV remote & keyboard shortcuts (`Space`/`K`, `←`/`→`, `F`/`Esc`, `M`, `[`/`]`, `Z`).
- **Zero-Copy Large-Video Streaming & Storage Protection (v1.0.5)**: Imported videos (even multi-gigabyte 4K clips) now stream directly from their original `content://` source with **0 bytes copied** into app cache — including pure-Kotlin `FileChannel` MKV/MP4 track-name and subtitle inspection! Eliminates storage multiplication across repeated imports, automatically sweeps legacy cached imports and orphaned render scratch files on launch and after renders, and adds a live **Storage & Temp Cache** card with a one-tap **Clear Temp Cache** button inside **About** (never touching saved renders in **My PurrMo Clips**).
- **Full Android TV & Google TV Remote Experience (v1.0.4)**: Built-in Android TV Leanback launcher & custom Strawberry Milk TV banner, unmistakable high-contrast D-pad focus rings across every Studio, My Clips, Custom FPS, Time Wheel, and Queue control, modal focus trapping with automatic primary-action focus on saved clip playback, and silky card-by-card D-pad `▲`/`▼` remote navigation through Hardware Specs, About, and expanded Open-Source License texts — plus smart crash-proof picker fallbacks across Android TV, ChromeOS, and PC emulators.
- **Multi-Display Phone, Tablet, PC & Waydroid Studio + Full Mouse & Keyboard Support**: Automatically adapts into a sleek **side-by-side two-pane Studio** on tablets, ChromeOS, PCs, and Waydroid (`>= 840dp`), converts bottom sheets into viewport-safe **centered floating modals** on wide windows (`>= 600dp`), and bounds every video player & dialog height so zero controls clip on short landscape or resizable windows. Includes full keyboard shortcuts (`Space`/`K`, `←`/`→`, `Shift+←`/`→`, `I`/`O` Trim In/Out, `M` Mute, `Ctrl+Enter` Render, `Esc`, plus Time Wheel `↑`/`↓`/`Tab`/`Enter`), **mouse-wheel scrolling** on Time Wheel columns, Trim Filmstrip handles, and Custom FPS, pointer **hand hover cursors**, subtle PC hover tooltips, and a compact **Keyboard & Mouse Shortcuts** guide inside **About & Licenses**!
- **Custom FPS Mode (15–240 fps) + One-Tap "Match Screen Hz"**: Tap the new **Custom** chip in the Studio FPS selector to open an inline Custom FPS panel with quick display refresh-rate pills (**48**, **72**, **90**, **144**, **165**), a one-tap **Match Screen** button that detects your device's exact display refresh rate (e.g., `90 Hz`, `120 Hz`, `144 Hz`) for zero frame-pacing judder, plus `−`/`+` steppers and direct number entry (safely hardware-capped at render time).
- **4K / 120fps Dynamic Buffer & Bulletproof Audio Preservation**: Upgraded the streaming remuxer with a dynamically growing sample buffer (`DynamicSampleBufferReader`) that cleanly handles multi-megabyte 4K/8K keyframes without overflowing, plus automatic **AAC-LC transcode fallback** and an honest Result Card notice if an unsupported/corrupt source audio track still renders silent.
- **Cute Alarm-Style Trim Time Wheel ("Purr-cise Time Wheel") with Live Start & End Frame Previews**: Tap the blush **`In`** or **`Out`** time pills beneath the filmstrip to open a swipe-proof magnetic spinning wheel picker (`MM:SS.MS` with 50ms precision, expanding automatically to `HH:MM:SS.MS` for 1-hour+ videos) featuring side-by-side live decoded **Start (In)** & **End (Out)** video frame preview cards, haptic ticks, one-tap **Use current frame** playhead capture, **`10s` / `20s` / `30s` / `1m`** quick clip length chips, and seek-gated live handle scrubbing that immediately loops your newly trimmed highlight!
- **MKV & MP4 Track-Name & Full Subtitle Preservation**: Pure-Kotlin Matroska EBML (`MatroskaTrackParser`), ISO-BMFF (`Mp4ContainerTrackParser`), and multi-track MP4 muxer (`MultiTrackMp4Muxer` + `MultiTrackMediaRemuxer` + `SubtitleTrackConverter`) with **zero FFmpeg bloat** (~9 MB APK). Preserves **all audio tracks with their original track titles, ISO 639-2 + BCP-47 (`elng`) languages, and default flags** for VLC & MX Player (audio **ON by default**), transcodes Opus/Vorbis/AC-3/FLAC cleanly to AAC-LC, and extracts **all embedded text subtitle tracks** (`ASS`/`SSA`, `SRT`, `WebVTT`/`wvtt`, `tx3g`, `TTML`, including zlib-compressed MKV subtitles) in one fast streaming pass — keeping every track intact even when quiet inside a trimmed highlight!
- **Dual Render Engine Selector (`Hybrid (CPU+GPU)` vs. `Zero-Copy (GPU)`) & GPU Thermal Control**: Pick your favorite engine right inside the Studio without swapping APKs — **Hybrid (CPU+GPU)** (default; multi-core DIS patch optical flow + GLES 3.0 GPU warp for cooler, cohesive motion) or **Zero-Copy (GPU)** (100% on-GPU `SurfaceTexture` OES Lucas-Kanade optical flow & warp with zero CPU pixel copies). In **Zero-Copy (GPU)** mode, toggle freely between **Smart Thermal** (adaptive GPU breather pacing via Android thermal APIs with full resolution & FPS) and **Uncapped** (maximum sustained GPU speed). Your preferences are remembered automatically and snapshotted per queued job!
- **240 fps (*Zoomies*) & Frame-Locked Audio Sync**: Boost clips up to `240 fps` with a resolution-first hardware encoder ladder (`240 → 120 → 60 → 30 fps`), bit-exact 1× original audio passthrough, and duration-locked slow-mo soundtrack stretching.
- **"Your Phone's Purr Engine" Zero-Copy Hardware Inspector**: Live tappable **Zero-Copy GPU · Hardware Accelerated** status pill right beneath the FPS presets, GPU FP16/RGBA8 precision badge, gentle paw cap hints (`Cap 60` / `Cap 120`) on FPS buttons above your device's limit, and a full **720p / 1080p / 4K Max FPS** breakdown sheet.
- **Render Hardware Priority (Zero Preview Contention)**: Automatically releases the Studio preview `MediaPlayer` and hardware video decoder the instant rendering starts — dedicating 100% of your phone's VPU, GPU, and audio resources to rendering, and keeping the preview gently paused on a crisp still frame until tapped when minimized.
- **Single-Window Recent Apps (`singleTask`)**: Locked to one clean PurrMo card in Android's Recent Apps across Home, Share Sheet, Open With, and Notifications — reusing your open window and jumping straight to newly shared or finished clips without duplicate windows.
- **Production & Google Play Hardening**: Play-compliant `mediaProcessing|shortService` Foreground Service (zero `dataSync`), non-touchscreen PC/Waydroid manifest support (`resizeableActivity="true"`), private on-device Auto Backup exclusions, strictly scoped `FileProvider` sharing, canonical path & virtual-filesystem (`/proc`/`/sys`/`/dev`) intent confinement, persisted Velvet Berry dark mode, branded Strawberry Milk launch theme, plus full [`PRIVACY.md`](PRIVACY.md), [`SECURITY.md`](SECURITY.md), [`CONTRIBUTING.md`](CONTRIBUTING.md), and in-app Open-Source Licenses.

---

## Features

- **Dual Optical-Flow Render Engines (Saved Across Launches)**:
  - **Hybrid (CPU+GPU)** *(Default)*: Multi-core pyramidal DIS patch optical flow + planar YUV420 GLES 3.0 GPU bidirectional warp — naturally cooler thermals with super-stable, cohesive motion.
  - **Zero-Copy (GPU)**: 100% on-GPU `MediaCodec` Surface → `SurfaceTexture` (`GL_TEXTURE_EXTERNAL_OES`) → GPU Lucas-Kanade optical flow & occlusion-aware warp → H.264 Encoder Surface with zero CPU pixel copies (plus automatic fallback to Hybrid on legacy devices).
  - **Selectable GPU Thermal Control** *(Zero-Copy Mode)*: Switch anytime between **Smart Thermal** (reads Android's zero-permission thermal/battery sensors to add gentle GPU cooling breathers when warm while keeping full sharpness & FPS) and **Uncapped** (zero pauses, maximum burst speed).
  - Supports both **1× FPS Boost** (`30 → 60 / 120 / 240 fps` at normal playback speed) and **High-FPS Slow Motion** (`0.5x`, `0.25x`, `0.125x`).
- **Up to 240 fps (*Zoomies*) + Custom FPS (15–240 fps) with Resolution-First Hardware Guard**:
  - Choose **Match** (native FPS), **60 fps** (*Silky*), **120 fps** (*Purr*), **240 fps** (*Zoomies*), or **Custom** (any rate from `15` to `240 fps` with one-tap **Match Screen Hz** plus `48` / `72` / `90` / `144` / `165` screen-sync pills) with theme-matched monochrome vector icons beside every preset.
  - Prioritizes crisp native resolution first and automatically steps down a resolution-first hardware encoder FPS ladder (`240 → 120 → 60 → 30 fps`) if a phone's H.264 encoder cannot sustain 240 fps at 1080p/4K — showing a friendly hardware-cap note on the Result Card when capped.
- **Cute Hardware & Zero-Copy Inspector ("Your Phone's Purr Engine")**:
  - Live tappable **Zero-Copy GPU · Hardware Accelerated** status pill right beneath the FPS presets showing your phone's real max FPS for your current video resolution, plus gentle paw cap hints (`Cap 60` / `Cap 120`) on FPS presets above your phone's hardware limit.
  - Tapping the pill opens **Your Phone's Purr Engine**, a friendly sheet showing whether H.264 video encoding and OpenGL ES 3.0 optical flow/warping run in **Zero-Copy GPU (FP16 / RGBA8)**, **Hardware**, or **Software** mode, your exact GPU & codec names, and a real **720p / 1080p / 4K Max FPS Table** synced to your selected Output Quality.
- **Render Hardware Priority (Zero Preview Contention)**:
  - Immediately stops and releases the Studio preview `MediaPlayer` and hardware video decoder as soon as rendering starts so your phone's video decoder, GPU warper, and encoder run at maximum speed with zero background audio or VPU contention.
  - When you tap **Hide & Run in Background** to trim or queue another clip, the preview stays paused on a crisp still frame with a **Tap to play** button — keeping the hardware decoder freed until you choose to play — and automatically resumes straight into your finished PurrMo Result once rendering completes.
- **Multi-Audio & Soft Subtitle Preservation (Audio ON by Default)**:
  - **All Audio Tracks Preserved**: Automatically detects and preserves every embedded audio track (e.g., `JPN` + `ENG` dual-audio clips) with ISO 639-2 language labels and standard MP4 `alternate_group = 1` switching.
  - **1× FPS Boost & Codec-Safe Transcoding**: Bit-exact AAC passthrough anchored to `videoOriginPtsUs`, plus automatic AAC-LC transcoding for non-MP4 codecs (Opus, Vorbis, AC-3, FLAC, MP3) and 5.1 → stereo downmix.
  - **Slow-Mo Soundtrack**: Linear PCM time-stretching locked directly to `actualVideoDurationUs` across every audio track.
  - **Soft Toggleable MP4 Subtitles (`tx3g`)**: Automatically detects embedded `tx3g`, SRT, WebVTT, ASS/SSA, and TTML tracks, cleans markup, clips to your trim range, scales timing to slow-mo / FPS Boost, and embeds standard toggleable MP4 `tx3g` subtitle tracks (`alternate_group = 2`) viewable in VLC, MX Player, ExoPlayer, and system players.
  - **One-Tap Controls**: Audio starts **ON by default** whenever a clip has sound (with one-tap **Mute (Dreamy)**), and an animated **Subtitles** toggle (`Keep Soft (N)` / `No Subtitles`) appears automatically whenever subtitles are detected.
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
  - Powered by a Play-compliant Android Foreground Service (`mediaProcessing` on Android 15+, `shortService` fallback on Android 14) with per-clip WakeLock renewal and automatic player decoder release when your screen turns off or while rendering.
  - Delivers a cute per-video completion alert with thumbnail plus an **All Done!** batch summary notification.
- **Single-Window Recent Apps & Android Share / Open With Target**:
  - Send any video straight into PurrMo from Google Photos, Gallery, Files, or messaging apps — locked to one clean single-task window (`singleTask` + `documentLaunchMode="never"` + `maxRecents="1"`) so Recent Apps never fills up with duplicate PurrMo cards.
- **Built-In Sample Cat Clip**: Tap **Try Sample Cat Clip** on first launch to procedurally encode a real 2-second 30fps animated kitten MP4 on-device and test the full optical-flow pipeline immediately.
- **On-Device My Clips Gallery**: Room-backed local gallery with LRU-cached thumbnails, speed & FPS badges, full-screen playback modal, rename, delete, one-tap **Save to Android Gallery** (`Movies/PurrMo` via `MediaStore`), and native Android **Share Sheet** support.
- **Ultra-Lightweight (~9 MB) & Privacy-Friendly**: Uses Android's zero-permission Photo Picker (`PickVisualMedia`), scoped `MediaStore` export, lightweight native player/thumbnail/icon components, and 100% on-device GPU processing.

---

## Under the Hood: Dual-Engine Optical-Flow & Zero-Copy GPU Pipeline

PurrMo ships **both** optical-flow pipelines inside one ~9 MB pure-Kotlin APK — letting you pick **Hybrid (CPU+GPU)** for cooler, super-stable DIS patch flow or **Zero-Copy (GPU)** for 100% on-GPU `HardwareBuffer` processing with selectable **Smart Thermal** vs. **Uncapped** pacing:

```mermaid
flowchart TD
    subgraph intake["🐾 1. Intake, Priority &amp; Engine Choice"]
        A(["🎬 <b>Input Video</b><br/>Photo Picker · Share Sheet · Open With<br/>Single-Task Routing"])
        B["🛡️ <b>PreviewHardwarePolicy</b><br/>Releases Studio MediaPlayer &amp; VPU Decoder<br/>on Render Start"]
        SW{"⚙️ <b>Studio Render Engine Toggle</b><br/>Remembered Across Launches · Snapshotted Per Job"}
        A --> B --> SW
    end

    subgraph hybrid["🌸 2A. Hybrid (CPU+GPU) — Default"]
        H1["🎞️ <b>Planar YUV420 Decode</b><br/>Bulk-Row Extract · Single FlowWorkspace"]
        H2["🌊 <b>Multi-Core DIS Optical Flow</b><br/>Pyramidal Patch Search + Integral Tensors<br/>Cooler Thermals &amp; Cohesive Motion"]
        H3["✨ <b>GLES 3.0 YUV→RGB Bidirectional Warp</b><br/>BT.709 / BT.601 · Direct to Encoder Surface"]
        H1 --> H2 --> H3
    end

    subgraph zerocopy["⚡ 2B. Zero-Copy (GPU) — 100% On-GPU"]
        Z1["🎞️ <b>MediaCodec Surface → SurfaceTexture</b><br/>Direct HardwareBuffer OES (0 CPU Copies)<br/>Ping-Pong Full-Res RGBA8 FBOs"]
        Z2["🌊 <b>On-GPU GLES 3.0 Lucas-Kanade Flow</b><br/>GL_R8 Luma Pyramid + 5×5 Gauss-Newton<br/>RG16F Half-Float (Auto RGBA8 Fallback) + Bilateral Smooth"]
        Z3["🌡️ <b>Occlusion-Aware GPU Warp + Thermal Pacer</b><br/>Smart Thermal (Adaptive Cooling) or Uncapped Speed<br/>Direct EGL Swap to Encoder Surface"]
        Z1 --> Z2 --> Z3
    end

    subgraph exportStage["🎀 3. Hardware-Guarded Encode &amp; Frame-Locked Export"]
        J["🚀 <b>Resolution-First H.264 Encoder Ladder</b><br/>FrameRateScheduler (Up to 240 fps)<br/>240 → 120 → 60 → 30 fps Hardware Cap"]
        K["🎵 <b>MultiTrackMediaRemuxer &amp; SlowMoAudioMuxer</b><br/>All Audio Tracks (AAC Passthrough / Transcode / Stretch)<br/>+ Soft Toggleable MP4 Subtitles (tx3g)"]
        L(["💖 <b>Saved PurrMo Clip</b><br/>My Clips Gallery · Movies/PurrMo · Share Sheet"])
        J --> K --> L
    end

    SW -- "Hybrid (CPU+GPU)" --> H1
    SW -- "Zero-Copy (GPU)" --> Z1
    H3 --> J
    Z3 --> J

    classDef milk fill:#FFEAF1,stroke:#D84B7E,stroke-width:2px,color:#361F2A
    classDef blush fill:#FFD6E6,stroke:#C93B70,stroke-width:2px,color:#361F2A
    classDef cream fill:#FFE7DC,stroke:#E57A57,stroke-width:2px,color:#361F2A
    classDef berry fill:#D84B7E,stroke:#FFD6E6,stroke-width:2.5px,color:#FFF8FA
    classDef plum fill:#8E3B63,stroke:#F9C7D3,stroke-width:2px,color:#FFF8FA
    classDef mint fill:#E9F5DB,stroke:#5E8B48,stroke-width:2px,color:#2B4022

    class A,B,SW milk
    class H1,H2 blush
    class Z1,Z2 cream
    class H3,Z3 berry
    class J,K plum
    class L mint

    style intake fill:transparent,stroke:#D84B7E,stroke-width:1.5px,stroke-dasharray:5 4,color:#D84B7E
    style hybrid fill:transparent,stroke:#C93B70,stroke-width:1.5px,stroke-dasharray:5 4,color:#C93B70
    style zerocopy fill:transparent,stroke:#E57A57,stroke-width:1.5px,stroke-dasharray:5 4,color:#E57A57
    style exportStage fill:transparent,stroke:#5E8B48,stroke-width:1.5px,stroke-dasharray:5 4,color:#6EA056

    linkStyle default stroke:#E06D97,stroke-width:2px
```

Key GPU, Thermal, Codec & Android Lifecycle engineering details baked in:
- **Dual First-Class Engines (`RenderEngineMode`)**: Choose **Hybrid (CPU+GPU)** (multi-core pyramidal DIS optical flow + planar YUV420 GLES 3.0 warp) for cooler thermals and cohesive large-motion stability, or **Zero-Copy (GPU)** (`ZeroCopyGpuEngine`) to keep every full-res frame, luma pyramid, Lucas-Kanade optical-flow pass, and warped frame 100% inside GPU VRAM with zero CPU pixel copies.
- **Selectable Zero-Copy Thermal Protection (`ZeroCopyThermalMonitor`)**: Uses zero-permission Android `PowerManager.getCurrentThermalStatus()` (API 29+) with a battery-temperature fallback (API 24–28). In **Smart Thermal** mode, flushes GPU work (`glFlush`) and scales gentle inter-frame breathers only when your phone warms up — preserving full output resolution, bitrate, and FPS — or switch to **Uncapped** for zero pauses and peak burst speed.
- **GLES 3.0 Compatibility & Automatic Safe Fallback**: Probes `GL_RG16F` FBO completeness at runtime (falling back seamlessly to core-guaranteed packed `GL_RGBA8` flow when `GL_EXT_color_buffer_half_float` is absent), deduplicates OEM `SurfaceTexture` rotation matrices (`SurfaceTransformHelper`), and falls back smoothly from Zero-Copy to Hybrid if an exotic software codec declines Surface decoding.
- **Real On-Device Hardware Probing (`DeviceHardwareInspector`)**: Queries `MediaCodecList` + `VideoCapabilities` (including Android 10+ `isHardwareAccelerated` / `isSoftwareOnly` flags) and performs a lightweight 1×1 headless `EGL14`/`GLES30` `GL_RENDERER` & `GL_EXTENSIONS` probe once off-thread to power live Zero-Copy GPU badges, FP16/RGBA8 precision indicators, and 720p/1080p/4K FPS caps.
- **Uncontested VPU/GPU Render Priority (`PreviewHardwarePolicy`)**: Deterministically detaches and releases the Studio `MediaPlayer` + `TextureView` surface whenever rendering is active (and keeps it released while minimized until tapped), avoiding concurrent hardware decoder bottlenecks on mid-range SoCs.
- **Exact PTS Scheduling & Frame-Locked Audio Muxing**: `FrameRateScheduler` maps variable-frame-rate input timestamps directly to target 60 / 120 / 240 fps slots, while `SlowMoAudioMuxer` anchors passthrough or stretched AAC packets to `videoOriginPtsUs` / `actualVideoDurationUs` and interleaves both tracks in ascending PTS order.
- **Cooperative Cancellation & Clean Teardown**: Pressing **Cancel Render** safely stops the render thread (even mid-thermal-breather), releases the decoder before tearing down `SurfaceTexture`/`EGL14` resources, and deletes partial temporary files.

---

## Tech Stack

| Layer | Technology |
| --- | --- |
| **UI & Design** | Kotlin, Jetpack Compose, Material 3, Adaptive Two-Pane Studio & Floating Modals, `NavigationBar` / `NavigationRail`, Mouse & Keyboard Shortcuts, Edge-to-Edge Insets |
| **Typography & Lightweight Media** | Bundled WebP Cat Art & Google Fonts (`Fredoka` + `Quicksand`), Theme-Matched `PurrMoIcons` Vector Registry, Native `MediaPlayer` + `TextureView` with `PreviewHardwarePolicy`, LRU-Cached `LocalThumbnailImage` |
| **Video, Audio & Zero-Copy GPU Engine** | `MediaExtractor`, `MediaCodec` Surface-to-Surface, `SurfaceTexture` (`GL_TEXTURE_EXTERNAL_OES`), `EGL14`, `GLES30` (`#version 300 es`), `ZeroCopyGpuEngine` (On-GPU Pyramidal Lucas-Kanade Flow + Bidirectional Warp), `FrameRateScheduler`, `MultiTrackMp4Muxer`, `MultiTrackMediaRemuxer`, `SubtitleTrackConverter`, `SlowMoAudioMuxer`, `DeviceHardwareInspector` |
| **Persistence, Background & Export** | Room Database (KSP), `mediaProcessing` Foreground Service + Priority Queue, Single-Task Share/Open-With Routing, Scoped `MediaStore` (`Movies/PurrMo`), `FileProvider` Share Sheet |

---

## Automated CI/CD & Google Play Releases

This repository includes a ready-to-run GitHub Actions workflow at **`.github/workflows/ci-release.yml`** that builds, tests, lints, and keeps GitHub Releases synced with the **Google Play Early Access** distribution flow:

### 1. Automatic Build, Test & Release Notes Sync on Every Push to `main`
- Sets up **JDK 21**, **Android SDK (API 36.1)**, and **Gradle 9.3.1** in headless CI mode.
- Runs all **20 PurrMo unit test suites** plus **Android Lint (`lintDebug`)**:
  - `DenseOpticalFlowTest`
  - `ZeroCopyGpuConfigTest`
  - `RenderEngineAndThermalTest`
  - `MultiTrackAndSubtitleTest`
  - `DynamicSampleBufferReaderTest`
  - `TrimTimeWheelHelperTest`
  - `TrimPlaybackControllerTest`
  - `OutputResolutionHelperTest`
  - `RenderQueueOperationsTest`
  - `SharedVideoIntentParserTest`
  - `RenderProgressTrackerTest`
  - `ClipBenchmarkFormatterTest`
  - `MediaExportRoutingTest`
  - `FrameRateSchedulerTest`
  - `DeviceHardwareInspectorTest`
  - `StudioDesktopInputTest`
  - `PurrTooltipPlacementTest`
  - `TvSupportAndPickerTest`
  - `ClipStorageSecurityTest`
  - `OpenSourceLicensesTest`
- Verifies the full Android build and cleanly refreshes the rolling **`latest`** GitHub Release pointing Android users directly to the **2-step Google Play Early Access** opt-in (pausing public sideload `.apk` uploads by default so installs count toward Google Play's 12-tester launch milestone).

### 2. Publishing a Permanent Versioned Release
- **Option A — Push a version tag**:
  ```bash
  git tag v1.0.2
  git push origin v1.0.2
  ```
- **Option B — One-click manual release**:
  Go to **GitHub → Actions → PurrMo Android CI & Google Play Release → Run workflow**, enter a tag like `v1.0.2`, keep **Publish a public GitHub Release** checked (and leave **Also attach direct sideload APK** unchecked unless you explicitly want a direct GitHub APK asset), and click **Run workflow**.

### 3. Optional: Signed Production Release APK & Play Store AAB
When you want CI to also produce a locally signed release APK and `.aab` bundle via GitHub Actions, add these three secrets under **GitHub Repository → Settings → Secrets and variables → Actions**:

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
# Run all 20 PurrMo unit test suites
gradle :app:testDebugUnitTest \
  --tests "com.example.DenseOpticalFlowTest" \
  --tests "com.example.ZeroCopyGpuConfigTest" \
  --tests "com.example.RenderEngineAndThermalTest" \
  --tests "com.example.MultiTrackAndSubtitleTest" \
  --tests "com.example.DynamicSampleBufferReaderTest" \
  --tests "com.example.TrimTimeWheelHelperTest" \
  --tests "com.example.TrimPlaybackControllerTest" \
  --tests "com.example.OutputResolutionHelperTest" \
  --tests "com.example.RenderQueueOperationsTest" \
  --tests "com.example.SharedVideoIntentParserTest" \
  --tests "com.example.RenderProgressTrackerTest" \
  --tests "com.example.ClipBenchmarkFormatterTest" \
  --tests "com.example.MediaExportRoutingTest" \
  --tests "com.example.FrameRateSchedulerTest" \
  --tests "com.example.DeviceHardwareInspectorTest" \
  --tests "com.example.StudioDesktopInputTest" \
  --tests "com.example.PurrTooltipPlacementTest" \
  --tests "com.example.TvSupportAndPickerTest" \
  --tests "com.example.ClipStorageSecurityTest" \
  --tests "com.example.OpenSourceLicensesTest"

# Run Android Lint quality checks
gradle :app:lintDebug

# Build the lightweight installable APK
gradle :app:assembleDebug
```

The generated APK will be output at `app/build/outputs/apk/debug/app-debug.apk`.

### Testing on ChromeOS, Waydroid & Windows HPE Developer Emulator
- **ChromeOS & Waydroid:** PurrMo is 100% pure Kotlin (`x86_64` & `ARM64` native) and declares optional `android.hardware.type.pc` for native raw mouse hover, scroll-wheel, and click accuracy without touch-emulation quirks.
- **Google Play Games on PC (HPE Developer Emulator):** Google Play restricts the HPE Play Store strictly to **Games**, so non-game Apps cannot download via HPE's Play Store. To test PurrMo locally inside your Windows HPE emulator, sideload via ADB:
  ```bash
  adb connect localhost:6520
  adb install -r app/build/outputs/apk/debug/app-debug.apk
  ```

---

## Privacy, Security & Contributing

- **Privacy Policy (Google Play Ready):** [`PRIVACY.md`](PRIVACY.md) — 100% offline, zero `INTERNET` permission, zero data collection.
- **Security Policy:** [`SECURITY.md`](SECURITY.md) — Responsible disclosure and on-device security architecture.
- **Contributing Guide:** [`CONTRIBUTING.md`](CONTRIBUTING.md) — Local setup, tests, and pull request checklist.
- **Third-Party Licenses & Notices:** [`THIRD_PARTY_LICENSES.md`](THIRD_PARTY_LICENSES.md) & [`NOTICE`](NOTICE) — Complete attributions for bundled fonts (SIL OFL 1.1) and runtime libraries (Apache 2.0), also viewable inside PurrMo via the top-bar **About & Licenses** button.

### Google Play Console Launch Checklist
When publishing to Google Play Store using the signed `PurrMo-v*.aab` produced by CI:
1. Add `RELEASE_KEYSTORE_BASE64`, `STORE_PASSWORD`, and `KEY_PASSWORD` to GitHub Repository Secrets and push a version tag (`v1.0.0`).
2. Paste your repository's public `PRIVACY.md` link into **Play Console → App content → Privacy policy**, and declare **No user data collected or shared** in **Data safety**.
3. Under **Play Console → App content → Foreground service permissions**, select **Media processing (`mediaProcessing`)** and attach a short screen recording showing a user starting a PurrMo slow-motion render.

---

## License

Copyright © 2026 **Kuldeep Dilliwar**

**PurrMo** is free and open-source software licensed under the **GNU General Public License v3.0 (GPL-3.0)**. You are free to use, study, share, and modify PurrMo under the terms of the GPLv3 — and any distributed modifications or forks must also remain open source under the same license.

See [`LICENSE`](LICENSE) for the full GPL-3.0 text, and [`THIRD_PARTY_LICENSES.md`](THIRD_PARTY_LICENSES.md) / [`NOTICE`](NOTICE) for bundled font and library attributions.

---

<div align="center">
Made with strawberry milk, optical flow, and cat purrs.
</div>
