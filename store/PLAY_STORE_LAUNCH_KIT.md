# PurrMo — Google Play Store Launch Kit

Everything below is audited against Google Play Developer Program policies (Metadata, Permissions Minimization, Data Safety, and Android 15+ Foreground Services) and ready to copy and paste into Google Play Console.

---

## 1. Before You Click "Continue" (Step 1: General Information)

Update the fields shown in your Publish panel to match these exact values:

- **App name:** `PurrMo` *(6 / 30 characters — replace `FlowMotion AI` before continuing)*
- **Package name:** `com.aistudio.purrmo.ktnpqr` *(permanent once uploaded)*
- **Release name:** `1.0.6` *(matches `versionName = "1.0.6"`, `versionCode = 7`)*
- **Default language:** English (United States) — `en-US`
- **App or game:** App
- **Pricing:** Free *(set in Play Console Pricing & Distribution — do not put the word "Free" in the app title)*
- **Category:** Video Players & Editors

---

## 2. Store Listing Copy (Policy-Compliant)

### App Name (6 / 30 chars)
```text
PurrMo
```

### Short Description (74 / 80 chars)
```text
Optical-flow slow motion and high-FPS video studio running 100% on-device.
```

### Full Description (Copy & Paste)
```text
PurrMo is an offline, on-device slow-motion and high-FPS video studio for Android. Powered by pure-Kotlin dense optical flow and OpenGL ES 3.0 bidirectional pixel warping, PurrMo synthesizes smooth intermediate frames between beats without cloud uploads, accounts, or watermarks.

KEY FEATURES
• Slow Motion & High-FPS Boost: Create 0.5x, 0.25x, or 0.125x slow-motion edits, or boost normal 1x playback to 60 fps, 120 fps, 240 fps, or any custom rate from 15 to 240 fps (including one-tap Match Screen Hz).
• Dual Optical-Flow Render Engines: Switch anytime between Hybrid (CPU + GPU) for cool, cohesive motion or Zero-Copy (GPU) for end-to-end on-GPU SurfaceTexture processing with Smart Thermal or Uncapped pacing.
• Purr-cise Time Wheel & Trim Filmstrip: Trim highlights with 50ms precision using live Start and End frame previews, quick clip-length chips, and instant looped playback.
• Multi-Audio & Soft Subtitle Preservation: Keep all embedded audio tracks with language labels and smooth slow-mo audio time-stretching, plus toggleable MP4 soft subtitles converted cleanly from embedded text tracks.
• Built-in Render Queue & Benchmarks: Queue multiple clips with priority reordering, run renders in the background with live ETA notifications, and inspect each clip's average processing speed (fps), render time, and frame count in My PurrMo Clips.
• Phone, Tablet, Android TV & Desktop Ready: Adapts automatically into a side-by-side two-pane studio on tablets, Android TV, Google TV, ChromeOS, and desktop windows with full TV remote D-pad navigation, keyboard shortcuts, and mouse-wheel controls.
• Privacy-First Offline Architecture: Uses Android's zero-permission Photo Picker (with smart TV document-picker fallback) for video selection and requests no internet permission, analytics, or tracking SDKs. Everything renders locally on your device.
```

### Release Notes / What's New (`1.0.6` — 369 / 500 chars)
```text
PurrMo 1.0.6 — Zero-Bloat Fullscreen Video Player:
• New fullscreen player directly in Studio and My PurrMo Clips (watch results instantly without saving first!)
• Auto-hiding scrub bar, double-tap ±5s/±10s seek, pinch-to-zoom (1×–4×) & Fit/Fill toggle
• Vertical brightness/volume swipes, speed (0.25×–2×), audio & subtitle picker, rotate toggle & TV/keyboard shortcuts
```

### Previous Release Notes (`1.0.5`)
```text
PurrMo 1.0.5 — Zero-Copy Large-Video Streaming & Storage Fix:
• Fixed app storage growing when importing large 2 GB+ videos repeatedly — clips now stream directly with 0 bytes copied
• Automatic temp cache cleanup on launch, clip switch, and render completion
• New Storage & Temp Cache meter + Clear Temp Cache button in About
```

### Previous Release Notes (`1.0.4`)
```text
PurrMo 1.0.4 — Silky Card-by-Card Android TV Popup Scrolling:
• Fixed bouncing scroll loop inside About & Licenses and Hardware Specs popups on Android TV remotes
• D-pad ▲/▼ now steps cleanly card-by-card from top to bottom with smooth header reveal
• Expanded full license texts stay smoothly scrollable
```

