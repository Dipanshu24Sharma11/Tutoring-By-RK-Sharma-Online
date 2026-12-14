# Tutoring By R K Sharma — Native Android

Native Android application built with **Kotlin, Jetpack Compose, Firebase Authentication and Cloud Firestore**. The Android package is `com.tutoringbyrksharma.online`.

## Features in this initial native build
- Email/password registration and sign-in only (no Google Sign-In).
- New accounts are created as Student with pending approval status.
- Admin approval is required before new accounts can access app content or chat.
- Admin, Teacher and Student role model.
- Firestore-backed Classes, Materials, Assignments and Notices.
- Shared real-time community text chat.
- Admin user-role management.
- Light/dark theme toggle.
- External resource URL fields; no Firebase Storage or file uploads.

## Firebase setup you must complete
1. Open Firebase Console and select/create your project.
2. In Project settings → Your apps, add an **Android app**.
3. Set Android package name exactly to `com.tutoringbyrksharma.online`.
4. Download `google-services.json` and put it at **`app/google-services.json`** in this repository (inside the app folder, not the repository root).
5. In Authentication → Sign-in method, enable **Email/Password**. Keep Google disabled.
6. Create a Cloud Firestore database.
7. Publish the updated rules from `firestore.rules` using Firestore → Rules. These rules require status `approved` for access to app content and chat.
8. Build again from GitHub Actions after adding the real Firebase config.

**Important:** The GitHub Actions workflow can produce a compile-test APK/AAB before you add the real Firebase file by creating a temporary build-only config during CI. That temporary config is not a working Firebase project. The app will not authenticate or sync until your real `app/google-services.json` is added and a new build is completed.

## Bootstrap the first Admin
1. Install the app and create an account using your email.
2. Firebase Console → Authentication → Users: copy that account's UID.
3. Firestore → Data → `users` collection → open document with that exact UID.
4. Change its `role` field from `student` to `admin`.
5. Set this first admin user's `status` field to `approved` as well (and keep `role` as `admin`).
6. Sign out and sign in again. Admin user management and publishing controls will be available.
7. In User Management, approve or reject pending accounts and assign roles. New users cannot access app content until approved.

Never let public registration choose an Admin role. Do not commit service-account JSON, private keys, keystores, or passwords.

## Build and download
- Open the repository's **Actions** tab.
- Select **Native Android Build** and run it with **Run workflow**, or push a change to the native app files.
- Open the completed run and download artifact **tutoring-by-rk-sharma-native-android**.
- The artifact contains a debug APK and a release AAB. The release AAB produced by this workflow is **unsigned**; configure protected signing secrets before Play Store publishing.

## Current scope
This is the initial native migration baseline. Community chat is a shared room, not private one-to-one chat. Content uses external URLs and text metadata; file uploads and Firebase Storage are intentionally not included. Test Firebase rules, role permissions and all screens with separate Student, Teacher and Admin test accounts before distributing broadly.
