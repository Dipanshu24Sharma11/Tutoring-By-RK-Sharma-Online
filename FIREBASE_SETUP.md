# Firebase setup — Native Android app

The native app is configured for the existing Firebase project `tutoring-by-r-k-sharma` and Android package `com.tutoringbyrksharma.online`.

## Preserve existing data
Do not delete the Firebase project, Firestore database, Authentication users, or Storage bucket. The app uses the existing project configuration in `app/google-services.json`.

## Console checks
1. Firebase Console → Authentication → Sign-in method → enable Email/Password.
2. Firestore Database must already exist in the same project.
3. Firebase Storage → Get started (only if file uploads are being enabled).
4. Project settings → General → Android app package must be `com.tutoringbyrksharma.online`.

## Firestore rules
Review `firestore.rules` in this repository, then publish it in Firebase Console → Firestore Database → Rules. These rules use the existing schema:
- `users/{uid}`: role, approved, status, batchIds
- `batches/{batchId}`: teacherIds and studentIds
- batch-scoped learning collections, attendance and submissions
- approved-member community messages

The first admin profile must already exist at `users/{adminUid}` with:
- `role: "admin"`
- `approved: true`
- `status: "approved"`
- `batchIds: []`

Do not promote a normal account to admin unless you are the project owner and have verified the account UID.

## Firestore indexes
Deploy `firestore.indexes.json` with the Firebase CLI if Firestore asks for a composite index.

## Storage rules
Review `storage.rules` and publish them in Firebase Console → Storage → Rules after Storage has been enabled. Do not publish rules until the bucket is created.

## Build and testing
GitHub Actions builds the native Android app. A successful APK build proves compilation only; it does not verify the live Firebase project or deployed rules. Test with separate admin, teacher and student accounts:
- Email/password sign-in and pending registration
- Admin approval, rejection, role changes and managed account creation
- Batch creation and teacher/student assignment
- Batch-scoped classes, materials, assignments, tests, meetings and notices
- Attendance marking and each student's private history
- Community chat

The app does not use Google sign-in. Never upload service-account JSON, private keys, signing keystores or passwords to GitHub.
