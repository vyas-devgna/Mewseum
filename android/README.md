# Mewseum for Android

Mewseum is a native Kotlin and Jetpack Compose photo and video library. It starts empty. You can skip setup, create your own cat profiles, and add photos and videos using Android's Photo Picker, Sharesheet, or camera. The launcher exposes Add memories and Favorites shortcuts. Mimi and a favorite photo can live on your home screen.

## Build

Install JDK 17 or newer, Android SDK Platform 37.1, and Build Tools 37.0.0. Set `ANDROID_HOME` or configure the SDK in Android Studio. The minimum device version is Android 9 (API 28). The app currently targets API 36.

```sh
cd android
./gradlew lintDebug testDebugUnitTest testDebugScreenshotTestDefaultTestSuite assembleDebug assembleRelease
```

APK files are in `app/build/outputs/apk/debug/`. Use `arm64-v8a` on most current phones and `x86_64` on a matching emulator. These are debug-signed development builds. The Gradle wrapper, AndroidX versions and Room schema are committed.

The release task builds an unsigned APK when no key is configured. To use an existing release key, supply
`MEWSEUM_KEYSTORE`, `MEWSEUM_KEYSTORE_PASSWORD`, `MEWSEUM_KEY_ALIAS`, and `MEWSEUM_KEY_PASSWORD`
through the environment or Gradle user properties outside this repository.

## Appearance

Mewseum opens in light mode. Choose Dark or System in Settings. The floating navigation frosts the artwork that scrolls behind it and uses a translucent finish on older Android versions. Mimi follows tabs and finger movement and responds to taps and double-taps. Touch and hold her to pick her up. Drop her on a photo, card, row, or heading, and she sits on its top edge and moves with it as you scroll. A soft ledge marks where she will land. She dozes off after about 14 seconds without a touch, or about 8 seconds late at night. Reduced motion keeps her seated. Settings can hide Mimi entirely. See the [interface rationale](DESIGN.md).

## Design catalog

Open the catalog on a device with the debug build:

```sh
adb shell am start -n app.mewseum/.core.design.DesignCatalogActivity
```

The screenshot suite captures light and dark, regular and 200% text, and left-to-right and right-to-left
layouts. To refresh the reference images when making intentional design changes, run
`./gradlew updateDebugScreenshotTestDefaultTestSuite` and review the diffs.

## Library and backups

**Find cats on this phone** reviews the images and video thumbnails Android lets Mewseum see.
The scan runs locally. Results are grouped by month, and originals are copied into the museum
only after you choose **Add all** or **Add selected**. You can change or limit access in the scan screen.

The database and app-owned originals are private. Imports stream into temporary storage, validate the original, and deduplicate with SHA-256. Cached thumbnails can be regenerated. Photos retain their original bytes. The full-screen viewer opens videos inline, loops clips up to 10 seconds, and offers an autoplay switch in Settings. Retain your own ZIP backup before uninstalling or deleting app data.

Open Settings to back up your museum or restore a backup. The archive remains compatible with the web app. To export part of the gallery, long-press a memory, select items and tap **Export ZIP**. An archive contains original media and metadata. Pick a destination you trust.

A smart album combines its rules with explicit additions and exclusions. Removing an album, a membership, or a cat profile preserves the originals. Removing an item from the library deletes Mewseum's copy.

## On-device organization

Smart features start on for a new museum. Turn them off at any time in Settings. Upgrades retain the previous setting. The first build fetches digest-pinned public assets. The APK contains the three ONNX models and tokenizer, and the app has no Internet permission. The ONNX weights are mapped from the installed APK.

| Model | Job |
| --- | --- |
| [TinyCLIP 39M/19M Q8](https://huggingface.co/onnx-community/TinyCLIP-ViT-39M-16-Text-19M-YFCC15M-ONNX/tree/3db5c5bb7947742868eaa7aa12ea4649f9d4f082) | Finds scenes and proposes tags. |
| [SSD MobileNet V1 INT8](https://huggingface.co/onnxmodelzoo/ssd_mobilenet_v1_12-int8/tree/929618539097dbeb779c13aed75dfe346d016d48) | Locates cats in photos and video posters. |
| [DINOv2 Small Q8](https://huggingface.co/Xenova/dinov2-small/tree/c2bb04a51fab207c420665f1946016107bffc701) | Describes cropped cats for suggested groups and matching to confirmed profiles. |
| [Bundled ML Kit Latin text recognition](https://developers.google.com/ml-kit/vision/text-recognition/v2/android) | Makes text visible in photos searchable. |

Search combines names, captions, tags, and text found in photos with visual matches. A date, named cat, favorite, or video filter also applies to visual matches. Cat groups are suggestions. Select the correct photos and name a new profile or add matches to an existing one. Models and indexes do not enter backups. Automatically processed video content is limited to its poster frame.

## Artwork

The Android welcome illustration, Mimi poses and launcher art are bundled locally. Mimi has a transparent idle GIF, a still alternative and a touch reaction. The widget shows static Mimi art. See [art provenance](art/PROVENANCE.md) for the generation and encoding details.

## Library timeline

The timeline has Days, Months, and Years. Pinch to change the number of columns or choose a view from Library options. Switch between All and Favorites without leaving the timeline. Add opens Android’s photo picker, camera, local cat scan, or backup restore.

## Full-screen viewer

Swipe sideways to page, up for information, or down to close a photo. Tap to hide or show the controls,
and double-tap or pinch to zoom. The [Telephoto](https://github.com/saket/telephoto/tree/7acc50f01e84d4ba41d2ef501a706986321653cf)
and [Coil](https://github.com/coil-kt/coil/tree/3.6.3) viewer renders local images with tiles at high
zoom. Touch and hold a photo to start a sticker, or choose **Make sticker** in its menu.

## Photo studio and widgets

Open a photo and choose **Photo studio** for a basic edit, a transparent sticker, a softly blurred background, or enhancement for a small photo. Sticker and portrait previews use the subject you tap. Edits save a separate copy. The [MobileSAM](https://github.com/ChaoningZhang/MobileSAM) encoder and mask decoder and [Real-ESRGAN x2plus](https://github.com/xinntao/Real-ESRGAN) are bundled with the other models. The APK has no Internet permission.

Add **Mimi companion** from the launcher’s widget picker to pet Mimi. Choose **Favorite photo** to display a favorite on your home screen. Tap it to open that memory.
