# ScrollLess

**ScrollLess** is a lightweight, **100% offline** native Android app that counts the short-form videos you watch on **Instagram Reels**, **Instagram Lite**, and **YouTube Shorts**, tracks your active scrolling time, and helps you step away with an optional **Focus Lock** powered by six cognitive mini-games — with **no internet permission**, **no accounts**, **no ads**, and **no analytics**.

> Made by **Akash Singh Rautela**

---

## Download APK

- **Latest signed release (v2.0.0, 2.08 MB):** [ScrollLess-v2.0.0.apk](https://github.com/akash-rautela/counter/raw/main/releases/ScrollLess-v2.0.0.apk)
- **Previous release (v1.0.0, 1.96 MB):** [ScrollLess-v1.0.0.apk](https://github.com/akash-rautela/counter/raw/main/releases/ScrollLess-v1.0.0.apk)
- **Browse folder:** [`releases/`](releases/)
- **Signing cert SHA-256 (`CN=Akash Rautela`):** `c435d0de2a2968f60599b7fed21dabf7a538efff3e78092087d55c3094f744e5`

> **Version note:** Source Gradle config is bumped to `versionCode = 2` / `versionName = "2.0.0"`; the currently published `ScrollLess-v2.0.0.apk` binary carries internal manifest `versionCode = 1` / `versionName = "1.0.0"` until re-signed from the fresh `2.0.0` build.
>
> **Android 13+ install note:** After sideloading, if the Accessibility toggle is greyed out, go to **Settings → Apps → ScrollLess → ⋮ → Allow restricted settings**, then enable **ScrollLess Reel Detection** in Accessibility settings.

---

## What's New in v2.0.0

- **Redesigned Light & Dark UI:** Updated surface hierarchy, accent palette, progress ring card on the dashboard, gridlined 7/30/90-day bar chart, and streamlined Settings/History/Onboarding screens.
- **Focus Lock (optional app lock):**
  - Covers **Instagram**, **Instagram Lite**, and **YouTube**, with an **Exclude YouTube from lock** setting.
  - Runs on a **4:00 AM – 4:00 AM** local cycle (separate from midnight usage history), with a configurable **10–180 minute** daily active Reels/Shorts allowance.
  - Includes a **5-minute warning**, a one-time **60-second grace period**, and a one-time **5-minute emergency access** bypass.
  - Automatically pauses background playback and brings ScrollLess's lock screen to the foreground when a locked app is opened (never force-stops target apps).
  - Requires separate explicit consent; withdrawing consent disables Focus Lock immediately.
- **Puzzle Collection v7 (6 offline unlock games):**
  - Integrated directly into the lock screen as a 2×3 games card (**+10 active minutes** per solved unlock, up to 2 unlocks per cycle).
  - Two difficulty levels only: **Low-High** (first unlock) and **High** (second unlock).
  - **Games:**
    1. **Number Hunt** — 70 numbers (`1–70`) on alternating rotating concentric rings.
    2. **Math Chain** — timed mental arithmetic chain with built-in numeric keypad and exact integer division.
    3. **Track the Dots** — multi-object tracking with ≥40dp spacing (skipped automatically if system animations are removed).
    4. **N-Back** — 2-Back / 3-Back letter matching with near-miss traps and untimed example.
    5. **Stroop Trap** — switching `INK` / `WORD` cue with fixed neutral-text buttons (deferred **Skip colour games** option in Settings).
    6. **Path Memory** — orthogonal self-avoiding path recall on 5×5 / 6×6 grids (≥48dp cell feasibility check).
  - **Fairness & cooldown rules:** Leaving before Start has no penalty. Leaving mid-game applies a flat 30s wait without raising the failure counter; interruptions (calls, crashes, reboots) add no penalty; failed attempts apply a progressive cooldown (`min(failures × 30s, 300s)`). Cancelled draws keep the same game and level with a fresh seed.
- **Room Database v4:** Non-destructive migrations (`MIGRATION_1_2`, `MIGRATION_2_3`, `MIGRATION_3_4`) preserve existing usage history.

---

## Core Features

- **Automatic short-video detection** for:
  - **Instagram Reels** (`com.instagram.android`)
  - **Instagram Lite Reels** (`com.instagram.lite`)
  - **YouTube Shorts** (`com.google.android.youtube`)
- **Non-interactive floating counter** (`TYPE_ACCESSIBILITY_OVERLAY` with `FLAG_NOT_TOUCHABLE` and `FLAG_NOT_FOCUSABLE`) that appears only while watching Reels/Shorts and hides automatically on other screens, notification shade, and Quick Settings.
- **Confirmed counting rules:** 2-second dwell requirement to ignore fast flicks; ignores loops/replays and backward swipes where detectable; optional daily limit indicator.
- **Event-driven time tracking:** Tracks **active scrolling time** (configurable 15–180s inactivity threshold) and **session time**, splitting cleanly across local midnight with zero polling loops.
- **90-day local history & charts:** 7-, 30-, and 90-day views with custom Canvas bar charts, daily averages, totals, highest day, and week-over-week comparison.
- **Reality Checks (optional):** Quiet, offline milestone reminders at Reel count and active-time milestones (25-minute cooldown, silent visual notification, non-repeating reflective prompts), toggled directly on the dashboard.
- **Full user control:** Light/Dark/System themes, overlay position presets, Exclude YouTube from lock, Skip colour games (next 4 AM reset), clear history, privacy disclosure, withdraw consent, and Terms and Conditions link.

---

## Privacy First

- **100% offline:** `android.permission.INTERNET` is **not** declared anywhere (verified in the merged release manifest).
- **No third-party SDKs:** No Firebase, cloud databases, analytics, crash reporters, or advertising SDKs.
- **Zero content saved:** Never captures or stores screenshots, recordings, usernames, captions, messages, or video content. Any deduplication fingerprint stays strictly in memory and is discarded when leaving Reels/Shorts.
- **No cloud backup:** `android:allowBackup="false"` with explicit Android 12+ data extraction rules excludes all stats and settings from cloud backups and device transfers.
- **Event-scoped monitoring:** When Instagram, Instagram Lite, or YouTube is not in the foreground, the Accessibility Service listens only to window-state changes and ignores everything except the package name.

Read the full [Privacy Policy](PRIVACY_POLICY.md) and [Terms and Conditions](TERMS_AND_CONDITIONS.md).

---

## Permissions & Platform Notes

- **Accessibility Service (`BIND_ACCESSIBILITY_SERVICE`)** — required to detect Reels/Shorts, count transitions, and display the optional Focus Lock screen.
  - Declared with `isAccessibilityTool="false"` and `canPerformGestures="false"`.
- **Notifications (`POST_NOTIFICATIONS`)** — optional on Android 13+ for silent Reality Check milestone pop-ups. Tracking works identically if denied.
- **Not requested:** Internet, Usage Access, Display over other apps (`SYSTEM_ALERT_WINDOW`), phone state (`READ_PHONE_STATE`), storage, camera, microphone, or contacts.

**Platform notes:**
- **Android 13+ sideloaded APKs:** If the Accessibility toggle is greyed out, go to **Settings → Apps → ScrollLess → ⋮ → Allow restricted settings**, then return to Accessibility settings. (Google Play installs do not require this step.)
- **Android 17 Advanced Protection Mode:** Android restricts `AccessibilityService` to disability tools (`isAccessibilityTool="true"`) while Advanced Protection Mode is enabled. ScrollLess cannot run while that mode is active.

---

## Tech Stack

| Component | Technology |
|---|---|
| Language | Kotlin |
| UI | Native Android Views (XML + ViewBinding) |
| Local DB | Room / SQLite (schema v4) |
| Preferences & Recovery | Jetpack DataStore |
| Detection | `AccessibilityService` |
| Floating Counter & Shield | `WindowManager` (`TYPE_ACCESSIBILITY_OVERLAY`) |
| Charts & Mini-Games | Custom Android `View` (Canvas) |
| Min / Target / Compile SDK | `minSdk 26` (Android 8.0) / `compileSdk 36` / `targetSdk 36` |
| Release Optimization | R8 shrinking + resource shrinking |

---

## Building & Signing from Source

### Prerequisites
- JDK 17+
- Android Studio (with Android SDK 36)

### Commands
```bash
# Run unit tests (81 tests)
./gradlew testDebugUnitTest

# Build debug APK (includes debug-only redacted hierarchy inspector & test helpers)
./gradlew assembleDebug

# Build minified release APK (inspector and debug helpers excluded)
./gradlew assembleRelease
```

On Windows PowerShell, use `.\gradlew.bat` instead of `./gradlew`.

To sign the release APK with your existing keystore (keep the keystore **outside** git):
```powershell
& "$env:LOCALAPPDATA\Android\Sdk\build-tools\36.1.0\apksigner.bat" sign `
  --ks "C:\path\to\your-release.jks" `
  --out releases\ScrollLess-v2.0.0.apk `
  app\build\outputs\apk\release\app-release-unsigned.apk
```

> **Signing note:** Release signing keys (`*.jks`, `*.keystore`, `key.properties`, `*.idsig`) and unsigned APKs are gitignored and must never be committed.

---

## Publishing Documents

- [Privacy Policy](PRIVACY_POLICY.md)
- [Terms and Conditions](TERMS_AND_CONDITIONS.md)
- [Google Play Store Listing & Compliance Kit](docs/PLAY_STORE_LISTING.md)

---

## Disclaimer

ScrollLess is an independent project made by **Akash Singh Rautela**. It is **not affiliated with, endorsed by, or sponsored by Meta Platforms, Inc. (Instagram / Instagram Lite) or Google LLC (YouTube)**. Because third-party apps can update their layouts at any time, short-video detection may occasionally require an app update to stay accurate.
