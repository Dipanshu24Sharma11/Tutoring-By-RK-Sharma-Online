# Android APK build

Every push to `main` that changes the website or Android wrapper files starts **Build Android APK** automatically. You can also start it manually from GitHub → Actions → Build Android APK → Run workflow.

When the workflow succeeds:
1. Open the repository's **Actions** tab.
2. Open the latest successful **Build Android APK** run.
3. Scroll to **Artifacts**.
4. Download `tutoring-by-rk-sharma-debug-apk` (ZIP) and extract `app-debug.apk`.
5. Transfer the APK to your Android phone and install it. Android may ask you to allow installation from the browser/file manager you used.

This is a **debug APK for testing**, not a Play Store release. A Play Store AAB/release APK needs a properly signed release build and a securely managed signing key. Never commit a keystore or passwords to this repository.

The Android app loads the same local web page bundled from `index.html`. Firebase Web App configuration must be filled in that page, Email/Password Authentication enabled, Firestore created, and the published Firestore rules installed before sign-in and cloud features can work.
