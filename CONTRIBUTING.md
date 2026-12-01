# Contributing to PurrMo

Thank you for wanting to help make **PurrMo** even smoother, cuter, and more reliable! Contributions of all kinds — bug reports, device compatibility feedback, performance improvements, UI polish, and pull requests — are warmly welcomed.

---

## Development Setup

- **JDK:** 21 (Temurin recommended)
- **Android SDK:** `compileSdk 36.1`, `targetSdk 36`, `minSdk 24`
- **Gradle:** 9.3.1 (use `gradle`, matching CI)
- **Language & UI:** Kotlin + Jetpack Compose + Material 3

---

## Running Tests & Quality Checks

Before opening a pull request, please make sure all unit tests, Android Lint, and APK compilation pass cleanly:

```bash
# Run all 8 PurrMo unit test suites
gradle :app:testDebugUnitTest \
  --tests "com.example.DenseOpticalFlowTest" \
  --tests "com.example.OutputResolutionHelperTest" \
  --tests "com.example.RenderQueueOperationsTest" \
  --tests "com.example.SharedVideoIntentParserTest" \
  --tests "com.example.RenderProgressTrackerTest" \
  --tests "com.example.FrameRateSchedulerTest" \
  --tests "com.example.DeviceHardwareInspectorTest" \
  --tests "com.example.ClipStorageSecurityTest"

# Run Android Lint
gradle :app:lintDebug

# Build the debug APK
gradle :app:assembleDebug
```

---

## Guidelines & Code Style

- **Keep PurrMo 100% Offline & Privacy-First:** Do not add `INTERNET`, analytics, trackers, or broad legacy storage permissions (`READ_EXTERNAL_STORAGE`, `READ_MEDIA_VIDEO`).
- **Preserve Play Policy & Device Safety:** Maintain zero-permission Photo Picker imports, scoped `MediaStore` exports, `mediaProcessing|shortService` Foreground Service compliance, and hardware-guarded `MediaCodec` resolution/FPS selection.
- **Design System:** Follow PurrMo's Strawberry Milk (Light) & Velvet Berry (Dark) Material 3 theme tokens (`MaterialTheme.colorScheme`), `Fredoka` / `Quicksand` typography, 48dp minimum touch targets, and meaningful `contentDescription` / `testTag` attributes.
- **Focused PRs:** Keep pull requests focused on one clear bug fix or feature, and add unit tests for new engine, queue, or validation logic.

---

## Licensing

By contributing to PurrMo, you agree that your contributions will be licensed under the **GNU General Public License v3.0 (GPL-3.0)** (see [`LICENSE`](LICENSE)).