### Previous Release Notes (`1.0.3`)
```text
PurrMo 1.0.3 — Full Android TV Remote Navigation & Popup Scrolling:
• Fixed Saved Clip Player so TV remotes smoothly navigate Close, Play/Pause, Save, Share, Rename & Delete
• Smooth D-pad ▲/▼ scrolling inside Hardware Specs & expanded Open-Source Licenses
• Modal focus trapping prevents remote focus from leaking behind popups
• High-contrast focus rings across all Studio controls
```

### Previous Release Notes (`1.0.2`)
```text
PurrMo 1.0.2 — Android TV, Mouse & Multi-Phone Polish:
• Added Android TV & Google TV support with D-pad navigation, TV remote media keys, custom TV banner & smart file-picker fallback
• Zero-flicker mouse/Waydroid tooltips that never block clicks
• Pinned player badges cleanly to top corners & fixed dark-mode back arrow contrast
• Added zero-permission Save As picker on Android 7–9
```

### Previous Release Notes (`1.0.1`)
```text
PurrMo 1.0.1 — Android 15 & 16 Edge-to-Edge Polish:
• Synced status bar & navigation bar icon contrast live when toggling Strawberry Milk Light and Velvet Berry Dark modes
• Seamless 3-button navigation bar blending matching PurrMo's bottom bar
• Full edge-to-edge dimmed backdrops on Render Progress & Clip Player modals
• Smoother keyboard resizing for Custom FPS & Clip Rename
```

### Initial Release Notes (`1.0.0`)
```text
Initial launch of PurrMo 1.0.0:
• On-device dense optical-flow slow motion (0.5x, 0.25x, 0.125x) and high-FPS boost up to 240 fps + Custom FPS
• Dual Hybrid (CPU+GPU) and Zero-Copy (GPU) render engines with hardware FPS inspector
• Purr-cise Time Wheel with live Start/End frame previews
• Multi-audio & soft subtitle preservation, render queue, and clip benchmark stats
```

---

## 3. Ready-to-Upload Play Store Graphics

Both graphics are saved in `store/` (outside Android app resources so your APK/AAB stays ~9.6 MB):

| Play Console Slot | File Path | Exact Dimensions | Format |
| :--- | :--- | :--- | :--- |
| **App Icon** | `store/play_icon_512x512.png` | `512 × 512 px` | 24-bit PNG (full bleed) |
| **Feature Graphic** | `store/play_feature_graphic_1024x500.png` | `1024 × 500 px` | 24-bit PNG |
| **Android TV Banner** | `store/play_tv_banner_1280x720.png` | `1280 × 720 px` | 24-bit PNG (16:9 TV Store slot) |

### Screenshots Checklist (Upload 4–6 Screenshots)
Take clean screenshots directly from PurrMo on your phone and/or Waydroid (16:9 or 9:16):
1. **Studio Editor** showing a loaded clip, Trim Highlight filmstrip, and Speed/FPS controls.
2. **Purr-cise Time Wheel** open with live Start & End frame previews.
3. **Render Complete / Your Phone's Purr Engine** showing hardware acceleration and speed stats.
4. **My PurrMo Clips** showing clip cards with render speed/time/frame chips and the side-by-side Clip Preview popup.
5. **Velvet Berry Dark Mode** in wide tablet/landscape two-pane view (great for the Tablet / Chromebook screenshot slots!).

---

## 4. Play Console Policy & Compliance Answers

### Privacy Policy URL
First push the updated `PRIVACY.md` to your GitHub `main` branch, then paste this URL into Play Console → **App content → Privacy policy**:
```text
https://github.com/Kuldeep-Dilliwar/PurrMo/blob/main/PRIVACY.md
```

### Data Safety Form
- **Does your app collect or share any of the required user data types?** → **No**
- **Why this passes immediately:** PurrMo does not declare `INTERNET`, `AD_ID`, or any storage permissions (`READ_MEDIA_VIDEO` / `READ_EXTERNAL_STORAGE`), and includes zero analytics or ad SDKs.

### Foreground Service Permissions (`FOREGROUND_SERVICE_MEDIA_PROCESSING`)
Play Console will ask why PurrMo declares `FOREGROUND_SERVICE_MEDIA_PROCESSING` (`android:foregroundServiceType="mediaProcessing|shortService"`).

