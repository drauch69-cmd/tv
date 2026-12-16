# StreamLink Next — feature checklist

Every feature of the current Sports app, so nothing is lost in the rebuild. Built from `docs/ARCHITECTURE.md`,
`docs/DECISIONS.md` and the five-role review (2026-12-16).

**Status in Sports today:** ✅ checked on the TV · ◻ built, not checked on the TV · ✖ known broken / open ·
✂ cut or changed for Next (see `PLAN.md`).
**Phase** = when Next gets it (see `PLAN.md`). **Next** column: ◻ built (not checked on the TV), "part" = partly built, `TV ✅` once the user
has checked it in Next.

Every row's TV check is what the user looks for. Report lines are quoted when they prove it.

## 1. Sending and input

| Feature | Sports | Phase | TV check | Next |
|---|---|---|---|---|
| Phone page served by the TV (port 8080/8081), QR code on the TV | ✅ | 1 | Scan the code, page opens | ◻ |
| Requests only from local addresses (`HostCheck`) | ◻ | 1 | Page still works from the phone | ◻ |
| Pairing PIN for the phone page (new) | — | 1 | First visit asks for the PIN shown on the TV | ◻ |
| Paste a link → play | ✅ | 1 | Link plays | ◻ |
| Save a page as a list (add) | ✅ | 2 | New list shows its games | ◻ |
| One box that tells a single link from a list page, asks "Play now / Save as list" (new) | — | 2 | Both choices work | ◻ part (two buttons on the phone; no automatic guess) |
| Phone remote: pause, go live, stop, open site's player | ✅ | 1 | Each button acts on the TV | ◻ part (no site's player button) |

## 2. Lists and sites

| Feature | Sports | Phase | TV check | Next |
|---|---|---|---|---|
| List reader in a hidden browser (`list-extract.js`, learned shapes, structure only) | ✅ | 2 | Your lists show games, times and Live marks | ◻ |
| Quick reads (download only, browser as fallback; per-site verdict) | ✅ | 2 | "quick way" lines, reads under 2 s | ◻ |
| Data-file recipes (reedstreams, ntv, streamfree) | ◻ | 2 | "data file" lines with events | ◻ |
| "Show more" pressing (`list-expand.js`) | ◻ | 2 | "pressed N 'show more'" on a long page | ◻ |
| One reader for the app, one queue; pauses during video | ◻ | 2 | No stutter while playing; lists fresh after | ◻ |
| Back-off for failing lists; skip lists with nothing on | ◻ | 2 | "holding" / "skipped" lines | ◻ |
| Several sports per list (tags) | ◻ | 2 | Games land under each tagged league | ◻ |
| Ranks by site; site groups on the phone | ◻ | 2 | Best-ranked site's stream is first | ◻ (rank control on the phone built 2026-12-16, not TV-checked) |
| Rename a list; edit a list's address | ◻ | 2 | Name / games update on the TV | ◻ part (rename on phone; address by API only) |
| Remove a list | ✅ | 2 | List gone everywhere | ◻ |
| Site times with no zone read via recipe `zone` | ◻ | 2 | Kickoff times right on Buffstreams-type sites | ◻ |
| Site moves: **suggest only** on the phone (was automatic) | ✂ (✖ moved wrong twice) | 3 | Suggestion shows; nothing moves until accepted | ◻ (redirect seen while reading; no search for a new address) |
| "Not working" mark for a site (Remove / Keep) | ◻ | 3 | Shows after days of failures | ◻ (phone page) |
| Offline marks (dead event for 15 min) | ◻ | 2 | "Offline" badge, sorted last | ◻ (list screen) |
| strikeout list shows games, not footer links | ◻ | 2 | NFL games under dates | |

## 3. Scores and games (ESPN)

| Feature | Sports | Phase | TV check | Next |
|---|---|---|---|---|
| ESPN scores: NFL, college football, NBA, college basketball | ✅ (NFL/NBA), ◻ (college) | 2 | Scores on cards | ◻ |
| Today first, college basketball last; next two days for schedules | ◻ | 2 | Home fills fast | |
| Quick score checks around kickoff | ◻ | 2 | Home fills within ~30 s of kickoff | |
| Matching list titles to games (both teams, structure only), matches kept across updates and restarts | ✅ | 2 | Right score on the right game | ◻ part (matches not kept across restarts) |
| Status from ESPN (Live / Final / Postponed), site marker ignored when matched | ◻ | 2 | Badges agree with the score | ◻ |
| Sport folders: Live now / Today / Tomorrow / Final, "All games" toggle, "Other" | ✅ (NBA tile) | 2 | Browse a league | ◻ |
| League page in the Sports layout: mirrored rows, side photo card, re-read header, hint | ✅ | 4 | Looks like Sports' league page | ◻ (built 2026-12-16, not TV-checked) |
| 24/7 channels tile | ✅ | 2 | Channels open | ◻ |

