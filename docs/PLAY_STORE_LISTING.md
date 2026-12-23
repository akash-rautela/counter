# Google Play Store Publishing Kit — ScrollLess

Use this document when setting up **ScrollLess** (`com.scrollless`) in the **Google Play Console**.

---

## 1. Store Listing Text

### App Name (max 30 chars)
`ScrollLess`

### Short Description (max 80 chars)
`Offline Reels & Shorts counter with quiet reminders. No internet, no ads.`
*(73 chars)*

### Full Description (max 4,000 chars)
```
ScrollLess helps you stay mindful of how many short videos you watch — completely offline.

It automatically counts Instagram Reels, Instagram Lite Reels, and YouTube Shorts, shows a tiny non-interactive floating counter while you watch, and tracks your daily active scrolling time on your device.

NO BLOCKING. NO ADS. NO INTERNET.
ScrollLess does not declare the INTERNET permission, does not require an account, and never uploads or shares anything. All statistics stay strictly on your phone.

KEY FEATURES
• Automatic counting for Instagram Reels, Instagram Lite, and YouTube Shorts
• Tiny, touch-through floating counter (appears only on Reels/Shorts and hides on other screens, notification shade, and Quick Settings)
• Confirmed counting rules: waits 2 seconds to ignore fast flicks, and ignores loops and backward swipes where detectable
• Active scrolling time vs. session time with adjustable inactivity threshold (15–180s)
• Optional daily limit indicator (changes counter color and label — never closes your app)
• 90-day local history with 7-, 30-, and 90-day charts, daily averages, highest day, and week-over-week comparison
• Optional Reality Checks: quiet counter line and silent pop-up reminders at milestones (at least 25 minutes apart, never shaming)
• Light, Dark, and Follow System themes

PRIVACY BY DESIGN
• 100% offline — zero INTERNET permission
• No analytics, ads, Firebase, or cloud databases
• Never saves screenshots, recordings, usernames, captions, messages, or video content
• All app data is excluded from cloud backup and device transfers
• Clear history or withdraw consent anytime in Settings

ACCESSIBILITY PERMISSION DISCLOSURE
ScrollLess uses Android's Accessibility Service API solely to detect whether Instagram Reels, Instagram Lite Reels, or YouTube Shorts is onscreen and when you move to a new video. When those apps are not open, ScrollLess checks only the foreground package name and ignores everything else. ScrollLess is not an accessibility tool for disabilities (isAccessibilityTool="false") and does not perform automated gestures.

PLATFORM NOTES
• On Android 17+, ScrollLess cannot run while Advanced Protection Mode is enabled (Android restricts the Accessibility API in that mode).

INDEPENDENCE DISCLAIMER
ScrollLess is an independent app made by Akash Singh Rautela. It is not affiliated with, endorsed by, or sponsored by Meta Platforms, Inc. (Instagram, Instagram Lite) or Google LLC (YouTube).
```

### Suggested Category & Tags
- **App or Game:** App
- **Category:** Tools *(or Health & Fitness / Lifestyle — avoid Medical)*
- **Tags:** Digital wellbeing, Productivity, Screen time, Offline

### Public Legal URLs (GitHub)
- **Privacy Policy URL:** `https://github.com/akash-rautela/counter/blob/main/PRIVACY_POLICY.md`
  *(Tip: for cleanest rendering on Google Play, consider enabling GitHub Pages on the repo and serving a clean HTML page from `PRIVACY_POLICY.md`, though GitHub URLs are generally accepted.)*
- **Terms and Conditions URL:** `https://github.com/akash-rautela/counter/blob/main/TERMS_AND_CONDITIONS.md`
- **Support / Website URL:** `https://github.com/akash-rautela/counter`

---

## 2. AccessibilityService API Declaration (Play Console)

Go to **App content → Permissions and APIs → Accessibility API**.

- **Is your app an accessibility tool (`isAccessibilityTool="true"`)?** → **No** (`isAccessibilityTool="false"`).
- **Does your app use the Accessibility API for any of the following purposes?** → Select **No** for collecting personal/sensitive data, changing settings without consent, preventing uninstallation, recording audio, or autonomous actions.
- **Core functionality explanation (copy/paste):**
  > ScrollLess is a 100% offline digital-wellbeing counter that counts Instagram Reels, Instagram Lite Reels, and YouTube Shorts watched and tracks active scrolling time. It requires the AccessibilityService API because Android's UsageStatsManager only reports app-level foreground time — it cannot distinguish Reels/Shorts from regular feeds, stories, or direct messages, cannot detect individual Reel/Short transitions, and cannot show a counter overlay scoped strictly to the Reels/Shorts viewer. When Instagram, Instagram Lite, or YouTube is not in the foreground, the service listens only to TYPE_WINDOW_STATE_CHANGED and discards everything except the package name. While active on those apps, it reads only structural layout metadata (view IDs, class names, bounds, scroll indices, and integer text/description lengths) strictly in memory to detect screen state and transitions. The app declares NO INTERNET permission, NO backup (`allowBackup="false"`), NO analytics/ads, and `canPerformGestures="false"`. It displays a prominent standalone in-app disclosure with explicit Agree / Not now buttons before directing the user to Android Accessibility settings.