- **Use case selection:** Media transcoding / video rendering & editing initiated by the user.
- **Copy-paste description for reviewers:**
  > PurrMo uses a `mediaProcessing` foreground service strictly while actively rendering a user-initiated slow-motion or high-FPS video export on-device via MediaCodec and OpenGL ES 3.0. Rendering can take several seconds to a few minutes depending on clip length and resolution, and a persistent progress notification keeps the user informed with live percentage, elapsed time, and an immediate Cancel action until export finishes.
- **Demo video for Play Console (15–20 seconds):** Record your screen opening PurrMo → tapping **Try Sample Cat Clip** → tapping **Create PurrMo** → pulling down the Android notification shade to show the live PurrMo rendering progress notification → waiting a few seconds until the finished clip notification appears.

### Other App Content Forms (Quick Checklist)
- **App access:** All functionality is available without special access (no login required).
- **Ads:** No, my app does not contain ads.
- **Content rating (IARC):** Utility / Video Editor → No violence, no user-generated social network, no sharing of personal data → rated **Everyone / PEGI 3**.
- **Target audience:** **13–15, 16–17, and 18 and over** *(selecting 13+ avoids extra Families Program review overhead while remaining safe for general audiences)*.
- **News / COVID / Government / Financial / Health apps:** Select **No** to all.

---

## 5. Closed Testing Tip (Personal Play Console Accounts)

If your Play Console developer account was created after November 2023, Google Play requires **12 opted-in testers for 14 continuous days** in Closed Testing before unlocking Production. Here's a ready-to-post invite with your live links:

> **PurrMo is heading to Google Play (1.78 MB)!** Google requires 12 closed testers for 14 days before public Play Store launch, so if you'd like automatic Play Store updates instead of sideloading APKs, join our quick 2-step closed test:
> 1. Join the Google Group: https://groups.google.com/g/purrmo-testers
> 2. Opt in & install on Google Play: https://play.google.com/apps/testing/com.aistudio.purrmo.ktnpqr
> Just keep it installed on your phone for 14 days — thank you so much!

---

## 6. Android TV & Google TV Opt-In Checklist (Play Console)

PurrMo `1.0.6` already includes everything Google Play checks inside the `.aab` (`LEANBACK_LAUNCHER`, optional `android.software.leanback`, optional `touchscreen`, multi-density `android:banner`, 100% pure-Kotlin 64-bit / 16 KB page-size compatibility, TV overscan margins, visible D-pad focus rings across every screen & modal, silky card-by-card TV popup scrolling, zero-copy large-video streaming, full-screen video player, TV remote media keys, and crash-proof video picker fallback).

To unlock installs on your **Android TV / Google TV** from the Play Store website and TV Play Store:
1. **Upload the `1.0.6` AAB** to your release track in Google Play Console.
2. **Update Store Listing → Main store listing:**
   - Ensure the **Full Description** above (which mentions **Android TV**) is saved.
   - Upload **`store/play_tv_banner_1280x720.png`** in the **Android TV banner** slot.
   - Upload at least **1 landscape 16:9 screenshot** (e.g., from Waydroid or your TV) in the **Android TV screenshots** slot.
3. **Opt into the Android TV Form Factor:**
   - Go to **Test and release → Setup → Advanced settings → Form factors** tab.
   - Click **+ Add form factor** (or **Add release type**) → select **Android TV**.
   - Accept the Android TV review policy and publish the TV release track (using the exact same `1.0.6` AAB from your App bundle explorer).
4. **Wait for Google Play's Android TV review:** Once approved, the Play Store website (`play.google.com`) will show your TV as compatible so you can click **Install on more devices → your TV** directly!

---

## 7. ChromeOS & Windows HPE Developer Emulator Notes

- **ChromeOS (Chromebooks):** PurrMo is 100% pure Kotlin (native `x86_64` & `ARM64` with zero native `.so` restrictions) and declares optional `android.hardware.type.pc` + `android.hardware.touchscreen` so Chromebook users get native raw mouse hover, scroll-wheel controls, and Play Store installs automatically.
- **Google Play Games on PC (HPE Emulator on Windows):** Google Play's HPE store catalog is strictly **Games-only** (Play Console blocks non-game Apps like *Video Players & Editors* from downloading through the HPE Play Store). If you want to test PurrMo inside your Windows HPE Developer Emulator directly, sideload your built APK via ADB:
  ```bash
  adb connect localhost:6520
  adb install -r app/build/outputs/apk/debug/app-debug.apk
  ```
  *(Inside HPE, PurrMo automatically receives native mouse input via `android.hardware.type.pc` and uses **Try Sample Cat Clip** if HPE has no local video picker installed.)*


