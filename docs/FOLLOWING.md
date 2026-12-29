# Following and public previews

**Following a profile is not the same as subscribing to its posts.** The profile list is stored on this device. There is no UMV account, centralized watching service, hidden browser, login form or Facebook/Instagram session inside UMV. The ordinary vault continues to work offline.

| What you have | What UMV lets you do |
| --- | --- |
| Facebook profile URL | Save the profile and open it in Facebook or your browser. Sign in **there** using your own account. Facebook applies each post’s audience. Friend access is not API access and does not enable UMV alerts for friends-only posts. |
| Instagram handle, public post or Reel link | Save a profile, or use **More → Instagram preview** to request a text-only card from Meta. The network request is not anonymous to Meta. Embedding can be unavailable, limited, or refused; open the original for media. Stories, private accounts and profile enumeration are not supported by this preview. |
| A separate public RSS 2.0, Atom, or JSON Feed URL the publisher authorizes | Enter it alongside the saved profile and tap Refresh. The first successful check is a silent baseline. Later previously unseen stable IDs become unread. Background checks and notifications are separate opt-ins in Feed settings; Android schedules approximately hourly, not instantly. |
| A post in a supported public feed | Open its HTTPS link or save a bookmark with the ordinary vault intake. A bookmark is not a media download. |
| Only a profile URL, no publisher feed | Open manually. UMV does **not** infer a timeline, scrape, request session cookies or claim that updates are being monitored. |

A feed is not automatically verified as belonging to its listed profile. Use the publisher's own final HTTPS feed address. Do not paste passwords, token-bearing/unlisted feed URLs, or links from a private account. Redirects and private-network targets are not followed. The server sees your network address when you opt in. Only feed titles, links, stable IDs and refresh data are stored; enclosures are not retrieved. Checks have explicit limits (512 KiB, 250 items per response, 5,000 stored entries per profile); a full history produces a visible error rather than silently evicting and rediscovering old entries. Polling cannot detect an entry that appears and disappears between checks.

Turning off background checks or unfollowing stops future scheduled updates for that profile. Unfollow removes its Following history, not manually saved vault bookmarks. Notifications are generic, not a copy of a private post. Device delivery depends on Android permissions and battery policies. No automatic update installation, cleartext network, broad storage or login permissions are required.
