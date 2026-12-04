# Mewseum for Android

A private collection for cat photos and videos. Mewseum is a native Kotlin and Jetpack Compose Android app with cat profiles, albums, favorites, ZIP backups, and optional on-device visual search. Fresh installs start empty, and setup is skippable.

- [Mewseum on the web](https://vyas-devgna.github.io/Mewseum/) has Android distribution links and a browser-library export.
- [Build and install Android](android/README.md) covers the Gradle wrapper, Android versions, and APKs.
- [Android CI builds](https://github.com/vyas-devgna/Mewseum/actions/workflows/android.yml) provides debug APK artifacts for signed-in GitHub users.

## Move an existing browser library

Open the Mewseum website from the same browser and profile that holds your saved memories. Select **Export my web library**. On Android, open **Settings → Restore ZIP backup** and pick the downloaded ZIP. Your browser library remains available for export from that browser.

The Pages build publishes the Android page and ZIP export. The previous React/PWA source stays in the repository to preserve the ZIP contract and its tests. The [handoff](docs/ANDROID_NATIVE_HANDOFF.md) records the old web checkpoint. The [deployment docs](docs/deployment.md) describe how Pages retires its service worker.

## Privacy

Personal media, metadata, and search stay on the device. Cloudflare may deliver public pinned assets. The Android app’s optional model is fetched from a pinned public origin and runs locally.
