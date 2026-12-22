# UMV project map
Repository: despairarc000/umv. Initial MVP source locations:
- app/src/main/AndroidManifest.xml — share targets, launcher.
- app/src/main/java/com/umv/app/ShareActivity.kt — import dispatch.
- VaultStore.kt — SQLite and app-private copy/hash.
- MediaRules.kt — URL validation/source and type, JNI wrapper.
- MainActivity.kt — Compose list, filters, playback, shuffle.
- native/src/lib.rs — native shuffle key.
- scripts/build-native.sh and .github/workflows/android.yml — native ABI build and CI.
- docs/ — requirements, architecture and QA.
Verification: map generated from planned initial source tree; build/runtime pending.
