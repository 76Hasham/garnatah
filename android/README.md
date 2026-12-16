# Garnatah for Android

Native Android app (Java, no Google Play Services, no AndroidX) for the Garnatah cloud drive.
Android 8.0 (API 26) to Android 15+ (target API 35).

Build on Windows: `powershell -ExecutionPolicy Bypass -File build.ps1` -> `Garnatah-<version>.apk`

Keep `garnatah-release.jks` and `keystore.properties` safe and private: every future
version must be signed with the same key, or phones will refuse to update.

Stage 1: sign-in (with 2FA, 6 or 8 digits, recovery codes), My Drive / Recent / Starred / Trash,
search, list and grid with thumbnails, open files in viewer apps, download to Downloads/Garnatah,
share links, rename, star, trash/restore/delete, new folders, background resumable uploads
with notification, "Share to Garnatah" from other apps.