## 4. Home

| Feature | Sports | Phase | TV check | Next |
|---|---|---|---|---|
| Featured card (photo, logos, score, status), focused on start | ◻ | 2 (look in 4) | Card shows the best live game | ✅ (Lab build 366, TV-checked 2026-12-16) |
| Excitement ordering + flame ("heating up"), stickiness rules | ◻ | 4 | Card doesn't switch too eagerly; flames on close games | ✅ (Lab build 366, TV-checked 2026-12-16) |
| Underdog "upset" rule (football) | ◻ | 4 | Flame on a big underdog within a score | ◻ (built 2026-12-16, not TV-checked) |
| Live games row, RedZone first (2+ NFL live) | ✅ (row), ◻ (RedZone rule, agent's choice) | 2 | RedZone first on Sunday | ◻ |
| Games show before their streams ("Finding streams…") | ◻ | 2 | Cold start fills home in a few seconds | |
| Leagues row; Your lists row (replaces the Lists screen) | ✅ | 2 | Tiles open Browse | ◻ |
| Recent (max 4) | ✅ | 2 | Last plays listed | ◻ |
| Loading screen until games are drawn (cap 15 s) | ◻ | 2 | No empty home on start | ◻ |
| Loading screen on a stale return (scores > 15 min old) | ◻ | 2 | After days away, fresh home | |
| Home updated quietly while a stream plays | ◻ | 2 | Home current right after Back | |
| Logos from ESPN, cached | ✅ | 2 | Logos on cards | ◻ |
| Sport photos (upload, focus point, fade sliders) | ◻ | 4 | Photo framed as on the phone | ✅ (Lab build 366, TV-checked 2026-12-16) |
| City photos (Unsplash), Next photo, credit | ◻ | 4 | Photo of the game's city | ✅ (Lab build 366, TV-checked 2026-12-16) |
| Demo games (phone checkbox) | ◻ | 4 | Made-up games fill home | ◻ |
| Options sheet (send a link, updates, head start, close, QR) | ◻ | 2 | Sheet opens from the top bar | ◻ (one Options button; update button shows only when ready) |
| Favourite teams first (new) | — | 4 | Favourite's game leads | ✅ (Lab build 366, TV-checked 2026-12-16) |
| Continue watching from the featured card (new) | — | 4 | One press resumes a live game | ◻ (built 2026-12-16, not TV-checked) |

## 5. Finding the stream

| Feature | Sports | Phase | TV check | Next |
|---|---|---|---|---|
| Hidden, muted browser; popups and redirects blocked | ✅ | 1 | No popups on the TV | ◻ |
| Start button press (`player-start.js`), player taps (biggest landscape frame, chat frames lose) | ✅ | 1 | Stream found on tap-to-play sites | ◻ (built 2026-12-16, not TV-checked) |
| Playlist spotting by path; hidden inside other requests (8 s wait for the signed copy) | ✅ | 1 | Stream found | ◻ |
| Possible playlists by word and by repeating requests (checked by content) | ✅ (list2), ◻ (repeating) | 1 | Disguised playlists play | ◻ (built 2026-12-16, not TV-checked) |
| Empty player box → press source button 1, then 2 | ◻ | 1 | "pressing source button" line | ◻ (built 2026-12-16, not TV-checked) |
| Throwaway popup windows (sites that test popups) | ◻ | 1 | ntv plays with no sandbox message | ◻ (built 2026-12-16, not TV-checked) |
| Checker: referers (page/player host first), origin, 404 = gone, refused = not played | ✅ | 1 | Only working streams play | ◻ |
| Engine restart when the server gives no answer | ◻ | 3 | "answers after the restart" | ◻ (silent playlist before the picture) |
| Early finish (a checked master playlist ends the search) | ✅ | 1 | Picture under ~10 s | ◻ |
| Remembered address (24 h) | ✅ | 1 | "last address still works" ~2 s | ◻ |
| Learned habits per site + shipped habits in recipes | ✅ | 2 | "Using what worked last time" | |
| Server memory (referer, engine) | ◻ | 2 | Fewer tries per server | ◻ part (referer) |
| Head start on focus (prefetch) | ✅ | 2 | Faster start from a focused card | ◻ |
| Prewarm next candidate on the loading screen | ◻ | 3 | Instant switch after a failure | |
| Page's own numbered sources ("· this site") | ◻ | 2 | Extra entries in Sources | ◻ |
| Other sites' streams for the same game ("· other site") | ✅ | 2 | Entries in Sources | ◻ |
| AdScore bot check allowed (posamari) | ◻ (✖ still fails on the VPN) | 2 | strikeout stream found, or site's player offered | |
| DRM licence sniffing (strikeout `cenc.mpd`) | ✂ dropped | — | DRM site offers the site's player | |
| Frame notes when nothing found | ◻ | 1 | "Frame <host>" lines on a miss | |

## 6. Playing

| Feature | Sports | Phase | TV check | Next |
|---|---|---|---|---|
| ExoPlayer, HLS + DASH, Chrome's network engine (Cronet), standard networking fallback | ✅ | 1 | Picture and sound | ◻ |
| Split by host (playlist headers only to the playlist host) | ✅ | 1 | CDN pieces load | ◻ (built 2026-12-16, not TV-checked) (headers only; same engine for both) |
| Lenient HLS/TS readers (forked Media3 pieces), playlist fixes | ✅ | 1 | Sloppy streams play | ◻ (built 2026-12-16, not TV-checked) |
| Unwrapping PNG-disguised pieces, PNG notes, tsDa section | ✅ (Willow) | 1 | Willow plays | ◻ part (unwrap only) |
| Tunneling auto-off on audio trouble, strike take-back | ◻ (flipped 5×) | 3 | Sound stays; no loop | ◻ simpler (built 2026-12-16): on by default; trouble before the first picture turns it off until restart, never saved; after the picture, a freeze watch (`PictureWatch`, every 2 s: sound stopped while video kept coming, or position stuck 6 s while playing) turns it off too (build 377 froze on the first frame) |
| Low delay vs smooth; smooth catches up at ≤1.02×; low-delay memory per stream | ◻ | 3 | Steady delay, no drift | ◻ (choice in Audio & quality; no per-stream memory) |
| Short live playlists: play point inside the list (never seek during the first pieces) | ◻ | 3 | Fewer "fell behind live" | ◻ |
| Expiring access codes renewed | ◻ | 3 | "Access code expired; getting a fresh address" then plays | ◻ |
| Player overlay: Play/Pause, Go live, Sources, Games, More | ✅ (old bar) | 1 (Games in 4) | Buttons work with the remote | ✅ (Lab build 366, TV-checked 2026-12-16) |
| Audio & quality panel | ✅ | 2 | Switch quality | ◻ |
| Sources panel (playable, this site, other site; uses ready backups) | ✅ | 2 | Pick a source | ◻ |
| Picked source fails → back to the stream underneath | ◻ | 2 | One Back leaves the player | ◻ |
| Other live games tiles in the menu (6 + "+N") | ◻ | 4 | Tiles don't crowd the picture | ◻ (built 2026-12-16, not TV-checked) |
| Ping pill (shown only when yellow/red in Next) | ✅ | 2 | Pill appears on a bad connection | ◻ |
| Connection chip in the player bar, lower left (ping, stream needs, dropped) | ✅ | 4 | Chip shows with the bar | ◻ (built 2026-12-16, not TV-checked) |
| Site's own player (button only; never by itself) | ✅ | 1 | Opens from "Use the site's player (may show ads)" on the "No working stream" panel | ◻ |
| Clean browser player | ✂ merged | — | — | |
| Wi-Fi lock while playing | ◻ | 1 | No drops when idle | ◻ (built 2026-12-16, not TV-checked) |

## 7. Recovery (rebuilt as one ladder; each step ported only with evidence)

| Feature | Sports | Phase | TV check | Next |
|---|---|---|---|---|
| Broken stream gives up in ~15 s | ✅ | 1 | Moves on quickly | ◻ part (20 s stall, 30 s first picture) |
| Reconnect (page reload) | ✅ | 1 | Recovers after a drop | ◻ |
| Automatic switch (max 3 per watch) | ◻ | 3 | "Switched to <label>" | ◻ part (2026-12-16: page streams, ready backup, this site's other pages, other sites; not TV-checked) |
| Backups kept fresh while watching; parallel recovery race | ◻ | 3 | Drop switches to a backup in seconds | ◻ part (no parallel race) |
| Stall storm → move on, mark source bad 4 h | ◻ | 3 | "keeps stalling; moving on" | ◻ |
| Server slowdown → ready backup after 8 s with no video | ◻ | 3 | Switch within ~10 s | ◻ |
| Piece-only failures: engine restart, other engine, switch | ◻ | 3 | Recovers without a reload | ◻ |
| Playlist gone (404 twice) → fresh one | ◻ | 3 | Quick recovery | ◻ |
| Refused pieces (403) → next source, no pointless reload | ◻ | 3 | No reload loop | ◻ |
| Offline stream (404) → other sites' streams | ◻ | 3 | "Stream offline; switching" | ◻ |
| Internet-down wait, then resume | ◻ | 3 | Recovers after a router restart | ◻ |
| Network blocking note: "turn on the VPN" | ◻ | 3 | Plain message with VPN off | ◻ |
| Dead-server memory (log only) | ✅ (log only) | 3 | — (kept log only) | |
| "No working stream" screen: Try again, Pick a source, Use site's player | ✅ | 1 | Shows after everything fails | ◻ |

## 8. Reports, updates, settings

| Feature | Sports | Phase | TV check | Next |
|---|---|---|---|---|
| "What happened?" report (TV + phone), report history (25 plays) | ✅ | 1 | Report readable on the phone | ◻; history ◻ (built 2026-12-16, not TV-checked) |
| One-press capture in the player's More menu, "Copy for Claude" with addresses removed (new) | — | 2 | Copy button gives clean lines | |
| Timing line | ◻ | 1 | "Timing:" line per play | ◻ (built 2026-12-16, not TV-checked) |
| 7-day failure tally at the top of reports | ◻ | 3 | Tally lines | ◻ (built earlier; tally in the report head) |
| Save sample zip (pages, playlists, log) | ✅ | 1 | Zip downloads on the phone | ◻ (built 2026-12-16, not TV-checked) (no page picture) |
| Crash and freeze recorder ("Last exit") | ◻ | 1 | Line after a crash | ◻ (crash file + system exit reasons); kept list of the last 10 on the phone ◻ (built 2026-12-16, not TV-checked) |
| Memory lines | ◻ | 1 | "Memory (...)" lines | ◻ part (memory trims only) |
| Self-updater (channel release, SHA-256, same certificate) | ✅ | 1 | Update offered and installs | ◻ (lab channel only) |
| Go back to the last good build (new) | — | 2 | Older build installs | ✖ blocked: Android refuses to install an older build over a newer one without uninstalling |
| Settings backup / restore (zip) | ◻ | 2 | Sports backup restores into Next | ◻ (own backup + Sports lists) |
| Recipes refreshed from GitHub without a build | ✅ | 2 | Recipe change reaches the TV | ◻ |
| Recipe file checked; bad file refused, last good copy kept (new) | — | 2 | Broken file changes nothing | |
| Learned facts shown on the phone with "forget" (new) | — | 2 | Forget clears a habit | ◻ |
| Diagnostics page (tunneling, delay, engines, debug inspect, demo) — phone only | ◻ (toggles in player today) | 2 | Switches act | ◻ part: phone Diagnostics tab ◻ (built 2026-12-16, not TV-checked) (switches, report, history, sites, samples, exits, checks, learned) |
| Site scorecard (last 20 plays per site: share played, usual time to picture) (new) | — | 3 | Table on the phone | ◻ (built 2026-12-16, not TV-checked) |
| Sample saved by itself when nothing plays (newest 3) (new) | — | 3 | Listed on the phone | ◻ (built 2026-12-16, not TV-checked) |
| Per-build checks on the phone (Pass / Fail / Not seen) (new) | — | 2 | Answers land in the report | ◻ |
| Remote WebView inspection | ◻ always on | 1 | Off unless switched on | ◻ |

## Counts (2026-12-16)

About 100 features: about 30 ✅, about 60 ◻, 3 ✖ open, 3 ✂ cut/changed, 12 new. Gate 9 in `PLAN.md` needs every kept
row checked on the TV in Next.
