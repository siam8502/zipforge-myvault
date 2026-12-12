# MyVault Cloud Account Setup

For multiple Google accounts, use **External / Testing**, not Google's new Personal mode. Personal mode only allows the single account that created the OAuth app.

Follow `PERSONAL_CLOUD_INTEGRATION.md` for the full architecture, scopes, TDLib native build, security rules, and acceptance tests.

## Google setup
1. Create a Google Cloud project.
2. Set audience to External and publishing status to Testing.
3. Add each Google account you want to connect as a test user.
4. Enable Google Drive API.
5. Configure identity scopes `openid`, `email`, `profile`.
6. For unrestricted Drive library management, request `https://www.googleapis.com/auth/drive` (restricted scope).
7. Create Android OAuth client for package `com.myvault.app`.
8. Add the SHA-1 fingerprint of the APK signing certificate.

The reduced `drive.file` scope only provides access to files created by the app or explicitly selected/shared with it; it does not provide full access to all existing Drive files.

Personal-use exceptions to verification may apply, but Google can still show an unverified-app warning for External Testing and impose testing limits. Review the current Google Auth Platform console state.

## Telegram setup
1. Visit https://my.telegram.org/
2. Create an application and obtain `api_id` and `api_hash`.
3. Keep both private in your repository configuration.
4. Build official TDLib native Android libraries and Java/JNI bindings.
5. Implement phone, code and optional two-step-password authorization.
6. Keep TDLib's database encryption key in secure Android Keystore-backed storage.

Never share OTPs, Telegram passwords, tokens, API hashes or encryption keys in chat.

## Current package status
This ZIP remains a GitHub-buildable local starter. It does not yet contain working Google OAuth, Drive API calls or Telegram TDLib binaries. Those integrations must be implemented and tested before the APK can be called cloud-connected.
