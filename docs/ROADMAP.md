# UMV development sequence

## Current slice: portable vault (0.4)

**Implemented:** external structured archive and verified empty-only restore; human-readable index; per-feed manual/1h/12h/24h/custom checks and opt-in direct photo saving; three top-level destinations. [Format and recovery](PORTABLE_VAULT.md) · [Following](FOLLOWING.md) · [verification](QA.md). Prior 0.2/0.3 entries below are historical.

**Next evidence:** exercised OS tree-picker/provider matrix including removable SD and constrained free space; timed delivery/reboot on a disposable physical phone; user-controlled same-key stable upgrade rehearsal. Do not replace QA signers or clear a real vault. Tagging/collections, optional media types with explicit permissions and better archive retention tools remain distinct future work.

## Current slice: usable local vault

The 0.2 slice prioritizes keeping actual authorized photos/videos offline rather than presenting bookmarks as completed files. Shared files and the document chooser use the same typed intake pipeline. Explicit offline/online/missing state, attach/repair/export, pagination, filtered sessions, cancellation and recovery behaviors are implemented; [QA](QA.md) defines evidence and outstanding checks.

## 0.3: opt-in Following, launcher and safe distributions

Source implements local Facebook/Instagram profile lists, independent public publisher feeds (silent baseline, unread state, optional approximate-hourly checks and notifications), user-initiated Meta text previews and external profile opening. It also adds a channel-specific Updates screen, stable release verification, an adaptive/themed icon and a narrower database projection for offline shuffle. See [Following](FOLLOWING.md), [updates](UPDATES.md) and [QA](QA.md). There is no private-timeline polling or anonymous social media downloader.

## 0.5: account-first Following

One action now requests the eligible Instagram preview, opens a saved Facebook pointer, or discovers a publisher’s actual feed. Social display and feed subscriptions are deliberately different sources. See [the support matrix and developer research](FOLLOWING.md). The portable catalog, rebuildable local cache and readable index support standalone publishers. Ship and test the current sources before adding provider integrations. The candidate for a real Instagram media grid is the official, permissioned professional-account API, not an unsupported fallback for arbitrary private/social profiles.

## Next gated batches

1. **Validate user workflow**: finish CI and exact APK evidence, then device matrix (share permissions/rotation, low-storage, mixed batch, media viewing, accessibility). Fix observed issues before broader feature work.
2. **Data protection**: complete user-driven backup/export of metadata and blobs, restore verification, storage dashboard, explicit trash and revision-safe cleanup. Establish a stable owner-controlled signing key and prove same-sign upgrades on a test installation. The current copy export is not a whole-vault backup.
3. **Authorized import expansion**: direct import of public, permissioned file URLs only if authorization, transfer-size/MIME checks and user-controlled connectivity behavior can be validated; sites that provide only share URLs remain honest bookmarks. No protected downloads, credential scraping, DRM circumvention, or unsupported promises. Keep metadata and file availability independent.
4. **Organization and rediscovery**: collections/tags, notes, archive, bulk actions, stored filters, timeline, configurable timed shuffle and playback history. Benchmark large libraries and low-end device memory.
5. **Optional improvements**: richer viewer controls, accessibility, optional biometric privacy, user-requested on-device OCR and similarity. Evaluate offline-only baseline before optional sync.

Keep GitHub as the durable source of truth. Read architecture and the latest QA/diary checkpoint before starting a new batch. Record what changed, which test actually ran, its exact scope and known gaps; avoid repeated investigations when evidence already exists.
