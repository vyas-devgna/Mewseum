# Mewseum for Android

Mewseum is a native Kotlin and Jetpack Compose photo and video library. It starts empty. You can skip setup, create your own cat profiles, and add photos and videos using Android's Photo Picker, Sharesheet, or camera. The launcher exposes Add memories and Favorites shortcuts. The optional Mimi home-screen widget uses app artwork.

## Build

Install JDK 17 or newer, Android SDK Platform 37.1, and Build Tools 37.0.0. Set `ANDROID_HOME` or configure the SDK in Android Studio. The minimum device version is Android 9 (API 28). The app currently targets API 36.

```sh
cd android
./gradlew lintDebug testDebugUnitTest assembleDebug
```

APK files are in `app/build/outputs/apk/debug/`. Use `arm64-v8a` on most current phones and `x86_64` on a matching emulator. These are debug-signed development builds. The Gradle wrapper, AndroidX versions and Room schema are committed.

## Library and backups

The database and app-owned originals are private. Imports stream into temporary storage, validate the original, and deduplicate with SHA-256. Cached thumbnails can be regenerated. Photos retain their original bytes, and video playback starts paused. Retain your own ZIP backup before uninstalling or deleting app data.

Settings can restore Mewseum ZIP v1 or create a complete backup. To export part of the gallery, long-press a memory, select items and tap **Export ZIP**. An archive contains original media and metadata. Pick a destination you trust.

A smart album combines its rules with explicit additions and exclusions. Removing an album, a membership, or a cat profile preserves the originals. Removing an item from the library deletes Mewseum's copy.

## Optional intelligence

Enable local intelligence in Settings after installing. The Android pack downloads 88,382,759 bytes from a fixed, revision-pinned public source. The pack contains TinyCLIP 39M/19M Q8 weights and the matching tokenizer. The app checks byte counts and SHA-256 before activation. Model files are separate from app resources. Indexing and visual search run on the device with ONNX Runtime. Videos contribute a poster frame. Curated tag suggestions can be accepted or dismissed. Cat identity is assigned by the user.

The Android build fetches the two public files from the pinned Hugging Face origin. Existing PWA Cloudflare asset routes and the Pages deploy are independent of the Android build. Photos, captions, search strings, tags and embeddings stay on the device during indexing and search.

## Artwork

The Android welcome illustration, Mimi poses and launcher art are bundled locally. Mimi has a transparent idle GIF, a still alternative and a touch reaction. The widget shows static Mimi art. See [art provenance](art/PROVENANCE.md) for the generation and encoding details.
