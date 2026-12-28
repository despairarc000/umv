# Universal Media Vault

Local-first Android application for saving and rediscovering your authorized photos, videos and online references.

Share to UMV from another app, or choose a file directly. Media files are copied privately, URLs are bookmarks; attach a local copy if you have one. Browse, combine filters, view local media, shuffle eligible offline items and export an individual copy. No account or backend.

Build requires JDK17, Gradle 8.10.2, Android SDK35, NDK27.2.12479018, stable Rust. Run `bash scripts/build-native.sh` then `gradle :app:assembleDebug :app:testDebugUnitTest :app:lintDebug`. Public CI publishes a compressed QA archive containing APK and verification receipt. The separate UMV QA app does not replace the original vault. Never uninstall your original UMV to fix a signing mismatch.

Read [requirements](docs/REQUIREMENTS.md), [architecture](docs/ARCHITECTURE.md), [QA status](docs/QA.md), and [prioritized roadmap](docs/ROADMAP.md).
