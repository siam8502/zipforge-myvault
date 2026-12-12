# MyVault: Personal Cloud Integration Architecture

## Distribution decision
Target: private personal Android APK, not public Play Store distribution.

Package ID: `com.myvault.app`

## A. Google Drive: multiple accounts

### Important Google Auth Platform choice
Do NOT choose Google's new **Personal mode** if you intend to connect several Google accounts. Personal mode only authorizes the single Google account that created the OAuth app. Google documents this restriction explicitly.

For multiple personal Google accounts:
1. Create a Google Cloud project.
2. Configure Google Auth Platform audience as **External**.
3. Keep publishing status as **Testing** while the APK is private.
4. Add every Google account that should connect as a test user.
5. Enable Google Drive API.
6. Create an Android OAuth client for package `com.myvault.app`.
7. Register the SHA-1 certificate fingerprint of the APK signing key used for the build.
8. Declare the scopes in the consent screen and request only the scopes needed at runtime.

Google documents a personal-use exception to verification for apps used only by the developer or a small group of personally known users. This does not mean every OAuth mode has identical restrictions. External Testing can have test-user limits and refresh-token lifetime restrictions. Review the current Google Auth Platform status shown in the Cloud Console.

### Scopes

Identity:
- `openid`
- `email`
- `profile`

Full Drive management (required to browse all existing files and perform broad file operations):
- `https://www.googleapis.com/auth/drive`

This is a **restricted** Drive scope. For personal testing, you may proceed through Google's unverified-app warning if Google presents it and permits the account, but do not distribute the APK publicly as verified.

Least-privilege alternative:
- `https://www.googleapis.com/auth/drive.file`

This only covers files created by the app or explicitly selected/shared with it through supported flows. It is not a replacement for browsing every existing Drive file.

### Android implementation design
Use Google Identity Services Android authorization APIs, not an embedded WebView login or a hand-built password form.

For each account:
- Start Google account authorization from the Android UI.
- Request the Drive scope at the moment a Drive feature needs it.
- Retrieve an access token through the supported authorization client.
- Call Drive API v3 over HTTPS.
- Keep a distinct provider account record for each authorized Google account.
- Store credentials only using secure Android storage and follow Google's token handling guidance.
- Handle consent revocation, expired access, and reauthorization.
- Provide a clear per-account disconnect action.

Never place a Google client secret in the APK. Android OAuth client IDs are identifiers, not secrets. A server/web client secret must never be shipped in the app.

### Drive operations planned
- List/search files and folders.
- Read metadata and quota where supported.
- Download file content.
- Upload new content.
- Create folders.
- Rename/move/trash files subject to Drive API behavior and granted scope.
- Persist provider file IDs in MyVault's local index.

Google Drive API documentation:
https://developers.google.com/workspace/drive/api/guides/api-specific-auth
https://developers.google.com/identity/protocols/oauth2/

## B. Telegram: personal account via TDLib

Use official Telegram TDLib. Do not use a bot token or Bot API as a substitute for the user's personal account.

### Credentials
Create an application at:
https://my.telegram.org/

Obtain:
- `api_id`
- `api_hash`

These identify the Telegram client application. They are not a substitute for the user's login code or two-step password.

### Authentication states
Implement TDLib's authorization state machine:
1. Wait for TDLib parameters.
2. Set API ID and API hash.
3. Set database directory and files directory.
4. Set a strong database encryption key.
5. Request phone number.
6. Submit Telegram login code.
7. If required, submit two-step verification password.
8. Wait for authorization ready.
9. Load chats and allow the user to select a private storage chat/channel.

The UI must respond to TDLib authorization updates. Never store login codes or two-step passwords in app preferences or logs.

### Native Android build
TDLib uses native code and Java/JNI bindings. The Android build requires native compilation and ABI packaging. Use the official Telegram Android example/build scripts:
https://github.com/tdlib/td/tree/master/example/android
https://core.telegram.org/tdlib/docs/

Build the required native libraries for the ABIs supported by the target phone. Package the Java bindings and matching `.so` libraries in the APK. Do not add a guessed Maven coordinate or an unofficial binary without verifying its provenance and compatibility.

### Telegram file storage
After authorization:
- User selects private channel/group destinations.
- MyVault uploads files using TDLib-supported file/message operations.
- Save chat ID, message ID, file ID, remote file ID where available, file name, size, MIME type and checksum in the local index.
- Rebuild the index by enumerating the selected storage chat.
- Respect Telegram file-size and API limits; do not promise arbitrary chunk sizes.
- Resume/retry only where the TDLib transfer state and file reference permit it.
- Never delete remote messages automatically.

### Session security
TDLib encrypts local database data using a user-provided encryption key. Generate/store that key securely with Android Keystore-backed protection. Do not commit it to GitHub or export it in backup manifests.

## C. Unified provider model

Suggested local database entities:

### CloudAccount
- id (local UUID)
- provider (`google_drive` or `telegram`)
- display name
- provider account identifier
- connected status
- last authorization check
- created timestamp

### CloudFile
- local UUID
- provider account ID
- provider file ID
- parent/folder ID
- display name
- MIME type
- byte size
- modified timestamp
- checksum if available
- remote path / chat and message identifiers
- sync state

### TransferTask
- local UUID
- source provider
- destination provider
- source file ID
- destination file ID
- state: queued/uploading/paused/completed/failed
- bytes transferred
- retry count
- last error

Do not assume that one provider's file ID can be used with another provider. Cross-provider transfer means downloading from the source and uploading to the destination.

## D. GitHub Actions and build secrets

Safe public repository configuration:
- Package ID and non-secret configuration can be stored in source.
- Google Android client ID can be stored as a repository variable if desired.
- Telegram `api_id` can be configured as a protected variable.
- Telegram `api_hash` should be stored as a protected Actions secret if build-time configuration is necessary.

Do not embed:
- Google client secrets
- Google refresh tokens
- Telegram OTPs
- Telegram two-step passwords
- TDLib database encryption key
- User session database

Important: Actions secrets injected into a build can still become extractable if the build embeds them in the distributed APK. Prefer runtime configuration and never embed user credentials or session secrets.

## E. Milestones and acceptance tests

1. Google account linking: connect two separate Google accounts and show distinct identities.
2. Drive listing: list files in each connected account without mixing their IDs.
3. Drive transfer: upload/download a test file and compare size/checksum.
4. Telegram authorization: complete personal account login through TDLib.
5. Telegram storage: upload a test file to a user-selected private chat/channel and retrieve it.
6. Unified search: search local index across both providers.
7. Cross-provider copy: download from one provider and upload to the other, with explicit destination selection.
8. Recovery: restart app and verify queued tasks and local index survive.
9. Disconnect: revoke/remove one account without deleting remote files or affecting other providers.
10. Security: verify no OTP, password, token or encryption key appears in logs or repository.

## Current code status
The starter package is not yet a cloud-connected release. These instructions specify the intended integration accurately; they do not claim OAuth or TDLib has already been implemented or tested.


## Telegram credential preparation update
The app now accepts API ID, API hash and the intended private-channel title in its Telegram panel. The API values are encrypted with an Android Keystore AES-GCM key before being stored in app-private preferences. The API hash is cleared from the HTML input after saving. This is not Telegram authorization. Do not display a connected badge or start cloud backup until TDLib reports AuthorizationStateReady and the channel has been verified as writable.
