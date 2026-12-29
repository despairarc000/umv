# Universal Media Vault

Local-first Android application for saving and rediscovering your authorized photos, videos and online references.

Share to UMV from another app, or choose a file directly. Media files are copied privately, URLs are bookmarks; attach a local copy if you have one. Browse, combine filters, view local media, shuffle eligible offline items and export an individual copy. No account or backend.

**UMV 0.3:** Tap **More → Following** to save a Facebook/Instagram profile and, optionally, subscribe to an independent public feed its owner publishes. Refresh once for a silent baseline; later feed entries can produce unread badges and opt-in notifications. This does **not** monitor a Facebook or Instagram timeline. Facebook opens in its own app/browser using your existing login; post visibility is decided by Facebook. UMV never sees the password, cookies or friends-only posts.

**More → Instagram preview** opens a user-initiated *text-only* preview for eligible public links, with an **Open on Instagram** fallback. It is not an anonymous story viewer, media downloader or full profile gallery. **More → Updates** shows your installed channel and opens the appropriate project page. See [Following and previews](docs/FOLLOWING.md) and [safe updates](docs/UPDATES.md) before installing over a previous version.

Build requires JDK17, Gradle 8.10.2, Android SDK35, NDK27.2.12479018, stable Rust. Run `bash scripts/build-native.sh` then `gradle :app:assembleDebug :app:testDebugUnitTest :app:lintDebug`. Public CI publishes a compressed QA archive containing APK and verification receipt. The separate UMV QA app does not replace the original vault. Never uninstall your original UMV to fix a signing mismatch.

Read [requirements](docs/REQUIREMENTS.md), [architecture](docs/ARCHITECTURE.md), [QA status](docs/QA.md), and [prioritized roadmap](docs/ROADMAP.md).
