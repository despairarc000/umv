# Universal Media Vault
Local-first Android application for saving and rediscovering images, videos and online posts.

Share to UMV from another app. Files are copied privately; URLs are retained as bookmarks and opened in their original app/browser. Filter or shuffle your saved library. No accounts or backend.

Build requirements: JDK 17, Gradle 8.10.2, Android SDK 35, NDK 27.2.12479018, stable Rust. Run `bash scripts/build-native.sh` then `gradle :app:assembleDebug :app:testDebugUnitTest :app:lintDebug`. GitHub Actions publishes debug APK artifacts on pushes and tagged debug releases (not production-signed).

See [requirements](docs/REQUIREMENTS.md), [architecture](docs/ARCHITECTURE.md), and [manual QA](docs/QA.md).
