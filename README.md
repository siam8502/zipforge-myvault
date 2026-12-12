# MyVault Android Starter

A GitHub Actions-buildable Android starter for the MyVault concept.

## Included and working
- Android project (Kotlin + WebView UI)
- Minimalist Home, Gallery, Files and Profile screens
- Android system file picker
- Import selected files into app-private storage
- List imported files and display sizes
- Light/dark theme toggle
- GitHub Actions workflow that builds a debug APK

## Telegram preparation included in this revision
- Telegram API ID / API hash entry inside the Android app
- API settings encrypted at rest with an Android Keystore AES-GCM key
- Clear saved Telegram configuration control
- The UI clearly distinguishes saved credentials from an authenticated Telegram session

## Not yet implemented
This is still a staged build, not a completed cloud-storage product.
- TDLib native binaries and Java bindings are not bundled in this ZIP
- Telegram phone / OTP / 2-step authorization, channel discovery, uploads and restore
- Google Drive OAuth and API operations
- Cloud quota aggregation
- Encrypted file contents / Private Vault and biometric lock
- Cross-device restore and verified cloud manifest

The interface labels these providers as not connected. No fake connection or upload success is shown.

## Build APK with GitHub
1. Create a new GitHub repository.
2. Upload the contents of this ZIP to the repository root (not the ZIP file itself).
3. Open the repository's **Actions** tab.
4. Select **Build MyVault APK**.
5. Press **Run workflow** (or push to main).
6. Open the completed workflow run.
7. Under Artifacts, download **MyVault-debug-apk**.
8. Extract the artifact ZIP to get `app-debug.apk`.

## Local build
Requires JDK 17 and Gradle 8.7 or compatible:
```bash
gradle :app:assembleDebug
```
APK output:
`app/build/outputs/apk/debug/app-debug.apk`

## Package details
- Application ID: `com.myvault.app`
- Version: `1.0.0`
- Minimum Android: API 23
- Target SDK: 35

## Next engineering steps
### Google Drive
Register an Android OAuth client in Google Cloud Console, configure the package name and signing SHA-1, then implement authorization and Drive API operations. Use secure token storage and least-privilege scopes.

### Telegram
Register Telegram API credentials and integrate the Android TDLib native library. Implement personal-account authorization, chat selection, file transfer queue, and durable file/message identifiers. Never substitute a bot token for personal-account login.

### Security
Before production use, implement Android Keystore-backed encryption, biometric authentication, backup manifest integrity, and secure token storage. Do not store secrets in JavaScript assets.


## Cloud provider setup
See [CLOUD_ACCOUNT_SETUP.md](CLOUD_ACCOUNT_SETUP.md) for exact Google Drive OAuth scopes, Telegram TDLib credentials, and safe configuration instructions. Real cloud connections are not yet implemented in this starter.


## Personal cloud architecture
See [PERSONAL_CLOUD_INTEGRATION.md](PERSONAL_CLOUD_INTEGRATION.md) for the multiple-account Google OAuth design, Telegram TDLib native integration requirements, security model, and acceptance tests.


## Important build status
This ZIP builds a **local-first Android starter APK**, not a completed cloud-backup client. The Telegram panel can securely save API configuration on-device, but it does not authenticate the Telegram account. Neither provider is connected for cloud transfers in this build. Telegram requires a native TDLib integration; Google Drive requires Android OAuth plus Drive API integration. Do not treat the visible setup panels as a successful connection. Imported files remain in app-private local storage.

## Build
Push this folder to a GitHub repository and run **Actions → Build MyVault APK → Run workflow**. Download the `MyVault-debug-apk` artifact from the completed workflow.


## Telegram setup in this revision
1. Install the APK. Open Profile → Telegram storage.
2. Enter the API ID and API hash obtained from my.telegram.org and keep them private.
3. Save the configuration. The app encrypts the settings using an Android Keystore AES-GCM key.
4. This is configuration only. It does not yet log in or upload anything. The next milestone must add the official TDLib Android native build, phone/OTP/2FA authorization, private-channel selection, resumable upload queue and restore manifest.

TDLib Android native build instructions: https://github.com/tdlib/td/tree/master/example/android. TDLib's own docs explain that Android requires native libraries and Java/JNI bindings; this cannot be replaced by a Telegram bot token.

## Telegram TDLib milestone (v1.2.0)

The Android app now includes a real TDLib user-account login flow and manual upload of files imported into MyVault. See `TELEGRAM_TDLIB_SETUP.md` for setup and exact scope. Automatic Telegram cloud backup and restore are not yet included; the existing WorkManager job remains local-only.
