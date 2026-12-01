# Security Policy

## Supported Versions

PurrMo is maintained as a rolling open-source Android project. Security fixes are applied to the latest `main` branch and published in the newest tagged release (`v*`) and Google Play release.

| Version | Supported |
| --- | --- |
| Latest release (`v1.x` / `main`) | Yes |
| Older snapshots | Please upgrade to the latest release |

---

## PurrMo's Security & Privacy Model

PurrMo is engineered with a minimal attack surface:

- **Zero Network Permissions:** PurrMo does not request `INTERNET` or `ACCESS_NETWORK_STATE`, eliminating remote data exfiltration and network-borne attack vectors.
- **Scoped Media & File Sharing:** Media imports use Android's zero-permission Photo Picker (`PickVisualMedia`), exports use scoped `MediaStore`, and sharing uses a strictly confined `FileProvider` limited to PurrMo's rendered clips directory.
- **Path & Intent Isolation:** External `ACTION_SEND` / `ACTION_VIEW` intents are validated by action, MIME type, URI scheme, and private-directory exclusion checks; clip deletion enforces canonical directory confinement.
- **On-Device Backup Protection:** Rendered videos, thumbnails, and the local Room database are excluded from Android cloud backups and device transfers.
- **Immutable Notification Intents:** All notification `PendingIntent` instances use `FLAG_IMMUTABLE` with single-task activity routing.

---

## Reporting a Vulnerability

If you discover a security issue in PurrMo (such as an intent-handling flaw, file-path issue, media parser crash with security impact, or release pipeline vulnerability), please report it responsibly:

1. **Do not open a public GitHub Issue** with exploit details before a fix is available.
2. Use **GitHub Security Advisories** (**Security → Advisories → Report a vulnerability**) on this repository so the maintainer can investigate privately.
3. Include:
   - Affected PurrMo version / commit SHA
   - Android version and device model
   - Clear reproduction steps or a minimal proof of concept
   - Expected vs. actual behavior

We aim to acknowledge reports within **5 business days**, investigate promptly, and publish a patched release with credit to the reporter (if desired).
