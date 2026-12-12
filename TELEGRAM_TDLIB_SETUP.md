# MyVault Telegram TDLib integration

This milestone adds a native Telegram **user-account** connection using the community-maintained `io.github.tdlib-android:core:0.1.4` AAR, which packages TDLib 1.8.71 JNI binaries and generated Java API classes for Android ABIs. It is not a Bot API integration.

## What this source currently implements

- API ID and API hash entry in the Android app; settings are encrypted with Android Keystore AES-GCM.
- TDLib initialization with an app-private database and files directory.
- Telegram phone-number, login-code, and optional 2-step-password authorization states.
- Loading the main chat list and showing broadcast channels discovered in that list.
- Selecting a channel and manually uploading files already imported into MyVault's private `myvault_files` directory.
- Per-file upload success/error events in the UI.

## Build

The project uses Maven Central and the TDLib Android AAR dependency. GitHub Actions runs `gradle :app:assembleDebug`. Minimum Android API is 26. The app includes four Android ABIs through the dependency.

## First use

1. Build and install the debug APK from GitHub Actions.
2. In MyVault, open Profile / Telegram.
3. Enter the API ID and API hash from `my.telegram.org`, then save.
4. Tap **Connect Telegram account**.
5. Enter the phone number with country code, then the Telegram code and (if requested) 2-step password.
6. Make sure the private backup channel exists and the logged-in account can post to it.
7. Refresh channels, select the intended channel, import files/photos/videos using MyVault's file picker, then tap **Upload imported files to Telegram**.

Never share the OTP, 2-step password, API hash, or TDLib session/database. The session is stored in the app-private TDLib directory. Android app data loss or uninstall can remove the local session.

## Honest scope / not yet implemented

- Automatic **Telegram cloud** backup in the background is not included in this milestone. The existing WorkManager folder job copies selected-folder items into local MyVault storage only; it does not send them to Telegram.
- Upload currently sends files from the app's imported-file directory. It does not yet scan all MediaStore photos, WhatsApp folders, or SAF-selected tree contents for cloud upload.
- Restore/download, checksum manifest, deduplication, resumable upload queue, upload progress, and account recovery export are future milestones.
- Google Drive OAuth and multi-account sync are not included.
- This source ZIP has not been compiled or tested on a physical device in this environment. Build it through GitHub Actions and test with a small non-sensitive file first.

## Dependency provenance

The AAR is community-maintained and is not an official Telegram binary distribution. TDLib itself is Telegram's official client library. Review dependency provenance and licenses before redistributing this APK.

## Background backup and restore (v1.3.3)
- Enable **Automatic background backup** in Telegram settings. WorkManager schedules a network-constrained check every 6 hours (Android may defer it for battery/network conditions).
- The worker reuses TDLib's persistent login database and uploads imported files plus locally copied selected-folder contents from `myvault_files` to the selected channel.
- A local upload index prevents re-uploading unchanged files; changing the file size or modified time queues it again.
- Use **Load backup files** to list recent channel documents/photos, then Download to save them under `MyVault/Files/Restored` inside app storage.
- Open MyVault and complete Telegram login once before enabling background backup. The worker cannot complete interactive OTP/2FA prompts while running in the background.
- Android WorkManager is best-effort, not an exact-time scheduler. Network availability, battery optimization, app force-stop, Telegram limits and device policy can delay work. The app must be opened again after force-stop.
- Keep a second independent backup for irreplaceable files. Telegram channel content is not an immutable archive.
