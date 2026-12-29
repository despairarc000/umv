# UMV project map
Repository: despairarc000/umv. Start with README, docs/ARCHITECTURE.md, docs/QA.md and docs/ROADMAP.md.
- app/src/main/AndroidManifest.xml — share targets, launcher, local-first privacy.
- ShareActivity.kt, imports/ — typed shared or chosen-media intake.
- VaultStore.kt, VaultBlobStore.kt, MediaAvailability.kt — persistent rows, digest copy and migration.
- LibraryQuery.kt, LibrarySession.kt, MediaRules.kt — paging, filtering, shuffle and URL validation.
- ui/ and MainActivity.kt — Compose screens and lifecycle-retained state.
- app/src/test and app/src/androidTest — actual unit tests and Android test fixtures.
- native/src/lib.rs, scripts/build-native.sh, .github/workflows/android.yml — JNI build and CI/QA archive.
Evidence and status: docs/QA.md. No unverified device result is promoted to working functionality.

0.3: see `docs/FOLLOWING.md` for social privacy/product limits and `docs/UPDATES.md` for channel identities, non-destructive upgrades and distribution. Feed database/job are in `tracking/`, not VaultStore. The release verifier and regression tests live under `scripts/`, and `viewer/` handles opt-in external preview metadata.

0.4: begin in **Storage** for the external vault. Read `docs/PORTABLE_VAULT.md` (format, index and safety), `docs/FOLLOWING.md` (timers and permission boundary), and `docs/QA.md` before interpreting tests. Code: `portable/`, `tracking/`, `download/`. See `diary/0004.md`.

0.5: account source routing and support table: `docs/FOLLOWING.md`; UI: `tracking/FollowingScreen.kt` and `viewer/`; source resolution: `tracking/AccountLookup.kt`, `tracking/PublisherSources.kt`, `tracking/FeedClient.kt`; local paging: `TrackingStore.postPage`; portable identity: `portable/Catalog.kt`. See `diary/0005.md` and the current source commit’s Actions run for verified results.
