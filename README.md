# ScrollLess

**ScrollLess** is a lightweight, **100% offline** native Android app that counts the short-form videos you watch on **Instagram Reels**, **Instagram Lite**, and **YouTube Shorts**, and tracks your active scrolling time — with **no internet permission**, **no accounts**, **no ads**, and **no analytics**.

> Made by **Akash Singh Rautela**

---

## Download APK

- **Latest signed release (v1.0.0, 1.96 MB):** [ScrollLess-v1.0.0.apk](https://github.com/akash-rautela/counter/raw/main/releases/ScrollLess-v1.0.0.apk)
- **Browse folder:** [`releases/`](releases/)
- **SHA-256 (signing cert):** `c435d0de2a2968f60599b7fed21dabf7a538efff3e78092087d55c3094f744e5`

> **Android 13+ install note:** After sideloading, if the Accessibility toggle is greyed out, go to **Settings → Apps → ScrollLess → ⋮ → Allow restricted settings**, then enable **ScrollLess Reel Detection** in Accessibility settings.

---

## Features

- **Automatic short-video detection** for:
  - **Instagram Reels** (`com.instagram.android`)
  - **Instagram Lite Reels** (`com.instagram.lite`)
  - **YouTube Shorts** (`com.google.android.youtube`)
- **Non-interactive floating counter** (`TYPE_ACCESSIBILITY_OVERLAY` with `FLAG_NOT_TOUCHABLE` and `FLAG_NOT_FOCUSABLE`) that appears only while watching Reels/Shorts and hides automatically on other screens, notification shade, and Quick Settings.
- **Confirmed counting rules**:
  - 2-second dwell requirement to ignore fast flicks.
  - Ignores loops/replays and backward swipes where detectable.
  - Optional daily limit indicator (color change + label — never blocks or closes apps).
- **Accurate event-driven time tracking**:
  - Tracks **active scrolling time** (with configurable 15–180s inactivity threshold) and **session time**.
  - Splits sessions cleanly across local midnight.
  - Zero polling loops or background heartbeats.
- **90-day local history & charts**:
  - 7-, 30-, and 90-day views with custom Canvas bar charts.
  - Daily averages, totals, highest day, and 7-day vs. prior 7-day comparison.
- **Reality Checks (optional pop-up & counter reminders)**:
  - Quiet, offline milestone reminders at Reel count and active-time milestones (25-minute cooldown, silent visual heads-up notification, non-repeating random reflective prompts).
  - Toggle directly on the Home dashboard.
- **Themes**: Light, Dark, and Follow System.
- **Full user control**: Enable/disable tracking, overlay position presets, clear history, view privacy disclosure, withdraw consent, and link to Terms and Conditions.

---

## Privacy First

- **100% offline:** `android.permission.INTERNET` is **not** declared anywhere (verified in the merged release manifest).
- **No third-party SDKs:** No Firebase, cloud databases, analytics, crash reporters, or advertising SDKs.
- **Zero content saved:** Never captures or stores screenshots, recordings, usernames, captions, messages, or video content. Any comparison value or metadata length used for deduplication stays strictly in memory and is discarded when leaving Reels/Shorts.
- **No cloud backup:** `android:allowBackup="false"` with explicit Android 12+ data extraction rules excludes all stats and settings from cloud backups and device transfers.
- **Event-scoped monitoring:** When Instagram, Instagram Lite, or YouTube is not in the foreground, the Accessibility Service listens only to window-state changes and ignores everything except the package name.

Read the full [Privacy Policy](PRIVACY_POLICY.md) and [Terms and Conditions](TERMS_AND_CONDITIONS.md).

---

## Permissions & Platform Notes

- **Accessibility Service (`BIND_ACCESSIBILITY_SERVICE`)** — required to detect when Reels/Shorts is open and count transitions.
  - Declared with `isAccessibilityTool="false"` and `canPerformGestures="false"`.
- **Notifications (`POST_NOTIFICATIONS`)** — optional on Android 13+ for silent Reality Check milestone pop-ups. Tracking works identically if denied.
- **Not requested:** Internet, Usage Access, Display over other apps, storage, camera, microphone, or contacts.

**Platform notes:**
- **Android 13+ sideloaded APKs:** If the Accessibility toggle is greyed out, go to **Settings → Apps → ScrollLess → ⋮ → Allow restricted settings**, then return to Accessibility settings. (Google Play installs do not require this step.)
- **Android 17 Advanced Protection Mode:** Android restricts `AccessibilityService` to disability tools (`isAccessibilityTool="true"`) while Advanced Protection Mode is enabled. ScrollLess cannot run while that mode is active.

---

## Tech Stack

| Component | Technology |
|---|---|
| Language | Kotlin |
| UI | Native Android Views (XML + ViewBinding) |
| Local DB | Room / SQLite |
| Preferences & Recovery | Jetpack DataStore |
| Detection | `AccessibilityService` |
| Floating Counter | `WindowManager` (`TYPE_ACCESSIBILITY_OVERLAY`) |
| Charts | Custom Android `View` (Canvas) |
| Min / Target / Compile SDK | `minSdk 26` (Android 8.0) / `compileSdk 36` / `targetSdk 36` |
| Release Optimization | R8 shrinking + resource shrinking |

---

## Building from Source

### Prerequisites
- JDK 17+
- Android Studio (with Android SDK 36)

### Commands
```bash
# Run unit tests
./gradlew testDebugUnitTest

# Build debug APK (includes debug-only redacted hierarchy inspector)
./gradlew assembleDebug

# Build minified release APK (inspector excluded)
./gradlew assembleRelease
```

On Windows PowerShell, use `.\gradlew.bat` instead of `./gradlew`.

> **Signing note:** Release signing keys (`*.jks`, `*.keystore`, `key.properties`) are gitignored and must never be committed.

---

## Publishing Documents

- [Privacy Policy](PRIVACY_POLICY.md)
- [Terms and Conditions](TERMS_AND_CONDITIONS.md)
- [Google Play Store Listing & Compliance Kit](docs/PLAY_STORE_LISTING.md)

---

## Disclaimer

ScrollLess is an independent project made by **Akash Singh Rautela**. It is **not affiliated with, endorsed by, or sponsored by Meta Platforms, Inc. (Instagram / Instagram Lite) or Google LLC (YouTube)**. Because third-party apps can update their layouts at any time, short-video detection may occasionally require an app update to stay accurate.
