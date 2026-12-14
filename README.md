# Tutoring By R K Sharma — Online Learning Portal

A responsive Firebase-powered learning portal. The front end is a static HTML app using Firebase Web SDK (Email/Password Auth + Cloud Firestore). It does **not** use Firebase Storage or Google sign-in.

## Included
- Email/password registration and sign-in
- Student registration by default; secure staff roles
- Classes with Google Classroom URLs
- Study materials with external resource URLs (no file upload/storage)
- Assignments, due dates and links
- Notices
- Authenticated community chat
- Teacher/Admin publishing controls
- Responsive layout and dark mode

## 1. Create / open your Firebase project
1. Open https://console.firebase.google.com/ and select your project.
2. Click the gear beside Project Overview → **Project settings** → **General**.
3. Under **Your apps**, add a **Web app** (</>) if one does not exist. Register it with a nickname such as `Tutoring By R K Sharma`. Firebase Hosting is optional at this stage.
4. Copy the Firebase web configuration object.

## 2. Add the Firebase web config
1. Open `index.html` in this repository.
2. Find `const firebaseConfig={apiKey:"YOUR_API_KEY"...}`.
3. Replace all placeholder values with the values from Firebase Project settings → Your apps → SDK setup and configuration → Config.
4. Commit the change. These web-app config values identify your Firebase project; **never put service-account JSON, private keys, or Admin SDK credentials in this file**.

## 3. Enable Email/Password sign-in only
1. Firebase Console → **Build → Authentication → Get started**.
2. Open **Sign-in method**.
3. Enable **Email/Password** and save.
4. Leave Google sign-in disabled if you only want email/password.
5. In Authentication → Settings → Authorized domains, ensure your hosting domain is listed.

## 4. Create Firestore and publish the rules
1. Firebase Console → **Build → Firestore Database → Create database**.
2. Choose a location close to your users. Start in production mode.
3. Open the **Rules** tab, copy the complete contents of `firestore.rules` from this repository, paste them and click **Publish**.
4. Collections are created automatically when the first account/content/message is written: `users`, `classes`, `materials`, `assignments`, `notices`, `messages`.

## 5. Create the first Admin safely
1. Open the deployed website and register using your own email. New registrations are always Students.
2. Firebase Console → Authentication → Users. Find your account and copy its **User UID**.
3. Firestore Database → Data → start collection `users` if it does not exist; create a document whose document ID is exactly your User UID.
4. Add fields:
   - `uid` (string): your exact User UID
   - `email` (string): your account email
   - `name` (string): your name
   - `role` (string): `admin`
5. If your user document already exists, edit its `role` field from `student` to `admin`.
6. Sign out and sign back in. Your Admin publishing controls will appear.
7. To make a Teacher, open that person's `users/{UID}` document and change `role` to `teacher`. Use only trusted accounts. Students cannot promote themselves; only Admin can change roles through the app's security rules / Firebase Console.

## 6. Deploy the site

### Option A — GitHub Pages
1. GitHub repository → **Settings → Pages**.
2. Under Build and deployment, select **Deploy from a branch**.
3. Select branch `main`, folder `/ (root)`, then Save.
4. Wait for the Pages URL to appear. Add that exact hostname in Firebase Authentication → Settings → Authorized domains.
5. Open the Pages URL and test registration/login.

### Option B — Firebase Hosting
1. Install Node.js, then install Firebase CLI: `npm install -g firebase-tools`.
2. In a terminal, clone this repository and enter its folder.
3. Run `firebase login`.
4. Run `firebase use --add` and select the Firebase project.
5. Run `firebase deploy --only hosting,firestore:rules`.
6. Add the Hosting domain (usually `PROJECT_ID.web.app`) to Authentication → Authorized domains if it is not already present.

## 7. Test the roles and features
- Register a Student: can sign in, read published learning content and send chat messages.
- Promote a second test account to Teacher: can publish classes, materials, assignments and notices.
- Admin: same publishing access, and can manage user roles from Firebase Console.
- Check a signed-out browser: protected content/chat should not be accessible.

## Important security / product notes
- The first Admin is bootstrapped manually in Firebase Console because a public sign-up form must never allow a visitor to choose Admin.
- Role changes are available only to Admins in the User Management page. The first Admin must be bootstrapped manually in Firebase Console.
- The app links to Google Classroom or external resources; it does not upload files. Firebase Storage is not used.
- Community chat currently provides authenticated text messages. It is not a private one-to-one messaging system.
- This repository contains a static client. Never commit private service-account credentials, passwords, or API secrets.
