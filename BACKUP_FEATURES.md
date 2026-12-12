# MyVault backup controls (starter implementation)

## Automatic local backup
1. Open Home > Backup controls.
2. Choose a folder using Android's system folder picker (for example Camera, Screenshots, Downloads, or a WhatsApp media folder).
3. Enable automatic backup. WorkManager checks the selected folder every 24 hours and copies new/changed files into the app-private `myvault_files/AutomaticBackup` directory.

## Selected backup
Use “Select files to back up” to choose multiple files. The Android system picker copies the selected files into MyVault's app-private file area. “Back up selected folders now” runs the currently selected automatic folder immediately.

## Important scope
This build implements **on-device local backup copies only**. It does not upload to Telegram or Google Drive, and it is not a replacement for an off-device cloud backup. Android may delay periodic work due to battery optimization; the schedule is approximate, not an exact alarm. Uninstalling MyVault removes its app-private copies. Telegram TDLib and Google Drive OAuth are separate future integration work.
