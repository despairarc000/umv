# Universal Media Vault

Local-first Android application for saving and rediscovering your authorized photos, videos and online references.

Share to UMV from another app, or choose a file directly. Media files are copied privately, URLs are bookmarks; attach a local copy if you have one. Browse, combine filters, view local media, shuffle eligible offline items and export an individual copy. No account or backend.

UMV separates **Library**, **Following**, and **Storage**. To keep your vault outside the app, choose **Storage → Create external vault** and select a parent in Documents or on an SD card. The verified folder preserves media, bookmarks, favorite/viewed flags, followed accounts, history and preferences. It also offers a [readable title and file index](docs/PORTABLE_VAULT.md). On reinstall, reselect the folder; no existing nonempty library is silently merged or replaced. A private working copy supports offline playback and search.

**0.5: enter one account or publisher address.** Open **Following**, enter an Instagram `@name`, a Facebook `fb:name`, an official profile link, or a publisher’s HTTPS address, then tap **Find**. A public Instagram link gets an inline text preview if Meta supplies one; Facebook opens in its own app/browser. A publisher’s supported feed (or a site that advertises one) shows entries immediately, with more cached entries available as you scroll. A preview is **not a post list**. You do not have to paste a separate RSS address to save or open a social profile.

**Checks and downloads are optional.** On a connected publisher feed select **Settings** for manual, roughly every 1/12/24 hours, or 15 minutes to 7 days. Photo saving is a separate opt-in for future authorized, same-origin JPEG/PNG enclosures on unmetered internet and a verified external destination. First snapshots and reading older saved entries do not trigger alerts or photo downloads. No personal/private social timelines, stories, videos, or entire-account archives are copied. See [Following, supported sources, and limits](docs/FOLLOWING.md).

**Library → More → Updates** identifies your install channel. Read the [safe update guide](docs/UPDATES.md) before installing; never uninstall an older vault to force a QA signing change.

Build requires JDK17, Gradle 8.10.2, Android SDK35, NDK27.2.12479018, stable Rust. Run `bash scripts/build-native.sh` then `gradle :app:assembleDebug :app:testDebugUnitTest :app:lintDebug`. Public CI publishes a compressed QA archive containing APK and verification receipt. The separate UMV QA app does not replace the original vault. Never uninstall your original UMV to fix a signing mismatch.

Read [requirements](docs/REQUIREMENTS.md), [architecture](docs/ARCHITECTURE.md), [QA status](docs/QA.md), and [prioritized roadmap](docs/ROADMAP.md).
