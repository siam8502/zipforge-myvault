# MyVault 1.3.3 compile patch

- Removed TDLib fields `enableStorageOptimizer` and `ignoreFileNames`, which are not exposed by the pinned `io.github.tdlib-android:core:0.1.4` generated API.
- Removed the obsolete `AuthorizationStateWaitEncryptionKey` / `CheckDatabaseEncryptionKey` flow. The database key is supplied as an empty byte array in `SetTdlibParameters` for a new, unencrypted local TDLib database.
- Updated document and send-message construction to the generated Java API constructor signatures used by this dependency.
- Increased Android version to 1.3.3 (versionCode 5).

This is a source-level compatibility patch. It has not been compiled in this environment; run the GitHub Actions build to confirm against the resolved AAR.
