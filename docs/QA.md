# Manual QA checklist (not yet executed)
1. Install debug APK on ARM64 Android phone or x86_64 emulator. Launch, empty library and Add link work.
2. Share one image and a video from gallery; confirm toast, no full-storage permission, inspect after restart and airplane mode. Test repeated and multi-share, canceled/oversized file.
3. Share YouTube, Facebook, Instagram, TikTok and arbitrary link. Confirm source labels, safe original opening, unknown types and offline listing.
4. Verify image/video/both/all filters, source/date/favorite combinations, search, oldest/newest. Shuffle matching collection; walk forward/back, no repeats. Favorite persists.
5. Verify local video can play, seek and leaves playback when returning to library; check image scales and unknown link safely opens or reports failure.
6. Check CI tests, lint, APK artifact and all three native library ABIs. Run tagged release only after CI green.
Known gaps: no Android runtime tests yet; no metadata enrichment, online native playback, URL canonicalization, durable background imports, collections, or production signing. Large-library pagination not implemented.

## CI evidence
2026-12-22: [run 51075536043](https://github.com/despairarc000/umv/actions/runs/51075536043) passed Rust formatting/Clippy/tests, cross-compilation, Android unit tests, lint and debug APK assembly/upload on source commit 9088537228935ca486f67e32575386e000113e84. [APK artifact archive](https://github.com/despairarc000/umv/actions/runs/51075536043/artifacts/17554408420). Device tests still pending.
