# Keepsake Lock v21 — Native Android App + iPhone Web BLE App

This repository contains both companion apps for the **v21 Keepsake BLE Remote Lock Box** (`keepsake_lock_v21.ino`)—designed for **$0 recurring cost** (no Apple Developer fee, no Google Play fee, no cloud backend).

## Folder Structure
- `docs/index.html` — Single-file **iPhone Web BLE App** (runs on iPhone via free **Bluefy – Web BLE Browser**, or Android/Desktop Chrome). Auto-imports `#cfg=` links shared from Android.
- `android-app/` — Complete **Native Android Kotlin App** (Material 3, Android BLE GATT, background WorkManager alerts for ≤ 75% battery & evening "remotes still out" reminders, and the **Share iPhone Link** button).
- `.github/workflows/build-and-deploy.yml` — Automated GitHub workflow that **compiles your Android `.apk` in the cloud** (no Android Studio needed!) AND **publishes `docs/index.html` over HTTPS via GitHub Pages**.

---

## Option A: 5-Minute Zero-Install Cloud Setup (Recommended)
You do **not** need to install Android Studio or own a Mac:

1. Create a free GitHub repository (e.g., `keepsake-lock`) and upload the contents of this archive (`docs/`, `android-app/`, `.github/`, `README_APPS_SETUP.md`) to the `main` branch.
2. In GitHub, open **Settings → Pages → Build and deployment → Source** and select **GitHub Actions**.
3. Open the **Actions** tab and wait ~2–3 minutes for **Build Android APK & Deploy iPhone Web App** to finish:
   - **Your iPhone Web BLE App is now live at:** `https://<your-username>.github.io/keepsake-lock/`
   - **Your Native Android APK is ready under:** Actions → latest run → **Artifacts → `KeepsakeLock-v21-Android-APK`** (unzip and install `app-debug.apk` on your Android phone).

## Option B: Build Locally in Android Studio
1. Open the `android-app/` folder in Android Studio.
2. Let Gradle sync (JDK 17 / Gradle 8.9 / compileSdk 35), then choose **Build → Build Bundle(s) / APK(s) → Build APK(s)**.
3. To preview `docs/index.html` locally on your computer while waiting for parts, double-click `docs/index.html` to open it in Chrome and turn on **Bench Simulator Mode** in Settings.

---

## Testing Right Now (Before Hardware Arrives)
Both apps include a **Bench Simulator Mode** toggle in **Settings**:
1. Enable **Bench Simulator Mode** on Android or in `docs/index.html`.
2. Tap **Tap to Unlock** on any box to test the 250 ms unlock flow, live battery percentage drop (triggers the ≤ 75% warning alert), **Remotes Out** status banner + **Returned** check-in, and the Event Log.
3. On Android, tap **iPhone Link** in the top bar, enter your GitHub Pages URL (`https://<your-username>.github.io/keepsake-lock/`), and tap **Share Link** or **Copy Link**.
4. Open that link in Chrome (or **Bluefy** on iPhone)—all configured rooms and tokens auto-import into local storage and `#cfg=` is immediately scrubbed from the URL bar!

---

## Onboarding Parents on iPhone (QR Code or Text Link + Bluefy — $0 Forever)
1. Install **Bluefy – Web BLE Browser** (free on the iOS App Store).
2. In your Android app, tap **iPhone Link** in the top bar and enter your GitHub Pages HTTPS URL (`https://<your-username>.github.io/keepsake-lock/`).
   - **In person (QR Code):** Point the iPhone Camera directly at the live QR code shown in the Android dialog → open the link in Safari → tap **Copy Setup Link for Bluefy** → open **Bluefy**, paste the link, and bookmark it.
   - **Remote (Text/Email):** Tap **Share Link** to text the `#cfg=` link directly; have them paste it into **Bluefy** once and bookmark it.
3. To unlock a box: touch the brass medallion on the lid first to wake the ESP32-C3 from deep sleep, then tap **Tap to Unlock** in Bluefy.

---

## Shared v21 BLE GATT Contract (Matches `keepsake_lock_v21.ino`)
- **Advertised Names:** `KeepsakeLock-01` through `KeepsakeLock-04`
- **Service UUID:** `7e2a0001-9c4f-4b8d-a31e-6f5c2d1b0001`
- **Command (`WRITE`):** `7e2a0002-9c4f-4b8d-a31e-6f5c2d1b0001` → `UNLOCK:<token>`, `SYNC:<token>`, `RESET_BAT:<token>`, `TEST_BOOST:<token>`
- **Status (`READ`/`NOTIFY`):** `7e2a0003-9c4f-4b8d-a31e-6f5c2d1b0001` → `READY`, `OK`, `COOLDOWN`, `DENIED`, `BAT_RESET_OK`, `SYNC_OK`, `BOOST_TEST_10S`
- **Telemetry (`READ`/`NOTIFY`):** `7e2a0004-9c4f-4b8d-a31e-6f5c2d1b0001` → `{"id":1,"u":4,"up":145,"lo":12,"mv":3980,"pct":78,"p":250}`
