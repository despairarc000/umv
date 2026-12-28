# Verification and release checklist

## Last verified pre-upgrade APK

2026-12-22: [run 51075536043](https://github.com/despairarc000/umv/actions/runs/51075536043) passed Rust format/Clippy/tests, all three ABI native builds, Android unit tests, lint, debug APK assembly and artifact upload at source commit 9088537228935ca486f67e32575386e000113e84. [Archive](https://github.com/despairarc000/umv/actions/runs/51075536043/artifacts/17554408420). This is the original app, not the upgrade; its device QA is not recorded.

## 0.2 upgrade

Independently compiled non-Compose sources and test sources with Kotlin 2.0.21 and official Android API 35 stubs; all **41/41 JVM JUnit tests passed** across MediaRules, blob storage, library query/session, share plan, intake summary and intake batch. A second, real Gradle 8.10.2/JDK17/SDK35 build independently compiled the full Compose application and Android test sources, and passed the same 41/41 unit tests (7 suites; no skips/failures). Local merged manifest confirmed com.umv.app.qa with no Internet or broad storage permission; dependency ACCESS_NETWORK_STATE and the generated signature receiver permission are present. These checks do not establish phone behavior or native linking. The final signed local fallback APK was 13,201,097 bytes (SHA-256 8f3fdeed5db99def46eee63bd247c9db0511aedaf52cf58f69b7e57425ed6287); it is not the full JNI-enabled release artifact. Integration caught and corrected two nested Compose receiver errors and a Kotlin property setter collision before publication.

Instrumented tests in `app/src/androidTest` use a disposable directory and a test-only synthesized PNG provider. They exercise v1 database/file preservation, reference persistence and invalid import rejection, content-copy durability after the source becomes unavailable, duplicate and missing-file repair. No real user files are touched. The test provider is present only in the test APK, not the distributed QA application. These instrumentation sources independently **compile successfully** against official API 35 stubs and exact AndroidX test runner/monitor/JUnit APIs; their runtime execution is pending. Actual transient URI grant revocation, full Activity recreation and physical playback remain device tests; compile success alone cannot prove them.

| Check | Evidence/status |
| --- | --- |
| JVM suites | 41/41 passed by independent local compiler/JUnit run |
| Android application compile, lint and local packaging | Final Gradle run: 58 tasks, BUILD SUCCESSFUL; 0 lint errors, one available-version warning for the pinned AndroidX test runner (1.6.2). Local Kotlin-fallback QA APK assembled and its package, signer v1/v2, alignment, SHA and permissions verified. The app-native Rust ABI libraries were not built locally; full native CI subsequently passed for the published QA artifact (see below). |
| Android test APK compilation and emulator | Fixture sources compile independently and via actual Gradle; hosted Android test APK assembly passed. Android runtime pending. Use workflow dispatch with run_emulator_tests=true if hosted KVM is available |
| Physical Android | Pending test by owner |

## Verified full-native QA artifact

2026-12-28: [hosted run 52235430920](https://github.com/despairarc000/umv/actions/runs/52235430920) completed successfully for exact source commit `84277acb5d7b7762f489982681c13627d67373d4`. Rust formatting, Clippy and tests, native cross builds, Gradle Android unit/lint, app and instrumented test APK assembly, QA package/three native ABIs/alignment/signature/checksum/permissions and artifact upload all succeeded. The emulator instrumentation step was explicitly skipped (opt-in); physical Android remains unverified.

[Download compressed UMV QA APK and verification receipt](https://github.com/despairarc000/umv/actions/runs/52235430920/artifacts/18026465765). GitHub archive size: 12,868,750 bytes; SHA-256 of **archive**: `6a80c091ce954ec2393d26a43c5c1cb8ac137caf4b2088b24d5654fe9c53de71`; expires 2027-03-28. The archive's receipt identifies exact inner APK SHA-256, signing certificate and source commit. The local fallback's checksum above is **not** the checksum of the published native APK.

## Disposable QA device checklist

1. Install **UMV QA** alongside original UMV; never uninstall original. Fresh empty library, browse/filter sheet, and Add work; test both portrait and landscape layouts.
2. From Gallery/Files, share a self-created image and short video; verify typed offline receipts, original source intact, exact bytes and playback after source permission ends, restart and airplane mode. Share repeats and mixed image/video batches. Rotate during import, cancel remainder, test invalid/empty/oversized input and low-storage with synthetic fixtures; no false success and no duplicate row.
3. Share public reference URLs or a test URL. Ensure every bookmark clearly remains link-only until the user attaches an authorized local file; duplicate attachment must not create an extra logical copy or replace existing different data. No account, scraping or credentials.
4. Combine source/date/type/favorite/unopened/availability filters and escaped literal search; open and shuffle large libraries. Shuffle complete eligible offline IDs once, even beyond the first page. Ensure back/forward navigation preserves order and viewed/favorite flags.
5. Test local photo zoom, local video seek/rotation/background/return, and missing or undecodable-media fallbacks. If a copy is missing, source link and explicit repair remain usable; export with a chosen destination and compare bytes.
6. Check assembled APK metadata receipt: app ID com.umv.app.qa, expected source commit, all three libumv_core.so ABIs, verified signer/cert, SHA-256 of *APK* (not GitHub archive), no Internet or broad-storage permission. Compressed archive contains the APK and its receipt.

No device test may erase ordinary vault data. A successful QA app install is not proof of in-place migration or restoration of someone else's debug vault.
