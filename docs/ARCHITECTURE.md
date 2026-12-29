# Architecture

UMV is a local-first Android app (Kotlin/Compose, SQLite, Coil, Media3). No account, backend, broad storage permission or general-purpose media scraper. The Rust JNI mixer computes a deterministic shuffle key; Kotlin is an equivalent fallback.

## Current feature boundaries

| Area | Source of truth |
| --- | --- |
| Android share and picker | `ShareActivity.kt`, `imports/ShareIntentAdapter.kt`, `imports/SharePlan.kt`, typed receipts and cancel/progress in `imports/Intake.kt` |
| Persistent library | `VaultStore.kt`, `VaultBlobStore.kt`, `MediaAvailability.kt` |
| Query and rediscovery | `LibraryQuery.kt`, `LibrarySession.kt`, `MediaRules.kt`, `native/src/lib.rs` |
| App composition and state | `MainActivity.kt`, `ui/VaultTheme.kt`, `ui/VaultViewModel.kt`, `ui/LibraryScreen.kt`, `ui/ViewerScreen.kt` |
| Social features | `tracking/` has a separate SQLite database, transactional feed snapshots and generation-checked writes; `viewer/` renders Meta text only, without a WebView. `SocialDestination.kt` routes Facebook and ordinary source links externally. [Scope and limits](FOLLOWING.md) |
| Updates and verification | `ui/UpdatesScreen.kt`, `scripts/verify-apk.py` and [release runbook](UPDATES.md) |
| Evidence | `app/src/test`, `app/src/androidTest`, [QA](QA.md), [.github workflow](../.github/workflows/android.yml) |

### Data

Schema v2 added nullable MIME and byte count without replacing v1 rows, media paths, IDs or favorite/viewed flags. The app stores private digest-named local copies; it stages a bounded streaming copy, flushes data, and uses the same-directory rename before updating SQLite. The file system and SQLite are not a single transaction: abandoned parts and untracked blobs are detected, retained rather than automatically destroyed. Retrying a known digest can repair a missing copy. File-path use is confined to the private media directory.

Availability distinguishes saved offline, bookmark (may need the internet in the original app), and missing local file. A shared link is never claimed to contain offline media. Users can attach a file they already have to a bookmark and export a copy through Android's document chooser. This is not automatic site download. Whole-vault persistence and restoration are separate operations in Storage. The app never reads media without an authorized content URI.

Intake batches distinguish saved, duplicate, restored, attached and failed records. A retained ViewModel handles rotation; after process loss the user can share remaining content again without promising expired grants can be retrieved. Intake has no persistent background job or permission re-acquisition. The separate Following subsystem uses JobScheduler only for explicitly enabled publisher feeds.

### Browse and playback

Keyset pages are ordered by added timestamp and stable ID. SQLite arguments are bound and wildcard search is escaped; non-ASCII case-folding is limited by the default SQLite LIKE behavior. Filesystem-backed availability is evaluated on candidates, not guessed from URL kind. Filtered shuffle materializes IDs only, evaluates each key once, and visits matching offline media without repeats. ViewModel owns session, import and load state; saved-media previews use local images or local video frame decoding and Media3. External originals open only on explicit user action.

## Release safeguards

The legacy app ID stays `com.umv.app`; development builds use separate `com.umv.app.qa` with label UMV QA. CI debug certificates may differ between jobs. Never ask a user to uninstall the existing vault to replace its APK. A same-package in-place upgrade requires the actual installed signing certificate and a verified same-sign build. A QA app has independent storage; Android extraction rules exclude private vault data from cloud backup and device-to-device transfer until a controlled backup/restore exists. This is not itself a migration of the installed user's vault. Export the user's copies by choice; whole-vault backup/restore remains a separate requirement. The permanent stable variant uses its own package `com.umv.app.stable`, a retained owner-controlled signer and monotonically increasing version code. A signed stable publication requires private project configuration; never use a throwaway signer as a substitute.

Network access is limited to opt-in public feeds, user-requested text previews and opt-in same-origin JPEG/PNG enclosures. Browsing the existing vault requires no network.

Build: Gradle 8.10.2, JDK17, AGP8.7.3/SDK35, NDK27.2.12479018 and Rust stable. Public CI verifies host tests, Rust and three ABI libraries, lint, QA package name and APK signing evidence; emulator tests are opt-in. Refer to QA for which checks actually ran.


### 0.4 boundaries

- `portable/`: SAF tree grant, public versioned [format](PORTABLE_VAULT.md), evidence-backed publication and empty-target restore. Both SQLite databases stay local and operate as rebuildable indexes; external revisions are immutable. Mutation signals are issued after committed local writes, coalesced off the UI thread, and reconciled on resume. Session cookies, HTTP validators, signed URLs with known secret parameters, device-specific paths and runtime leases are not portable. Network settings must be re-authorized after restoring.
- `vault.db` v3 adds a photo idempotency receipt. `following.db` v2 additively migrates individual scheduler slots, cadence, consent generations and bounded work state; a stale result cannot update a replacement account. Jobs share the existing non-exported FeedCheckJob service; this does not add collection permissions.
- `download/`: narrow source eligibility, unmetered connection, bounded transfer and decoding, then guarded staging/import. `ui/` and `tracking/` distinguish first-load skeletons from cached refreshing and failures. Library/Following/Storage use bottom navigation or a wider-screen rail.
