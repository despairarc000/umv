# Universal Media Vault

Local-first Android application for saving and rediscovering your authorized photos, videos and online references.

Share to UMV from another app, or choose a file directly. Media files are copied privately, URLs are bookmarks; attach a local copy if you have one. Browse, combine filters, view local media, shuffle eligible offline items and export an individual copy. No account or backend.

**UMV 0.4** separates **Library**, **Following**, and **Storage**. To keep your vault outside the app, choose **Storage → Create external vault** and select a parent in Documents or on an SD card. The verified folder preserves media, bookmarks, favorite/viewed flags, followed accounts, history and preferences. It also offers a [readable title and file index](docs/PORTABLE_VAULT.md). On reinstall, reselect the folder; no existing nonempty library is silently merged or replaced. A private working copy supports offline playback and search.

In **Following**, add a Facebook or Instagram profile plus a public RSS/Atom/JSON feed its publisher authorizes. Choose manual, roughly every 1/12/24 hours, or a custom 15 minutes to 7 days. **New-photo auto-save is off by default.** Enable it per feed only with permission: the next successful snapshot sets the starting point. Only new explicit, same-origin JPEG/PNG enclosures are eligible, on unmetered internet with a verified external destination. Existing posts are not bulk-downloaded. A profile link alone never enables timeline monitoring; Facebook friends-only material stays in Facebook, and public Instagram preview is text-only. See [Following and limits](docs/FOLLOWING.md).

**Library → More → Updates** identifies your install channel. Read the [safe update guide](docs/UPDATES.md) before installing; never uninstall an older vault to force a QA signing change.

Build requires JDK17, Gradle 8.10.2, Android SDK35, NDK27.2.12479018, stable Rust. Run `bash scripts/build-native.sh` then `gradle :app:assembleDebug :app:testDebugUnitTest :app:lintDebug`. Public CI publishes a compressed QA archive containing APK and verification receipt. The separate UMV QA app does not replace the original vault. Never uninstall your original UMV to fix a signing mismatch.

Read [requirements](docs/REQUIREMENTS.md), [architecture](docs/ARCHITECTURE.md), [QA status](docs/QA.md), and [prioritized roadmap](docs/ROADMAP.md).