- **Demo Video Checklist (required by Google Play!):**
  Upload a short (60–90s) unlisted YouTube video clearly showing on a real Android phone:
  1. Opening **ScrollLess** for the first time → Onboarding Step 1.
  2. Onboarding Step 2: **Prominent Privacy & Accessibility disclosure** (pause 3–4 seconds so reviewer can read it).
  3. Tapping **Agree** → enabling **ScrollLess Reel Detection** in Android Accessibility settings.
  4. Opening **Instagram → Reels** → floating counter appears and increments after ~2s on new Reels.
  5. Leaving Reels to **Instagram Home feed** (or DMs) → floating counter disappears immediately.
  6. Opening **YouTube → Shorts** → floating counter appears and increments on new Shorts; returning to YouTube Home hides it.
  7. Returning to **ScrollLess Dashboard** showing updated daily count, time, and 7-day chart.
  8. Opening **Settings** showing **Clear history**, **Withdraw consent**, and **Terms and Conditions**.

---

## 3. Data Safety Form Answers

| Question | Answer |
|---|---|
| Does your app collect or share any of the required user data types? | **No** |
| Is all data processed ephemerally / stays on device? | Yes — zero data leaves the device (app has no `INTERNET` permission). |
| Does your app allow users to delete their data? | Yes — **Clear history** in Settings and uninstalling remove all local data. |

*(Because no data is collected or shared, you do not need to select individual data types.)*

---

## 4. Other App Content Declarations

| Section | Answer |
|---|---|
| **Ads** | No, my app does not contain ads. |
| **App access** | All functionality is available without special access / no login required. |
| **Content rating (IARC)** | Questionnaire: Utility/Productivity, no violence/sexual content/gambling/user-generated content/location sharing → expects **Everyone / PEGI 3**. |
| **Target audience** | Recommend **13+** or **18+** (avoid selecting under-13 to avoid Families Policy extra requirements, since the app monitors Instagram/YouTube which are 13+ services). |
| **News app** | No. |
| **COVID-19 / Health / Financial features** | No (select Digital Wellbeing / non-medical utility — not health claims). |
| **Foreground service** | Not used. |
| **Advertising ID** | Not used. |

---

## 5. Graphic Assets Needed

| Asset | Required Size / Format |
|---|---|
| App icon | **512 × 512 px**, PNG (32-bit, no alpha transparency issues) |
| Feature graphic | **1024 × 500 px**, JPEG or 24-bit PNG (no alpha) |
| Phone screenshots | At least **2** (recommend 4–6): Dashboard, Floating counter on Reels/Shorts, History charts, Settings, Onboarding disclosure, Dark & Light themes |

---

## 6. Release Build & Pre-Publish Checklist

- [ ] Generate a release keystore (`upload-keystore.jks`) stored **outside** this repo (never commit `.jks` or `key.properties` — both are already in `.gitignore`).
- [ ] Build signed App Bundle: `.\gradlew.bat bundleRelease` (or Android Studio **Build → Generate Signed Bundle / APK → Android App Bundle**).
- [ ] Verify merged release manifest has **zero `INTERNET` permission** (only `POST_NOTIFICATIONS` + AndroidX `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`).
- [ ] Increment `versionCode` and `versionName` in `app/build.gradle.kts` for each release.
- [ ] Push `README.md`, `PRIVACY_POLICY.md`, and `TERMS_AND_CONDITIONS.md` to GitHub (`main` branch) so the live URLs work when opened from Play Console and Settings.
- [ ] Complete **14-day closed testing with 12+ opted-in testers** if publishing on a new personal Google Play developer account.
- [ ] Run long-run verification tests (5×100 manual Reel tally, 10 min non-Reels browsing, 5-min stopwatch, midnight rollover, airplane mode, notification permission denied/allowed).
- [ ] Test on a real **Android 17** device/emulator when available (verify both normal mode and clear message/handling under Advanced Protection Mode).
