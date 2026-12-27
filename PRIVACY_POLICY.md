# Privacy Policy for ScrollLess

**Last updated:** December 28, 2026  
**Developer:** ASR  
**Package name:** `com.scrollless`  
**Repository:** [https://github.com/akash-rautela/counter](https://github.com/akash-rautela/counter)

ScrollLess is built to be **100% offline** and privacy-first. This policy explains plainly what ScrollLess accesses, what it stores on your device, and what it never collects.

---

## 1. No Internet Access & No Data Collection

- ScrollLess **does not declare the `INTERNET` permission**. It cannot send, upload, sync, or transmit any data over a network.
- ScrollLess has **no user accounts, no servers, no analytics, no advertising SDKs, no crash-reporting SDKs, and no tracking libraries**.
- **No personal data is collected, sold, rented, or shared** with anyone — including the developer.

---

## 2. How ScrollLess Uses the Accessibility Service Permission

Android's Accessibility Service permission technically allows an app to view screen structure and events. ScrollLess declares `isAccessibilityTool="false"` and `canPerformGestures="false"` and uses this permission **solely** for its core user-facing features:

1. Detecting whether **Instagram** (`com.instagram.android`), **Instagram Lite** (`com.instagram.lite`), or **YouTube** (`com.google.android.youtube`) is currently in the foreground.
2. Outside those three apps, listening only to window-state changes and discarding everything except the foreground package name.
3. Inside a supported app, inspecting **minimal structural view hierarchy metadata** (view IDs, class names, screen bounds, scroll indices, and integer metadata lengths) strictly to detect Reels or Shorts and transitions to new videos.
4. Displaying a small, non-interactive floating counter overlay (`TYPE_ACCESSIBILITY_OVERLAY`) solely while Reels or Shorts are visible.
5. **Only if you explicitly enable optional Focus Lock:** restricting access to Instagram, Instagram Lite, and YouTube (YouTube can be excluded in Settings) after your chosen daily active Reels/Shorts allowance is exhausted by pausing playback and displaying ScrollLess's own lock screen (with a Home safety fallback if an overlay cannot attach). ScrollLess **never** force-stops target apps.

ScrollLess **never**:
- Reads, records, logs, or saves screenshots or screen recordings.
- Saves usernames, captions, comments, direct messages, passwords, payment details, or video content.
- Performs automated taps, gestures, or clicks on your behalf.

Any temporary comparison key or numeric metadata length used in memory to prevent double-counting stays **only in RAM** and is discarded when you exit Reels/Shorts.

*Debug builds (development only, never distributed on Google Play) include an optional user-triggered hierarchy inspector that replaces all text and descriptions with `[REDACTED_* len=N]` placeholders before writing anything locally.*

---

## 3. Optional Notification Permission

On Android 13 and higher, ScrollLess may ask for the optional `POST_NOTIFICATIONS` permission to display **Reality Check** reminders (silent visual pop-up notifications at Reel-count and active-time milestones).

- Notifications are generated **100% locally** on your device.
- Each new milestone notification replaces the previous one immediately (no cooldown timer).
- No Instagram or YouTube usernames, captions, or video content ever appear in notifications.
- Denying notifications does **not** affect Reel/Short counting, time tracking, or Focus Lock.

---

## 4. What Data Is Stored Locally

All data stored by ScrollLess remains strictly on your device inside app-private storage:

- **Daily statistics (`daily_stats` in Room / SQLite):** calendar date (`yyyy-MM-dd`), total Reels/Shorts count, active scrolling duration, session duration, and session count for up to the most recent **90 calendar days**. Older entries are automatically deleted.
- **Focus Lock & puzzle state (`focus_state` in Room / SQLite):** separate from usage history so clearing history never resets Focus Lock. Stores consent version/timestamp, allowance, 4:00 AM cycle progress, unlock/cooldown state, saved game/difficulty (no personal data), fresh random seed metadata, and the deferred **Skip colour games** preference.
- **Preferences & recovery state (Jetpack DataStore):** tracking toggle, overlay toggle and position preset, daily limit, inactivity threshold, theme choice (System / Light / Dark / Custom primary, secondary, and tertiary colours), consent status, Reality Check toggle/state, YouTube exclusion toggle, Bones pose/visit counters, puzzle speech-bubble rotation indices, and session recovery checkpoints.

ScrollLess **does not store individual video histories**, and the **Bones** mascot is drawn purely locally with Android Canvas (no telemetry, remote assets, or network calls).

---

## 5. Backups & Device Transfers

ScrollLess sets `android:allowBackup="false"` and provides Android 12+ data extraction rules to exclude all app databases and preferences from Google Cloud Backup and device-to-device transfers.

---

## 6. External Links

The Settings screen contains a **Terms and Conditions** button that opens the Terms and Conditions page on GitHub in your device's **external web browser**. ScrollLess itself makes no network requests and does not load web pages inside the app. Your browser and GitHub's own privacy policies apply when you choose to visit that link.

---

## 7. Your Controls & Data Deletion

Inside ScrollLess you can at any time:
- Turn tracking **off** in Settings (if Focus Lock is active, scheduled off at next 4:00 AM reset, or stop immediately by withdrawing Focus Lock consent).
- Turn Focus Lock **off** or **Withdraw Focus Lock consent** in Settings (withdrawing consent disables Focus Lock and unlocks apps immediately).
- Exclude YouTube from Focus Lock or enable **Skip colour games** (applies from next 4:00 AM reset).
- Turn Reality Checks **off** on the Home dashboard.
- **Clear history** in Settings to permanently delete all saved daily statistics and Reality Check state.
- **Withdraw consent** in Settings to stop tracking immediately, hide overlays, and return to onboarding.
- **Revoke Accessibility or notification permissions** in Android system settings.
- **Uninstall ScrollLess** to permanently remove all app data from your device.

---

## 8. Children's Privacy

Because ScrollLess does not collect any personal information and works entirely offline, it does not knowingly collect data from anyone, including children under 13.

---

## 9. Changes to This Policy

Updates to this Privacy Policy will be posted on this page with an updated "Last updated" date.

---

## 10. Contact

For questions or privacy inquiries regarding ScrollLess, please open an issue on the project repository:  
[https://github.com/akash-rautela/counter/issues](https://github.com/akash-rautela/counter/issues)
