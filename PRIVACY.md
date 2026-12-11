# Privacy Policy for PurrMo

**Effective Date:** December 11, 2026  
**Developer:** Kuldeep Dilliwar  
**App Name:** PurrMo  
**App Package ID:** `com.aistudio.purrmo.ktnpqr`  
**Contact Email:** kuldeepdilliwar@gmail.com

PurrMo ("the App") is a 100% offline, on-device slow-motion and high-FPS video studio for Android. Protecting your privacy is built into the core architecture of PurrMo: **the App does not even request the Android `INTERNET` permission.**

---

## 1. Information We Collect

**None.** PurrMo does **not** collect, store, transmit, sell, or share any personal data, usage analytics, crash telemetry, advertising identifiers, location data, or user videos with the developer or any third party.

- **No accounts or logins:** PurrMo requires no registration, email address, or profile.
- **No analytics or tracking SDKs:** PurrMo includes zero advertising frameworks, analytics SDKs, or third-party tracking libraries.
- **No internet access:** PurrMo does not connect to remote servers. All optical-flow computation, OpenGL ES 3.0 pixel warping, video encoding, audio time-stretching, and subtitle processing happen strictly on your Android device.

---

## 2. How PurrMo Accesses Your Media & Device Features

PurrMo follows Android's least-privilege, privacy-first design:

- **Picking Videos (Android Photo Picker):** PurrMo uses Android's built-in Photo Picker (`PickVisualMedia`) and standard Share / Open With intents so the App can only access the exact video clip you explicitly choose. PurrMo never requests broad storage permissions such as `READ_EXTERNAL_STORAGE` or `READ_MEDIA_VIDEO`.
- **On-Device Clip Storage:** Rendered clips, thumbnails, and local clip metadata (including render duration, frame count, and average processing speed) are saved privately inside PurrMo's app-internal storage (`My Clips`), and are explicitly excluded from cloud Auto Backup so your videos stay strictly on your device.
- **Saving to Gallery & Sharing:** When you tap **Save to Gallery**, PurrMo exports a copy to `Movies/PurrMo` via Android's scoped `MediaStore` API. When you tap **Share**, PurrMo hands off a temporary, read-only `FileProvider` URI exclusively to the app you choose in the Android Share Sheet.
- **Notifications & Background Processing:** If you grant the optional `POST_NOTIFICATIONS` permission on Android 13+, PurrMo uses local-only notifications and an on-device `mediaProcessing` Foreground Service to display live render progress and alert you when a clip finishes. No push notification servers are used.
- **Local App Preferences:** PurrMo stores only your local UI and studio settings (Strawberry Milk light mode vs. Velvet Berry dark mode, chosen render engine mode, GPU thermal mode, and custom target FPS) locally on-device in `SharedPreferences`.

---

## 3. Data Retention & Deletion

Because all clips, render telemetry, and preferences exist solely on your device, you have complete control at all times:

- Delete any rendered clip directly inside **My Clips** (which removes both its local Room database record and rendered video/thumbnail files).
- Uninstall PurrMo or clear App Storage in Android Settings to permanently remove all app-internal clips, temporary cache files, and preferences. (Copies you explicitly exported to `Movies/PurrMo` in your system Gallery remain under your control in your device's Gallery app.)

---

## 4. Children's Privacy

PurrMo does not knowingly collect any personal information from anyone, including children under the age of 13 (or the applicable age of digital consent in your jurisdiction), because the App collects no data whatsoever and operates completely offline.

---

## 5. Changes to This Privacy Policy

If PurrMo ever introduces an optional feature that changes how data is handled, this Privacy Policy will be updated prior to release with a revised effective date.

---

## 6. Contact

If you have questions or concerns about this Privacy Policy or PurrMo's privacy practices, please contact the developer:

- **Developer:** Kuldeep Dilliwar
- **Email:** kuldeepdilliwar@gmail.com
- **Repository:** https://github.com/Kuldeep-Dilliwar/PurrMo
