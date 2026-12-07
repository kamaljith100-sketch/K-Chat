# K-Chat

K-Chat is an Android messaging app for private one-to-one conversations, group
messages, and Jitsi video-call invitations. It is built with Kotlin and Jetpack
Compose, uses Firebase Authentication and Cloud Firestore for accounts and
messages, and opens calls with the Jitsi Meet SDK.

## Firebase setup required

The repository intentionally does not contain Firebase credentials. Until a
Firebase Android app is connected, the APK displays a setup notice and does not
attempt to create accounts or messages.

1. Create a Firebase project and register an Android app with package
   `com.kchat.app`.
2. Enable **Email/Password** in Firebase Authentication.
3. Create a Cloud Firestore database.
4. Deploy the included `firestore.rules` rules to that database.
5. Download the app's `google-services.json` and either:
   - place it at `app/google-services.json` for local builds, or
   - add it as a GitHub Actions repository secret named
     `GOOGLE_SERVICES_JSON` for CI builds.

The workflow can build a debug APK without Firebase configuration, but the app
will show the setup notice until Firebase is connected. Keep
`google-services.json` out of Git.

## Build

The GitHub Actions workflow builds a debug APK on push or manual dispatch and
uploads it as `K-Chat-debug-apk`.

## Privacy and calls

Firestore rules restrict conversation and message reads/writes to signed-in
members. Usernames and display names are visible to signed-in users for search.
Messages are access-controlled but are **not end-to-end encrypted**.

Video calls use the public Jitsi Meet service. The app creates a hard-to-guess
room name and shares its invite only inside the conversation, but anyone who
gets the room link may be able to join. Use a separately administered Jitsi
server for stronger call access control.
