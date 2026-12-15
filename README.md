# Opus for Android

Lightweight, ad-free **YouTube Music** player for Android (Android 5.0 API 21 → Android 15 API 35) with **Liquid Glass** UI, smooth full-screen **artwork afterglow**, **1080×1080 HD thumbnails**, synced lyrics, offline downloads, **Spotify Playlist Transfer**, and **built-in GitHub auto-updates**.

## Push to GitHub Without Overwriting PC Build (`main`)

Push to a dedicated **`android`** branch on `killnbro-ui/Opus`:

```powershell
git init
git checkout -b android
git add .
git commit -m "Add Opus for Android with in-app auto-updater"
git remote add origin https://github.com/killnbro-ui/Opus.git
git push -u origin android
```

## How In-App Auto-Updates Work

1. Bump `versionCode` and `versionName` in `app/build.gradle.kts` (e.g. `"1.0.1"`) and push to the `android` branch.
2. GitHub Actions automatically builds **`Opus-Android.apk`** and publishes release **`android-v1.0.1`**.
3. Every installed Opus Android app checks GitHub Releases on launch, pops up an **Update Available** dialog, downloads the APK in-app with a progress bar, and installs it in 1 tap.

> **Important for seamless in-place updates:** Set `OPUS_KEYSTORE_BASE64` (plus `OPUS_KEYSTORE_PASS`, `OPUS_KEY_ALIAS`, `OPUS_KEY_PASS`) once in **GitHub → Settings → Secrets and variables → Actions** so every release is signed with the same key.
