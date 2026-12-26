# StreamLink — decisions and open items

Running log. Update it in the same session a decision is made or an item opens or closes.
Newest open items first. When an item closes, move it to "Decisions" (or delete it if it no longer matters).

## Open items
- **Next: the jump to live gets its time, 9 s in reserve, connection check** (2026-12-25, build 385 report; user: "Push").
  Core tests pass, the Next code compiles against Android's classes in the session; not tested on the TV. The report: 58 s of
  play, 3 stalls, "fell behind live", the jump back to live, and in the same second "keeps stalling" and "nothing left to
  try" with 8 other sites untried. (1) The jump's own loading was counted as the 4th stall. Loading during a rescue, or right
  after the viewer's Go live / Play, is no longer a stall; the jump has 10 s; after it come the same source again, the page and
  the other sites (it used to be the only step). (2) Build 384 started 6 s behind live on a 12 s list; that was too little in
  reserve on a connection just fast enough (simulation, stalls in 10 min: 12 s about 1, 9 s about 2, 6 s about 5; no
  difference on a fast one). Now one piece off the oldest (`LiveWindow.START_MARGIN` 1, measured with the longest listed
  piece, not the list's "target"), and a jump after an error sets the time stamps anew so it lands there too. Sports still has
  1.5. (3) `ConnectionCheck` + `NetLook`: one "TV connection: ..." line per watch and one "Stall N: ..." line per stall with
  router and internet ping, Wi-Fi band and signal, download speed against need, and where it points to. Why: fast internet on
  the phone, red ping on the TV (VPN off), yet no "Connection slow" line in this report. Check on the TV: phone checks
  stall-lines, jump-to-live; then decide from the "Points to" words whether it is the TV's Wi-Fi or the site.
- **Next: start the same source again first, and go back to it** (2026-12-25, user: "it'll try to swap sources, take a
  while, and then I'll just manually go back to the first source and it'll be fine", then "Yes go"). Core tests pass, the Next
  code compiles against Android's classes in the session; not tested on the TV. Replaces "another source at once" for a
  source that was playing. (1) Failing pieces, a 20 s stall, a stall storm, the 2nd fall behind live in 2 min and other
  player errors first start the same source again (`START_AGAIN`, 10 s for a picture, once per source in 5 min); not when
  the server refuses the address (401/403) or the site ended the stream. A stall storm marks the source "tried last for 4 h"
  only when a fresh start didn't cure it. (2) A replacement has 15 s for its picture, search included (20 s when its video is
  already coming in); after that, or when no replacement has a stream, the player goes back to the source that was playing
  (`GO_BACK`, once in 5 min). If that fails too, the replacement gets another go with all its time. Going back undoes the
  switch's count (max 3 per watch). Cost: a source that is really dead is left up to 10 s later. Same idea in Sports: not
  ported yet. Check on the TV: phone checks same-source-first, back-to-first; report lines "Rescue: start this source
  again", "Rescue: go back to the source that was playing". Tune the 10 / 15 s from reports.
- **Next: live delay from the playlist, whole frames, calmer "slow"** (2026-12-25, build 383 sample; user: "Go"). Core tests
  pass (new ones from the sample), the changed reader was run on the sample's two pieces (359 frames, the same as Media3's
  plain reader; before: 1,446 parts for 360 frames), the Next code compiles against Android's classes in the session; build 384;
  not tested on the TV. (1) The relay's time stamps ran 17 s ahead of the TV's clock at the newest end, so the player read
  "-5 s behind live", started on the oldest of 4 pieces (12 s list) and `LiveWindow` never stepped in; the menu said "At
  live". Now `LiveStamps` puts the stamps on the TV's clock (one shift per play) and the short-list check counts from the
  playlist itself, also for playlists without stamps. Cost: about 6 s in reserve instead of 12 on such lists, and one quick
  restart the first time a stream plays. (2) The reader's "work out where frames begin" mode cut streams that mark their
  frames into about 4 parts each; markers decide now (`FrameSplitter`), streams without markers are read as before. Sports
  has the same reader and both faults are still in it: port once this is proven on the TV. (3) "Connection slow" needs 3
  results (or 2 lost in a row); the Timing line says "remembered address" when that is how it started.
  Check on the TV: phone checks short-list-start, plays-as-smooth; fewer "fell behind live" / "video pieces failing".
- **Next: lists read faster** (2026-12-25, user: "taking a really long time to read lists", then "Go a"). Core tests pass, the
  Next code compiles against Android's classes in the session; not tested on the TV. (1) One failed quick read (no games on
  the page, Wi-Fi away, a full download pool) sent the whole site to the browser for 7 days. Now `QuickLogic.learn` decides
  after the browser has read: 2 misses in a row while the browser finds events, an empty page proves nothing, no answer =
  tested again in 2 h. Saved "browser" verdicts from builds up to 382 ("b:") read as unknown, so each site is tested once
  more (one slow read each). (2) Browser reads end as in Sports: looks from the first paint, done when two looks give the
  same events (`ListReadLogic.step`); a page still loading is never read as empty. On test pages in desktop Chrome with a
  12 s ad: 14-18 s before, 4-7 s now, same events; no-ad pages the same. A page that can't be opened no longer empties the
  saved list, a page that stops answering ends at 30 s, no internet doesn't count towards the 3-strikes hold,
  and the tries before that hold are 2 and 5 min apart. (3) The
  screen in front has its lists read first (list screen, league page); data-file and quick lists no longer wait for a head
  start; a list that waited gets its turn (max 8 s) before the next head start, and moving off a card ends its search when
  lists wait. (4) List downloads have their own threads (`Net.lists`). Still so: changing screens starts the running read
  over (it goes back to the front of the line, after the new screen's lists); a quick site is checked against the browser
  once a day. Check on the TV: "Events stopped changing after …", "Read N events (… quick way) in …" lines; phone checks
  lists-faster, list-opened-first.
- **Next: five fixes from the 2026-12-22 review** (user: "Go"; full review in the project doc `next-review-2026-12-22`).
  Core tests pass and the Next code compiles against Android's classes in the session; not tested on the TV.
  (1) A head start left the app's mode on "Finding", so list reads, further head starts and automatic update checks
  stopped until the screen was reopened. Only the player sets the mode now; list reads wait while a head start runs and
  go on after it; a page with no stream isn't searched ahead again for 3 min (`HeadStartRule`). (2) `STALL_STORM` with
  nothing to switch to keeps the stream on with a message (`KEEP_PLAYING`, as Sports) instead of "No working stream";
  once a backup replaced it and failed, it still gives up. (3) Reload, a fresh link and Try again skip the remembered
  address (it was the one that failed); a remembered start brings the page's other streams along (`SavedSources`, max 6).
  (4) A browser closed by Android (crash, low memory) or missing no longer closes the app (finder, list reader, site's
  player; `Browser.dispose`, "The TV closed the browser" line). (5) Off the screen nothing plays or searches: a search
  or rescue stops and starts again on return; the site's player closes. TV checks are in the phone's list
  (lists-stay-fresh, home-while-finding, choppy-stream). Still open: items 6-13 of the review.
- **Core review fixes** (2026-12-17, user's "go" on an outside review of the core rules module). Done, tests pass
  locally: (1) `Redact` no longer blanks code and file names in crash lines ("java.lang…", "com.streamlink…",
  "PlayerBrain.kt", "settings.json"); real hosts still hidden, two-part names under a code root ("android.com") still
  count as hosts unless they have a capital letter. (2) `FactStore.put` with an unknown kind no longer crashes: it
  returns false and Next logs one APP line "Learned fact not saved: unknown kind …". (3) `RescueFlowTest`: LoadWatch +
  Failure + Ladder + PlayerBrain end to end (backup then site page, refusal walk, 3-switch cap, internet wait, reload
  limit and reset). Not changed on purpose: rescue limits stay in code, not TV settings (nobody tunes them by hand;
  change in code instead); PngPixels' shared hint/note left unlocked (worst case one extra decode or a mixed-up note;
  a lock would slow decoding); FailureTally date keys, the 300-address repeat cap and single-label recipe hosts carry
  no real risk. Nothing to check on the TV beyond crash reports staying readable.
- **Next: automatic switch tries this site's other pages** (2026-12-16, user: "Does Next also have automatic switching
  to secondary source ... like Sports does?", then "go add it"). Next's rescue skipped the page's own numbered pages
  ("Source 2" on its own page), which Sports tries before other sites; on one-stream-per-page sites it reloaded and then
  left for other sites. New rescue step `SITE_PAGE` (core `Ladder`, tested): after the page's other streams and a
  ready backup, before reloading and other sites (also in the pieces-failing, refused-pieces, stall-storm and 2nd
  behind-live orders); counts toward the 3 switches per watch. The player keeps this site's numbered pages seen during
  the watch and every page played; it picks the first untried one ("Switching to this site's <name> (stream trouble)").
  Also fixed build 379's compile error (the switch call order). Not tested on the TV.
- **Next: frozen-picture watch, list-hold lines, page-source wording** (2026-12-16, user: "the stream is hung on the
  first frame no matter the source", then "go with all of it"). Build 377 (Next) showed the first frame and froze on
  every source with tunneled playback on; the sample's stream was healthy (1080p60 H.264 + AAC, the playlist claims
  960x540 and 6 s pieces but serves 5 s pieces), and nothing was logged because the player still said "playing".
  Next lacked Sports' "audio stopped while the video kept coming" guard. Now: `PictureWatch` (core, tested) runs every
  2 s after the picture; with tunneling on, sound stopped (40+ video frames, <=2 audio frames in ~4 s, live) or the
  position stuck for 6 s while playing turns tunneling off until restart and replays ("Tunneled playback misbehaved
  (...)"); without tunneling, a stuck position is a stall for the rescue ladder ("the picture stopped moving for 6 s
  while playing"). Also: "List: holding" is logged once per hold, not every minute with a new countdown; picking a
  page's own source logs "Viewer picked this site's other page: <name>" / "Opening another page on this site: <name>".
  Not tested on the TV. Check: a game plays past the first frame (if tunneling misbehaves, one "Tunneled playback
  misbehaved" line, then it plays). Quick test meanwhile: phone Setup tab, Tunneled playback off.
- **Next cleaned up to Sports' polish** (2026-12-16, user: "Sports is extremely polished ... Next ... less polished";
  "go with the plan"; "the options panel should have the same style too"). Kept the current look (three new style
  directions were mocked in a private canvas and set aside). Next's shared style now uses Sports' sizes (title 30, body
  15, small bold labels 13, meta 12.5, section labels 11 upper case), Sports' compact 12 sp buttons with the ring drawn
  on top, Sports' panel look for cards, and one options panel in Sports' Audio & quality style for every menu (player
  Audio & quality, Sources, home Options; no Android pop-up lists left). The player bar is laid out as Sports': live
  line ("At live" / "N s behind live"), Pause/Play label, Go live only when behind live, Sources only when there is a
  choice, connection pill at the end of the button row, see-through corner tiles without a heading. Wording: "What
  happened?" says to copy on the phone then paste to Claude; the phone says to check the Wi-Fi when it cannot reach the
  TV; the phone remote's Stop is now "Close player"; the site's player button says it may show ads. Phone page: bigger
  chips and small buttons, larger report text. The designer's "nothing under 14 sp" advice was dropped for Sports'
  sizes. Not built locally (no Android SDK) and not TV-checked.
  Home follow-up (user: "fix them all", from TV photos of build 377): "You have the latest version" is grey and goes
  after 5 s (anything to act on stays amber); rows run to the screen's right edge so the next card peeks at the edge;
  the featured card is 224 dp tall and live tiles 148 dp so the live row fits on the first screen; text over the
  featured photo has a soft shadow and the default fade reaches further (width 0.95, dark 0.65; per-sport phone
  settings still win); league tiles show "N LIVE", list tiles the site and their status, recent tiles the site and
  "Play again"; titles end in "…" (a trailing dash is dropped). Not TV-checked.
- **Rebuild Phase 0** (2026-12-16, user's go): done in this session: plan + gates (`docs/rebuild/PLAN.md`), feature
  checklist (`docs/rebuild/CHECKLIST.md`), sample rules (`docs/rebuild/SAMPLES.md`; the repo is public, so only
  sanitized fixtures), `:core` module (362 tests, run locally with `gradle -p core test`; CI runs `:core:test`), JS
  harnesses in CI (`harnesses` job). Sports and the Lab app are unchanged (Lab's code is the same; only the build adds
  `:core`). Next: Phase 1, the Next skeleton (plays a sent link) in a new `:next` app module; `lab` switches its
  release from the old Lab app to Next when the skeleton is ready (user's OK first: it replaces the Lab app on the TV).
- **Phone page in three tabs; diagnostics kept on the box** (2026-12-16, user: "go ahead with the tabs and all
  four"). Tabs: Watch (send a link, remote; opens first), Setup (lists and ranks, teams, photos, backups, updates),
  Diagnostics (What happened?, recent plays, sites, failure samples, crashes and exits, checks, learned facts,
  switches); the phone remembers the last tab. Report history: each play's report saved at the picture, at "no
  stream" and when the play ends (25 kept, text capped). Site scorecard: per site (as ranks group them) the last 20
  plays, share that played and the median time from opening to picture; offline games and a blocked network are not
  counted against a site; a play left before the picture is not counted. A sample zip is saved by itself on "no
  stream" (newest 3). Crashes and exits: Next already wrote crash lines and system exit reasons into the next report
  (my earlier "missing" was wrong); they are now also kept, last 10, for the tab. All written only when a play ends or
  the app starts, never while video plays. Not TV-checked.
- **Sports' tricks back in Next, tunneling back, row ends hold focus** (2026-12-16, user: "go with your
  recommendations, add back tunneling", and pressing Right/Left at a row's end must not land in another row). All
  built without a TV test. Row ends: on home, league pages and the player's tiles, Left/Right at the end of a row does
  nothing (rows are marked in code; Up/Down still move between rows). Tunneling: on by default (phone switch); if the
  first picture doesn't come within 8 s of ready, two stalls come within 30 s with plenty buffered, or a decoder error
  hits before the picture, Next replays without it until the app restarts and logs "Tunneled playback: off". It never
  saves "off" by itself (Sports' strike system flipped 5 times; not ported). Wi-Fi kept awake while playing. Sports'
  loading screen (game, site, three steps, Cancel, Show details). Save sample zip (with the found page's HTML, no
  picture) and the Timing line. Finding: Sports' nudge every 2.5 s (videos started and read, the player picked as in
  Sports and tapped up to 6 times, else the page middle), source buttons pressed (5 s, then 10 s later, at most 2,
  only with nothing seen and no real player), repeating requests checked as possible playlists (at most 6), popups
  given an empty throwaway window (at most 3). Player: Sports' forgiving HLS/TS readers copied in, and other-site
  requests get only a browser's cross-site headers. Learned per-site habits stay out. List ranking (user: "the list
  ranking system [is] missing"): Next already ordered streams by rank, but had no way to set one; the phone's Lists
  section now groups lists by site with a Rank #1… / Unranked picker per site, as in Sports (core Ranking rules).
- **League pages and the connection chip as in Sports** (2026-12-16, user: "I'd like the leagues pages to match sports
  too", then "Do all your recommendations" and the ping back in the player menu, lower left). League page: header
  ("Leagues", sport, All games, "Re-reads your pages by itself" with the last read time; press or Menu re-reads now),
  mirrored game rows (records, score or kick-off badge, flame, stream count chip), the side photo card (sport's best
  live game chosen as on home with its own stickiness, else next up within 7 days), hint line. "Hold OK: All streams"
  left out (user took the recommendation): Next has no per-game stream list; other sites ride along under Sources.
  24/7 page uses the same layout without the side card. Player bar: Sports' connection chip (ping, what the stream
  needs, dropped frames; coloured by the ping) in the lower left, under the buttons.
- **Phase 4 TV results, Lab build 366** (2026-12-16, user's report): 6 pass, 0 fail. Passed: Sports look on home,
  sport photo, city photo, player bar, favourite team leads, flame. Not seen yet (no chance on the TV): Other live games
  tiles in the player (needs 2+ live games of one sport) and Continue watching. Report clean: a saved address answered
  403, the page was searched again, picture after 2.3 s.
- **Rebuild Phase 4, first pass: the Sports look and extras, built without a TV test** (2026-12-16, user: "don't make
  those 2 changes but proceed with the greater plan" and asked whether the UI will look like before; on lab). Not made
  (user): "Save as list" when Play finds nothing on a list page, and counting "no stream found" in the tally. Look as in
  Sports: featured card 260 dp with the photo over the whole card and a left fade, LIVE badge, league, clock (+ flame),
  big team lines (trailing team dimmed), "Watch" pill; cards use Sports' dark gradient with an accent ring on focus; small
  live cards (LIVE badge, flame, team lines, clock, stream count) and the RedZone card as in Sports; player bottom bar
  with a dark fade, LIVE/PAUSED badge, site and source number, the game's name large, then the buttons; "Other live
  games" tiles (6 + "+N", same sport, picking one switches) in the bar's top-right corner. Photos: sport photos from the
  phone (focus point, fade sliders) and city photos from Unsplash (needs the UNSPLASH_ACCESS_KEY Actions secret, now
  passed to the Next build too; the city photo wins, the sport's fade applies). New: favourite teams (phone page; key =
  sport + ESPN abbreviation; a favourite's live game leads the card and the Live games row, even over football) and
  continue watching (the game last played from a game card, still live and played in the last 2 hours, leads the card
  with "Continue watching"). Excitement ordering, flame and the upset rule were already in the shared rules.
- **Rebuild Phase 3, first pass: resilience, built without a TV test** (2026-12-16, user: "make those two fixes, and
  proceed to phase 3"; on lab). Fixes from the build 354 report: "Last exit" only for the app's own process ending badly
  (the browser helper's "isolated not needed" exits are normal); the connection pill skips the first ping and needs two
  poor readings in a row. Player: stall storm (4 in a minute) moves on and the stream is tried last for 4 h; 8 s stall
  wait when a ready backup exists; second fall behind live in 2 min goes to a backup / other site; fresh link without
  leaving the picture (expired signed address); playlist and pieces watched apart (`LoadWatch`): silent playlist =
  engine restart (once a minute), pieces failing with the playlist fine = other engine, then the ladder; gone playlist
  (404 twice) and refused pieces handled at once; live delay smooth (20 s, catches up at 1.02x) or low delay (Audio &
  quality; low delay that runs dry twice in 3 min goes smooth for the watch); short live playlists start clear of their
  oldest pieces (one restart, no seek); network blocking (2+ broken secure connections, in checks or in the player)
  shows "turn on the VPN", from the checks as soon as nothing else is pending; 7-day failure tally atop reports. Lists:
  site moves suggested on the phone (seen when the list page's own redirect lands on another site; a followed frame never
  counts) and "not working" (3 bad reads over a day) with Remove / Keep; nothing moves by itself. Tunneling is not used in
  Next (dropped). Phase 3 rule "one at a time with a TV check each" was waived by the user's go; the per-build checks
  list the things to try.
- **Rebuild Phase 2, slice 4: the rest of Phase 2, built without a TV test** (2026-12-16, user: "no live games on
  right now ... I'd rather continue to build out"; on lab): demo games switch (phone, until restart), 24/7 channels
  screen, Recent row (4), home loading screen; player: Audio & quality panel, the page's own numbered sources (read
  after the hand-over, page muted, max 3 s), ready backups (up to 3 other sources re-checked every 45 s while playing;
  rescue switches to one at once), back to the working source when a picked one fails before its picture, connection
  pill only when yellow/red; lists: quick reads (per-site verdict is a learned fact; ESPN-aware test), a 1-minute
  timer with back-off (3 bad reads: 30 min, then 2 h) and skip-when-nothing-on, offline marks (15 min, list screen);
  phone: Save as list beside Play on TV, full settings backup/restore (JSON; keeps the TV's own PIN), per-build checks
  (assets/next-checks.json; answers at the top of the report). "Go back to the last good build" is dropped: Android
  refuses an older build over a newer one without uninstalling. Then (same day, user's "go"): an Options
  menu on the TV top bar, learned list shapes (a learned fact per site), and rows with no link of their own are
  played by clicking them on the list page (assets/click-row.js). Phase 2 is fully built; none of it is TV-tested.
- **Rebuild Phase 2, slice 3: sources and import** (2026-12-16, on lab): the player gets a game's other streams (other
  lists) as "other site" sources: in the Sources panel, for the rescue's "another site" step, and when a page has
  nothing playable. Head start on focused game cards (3 min; phone switch). Phone page imports the lists from a Sports
  settings backup (addresses already saved are skipped) and has switches. Not tested in the app yet.
- **Rebuild Phase 2, slice 2: scores and home** (2026-12-16, on lab): ESPN scores (4 leagues, saved for a fast
  start), home with the featured card, Live games (RedZone first), Leagues, Your lists; "Send a link" panel; Browse per
  league (Live now / Today / Tomorrow / day 3 / Final, All games, Other); league tags on lists (phone page); logos.
  Phone page checked against a fake TV in a headless browser; the app itself not tested yet. Not yet: Sources panel,
  head start, settings import, 24/7 tile, loading screen, recent plays, quick reads.
- **Rebuild Phase 2, slice 1: lists** (2026-12-16, on lab): add / rename / remove / read lists on the phone page; a
  Your lists row on the TV home; a list screen with Live now / Starting soon / Later; pressing an event plays it. One
  reading queue (paused while finding or playing), data-file recipes, "show more", frame follow, scroll retry; recipes
  from GitHub checked before use. Not yet: quick reads, learned shapes, click-only rows (they open the list page),
  scores, Browse, featured card, settings import. Not tested anywhere yet. CI now warns when Next fails to build.
- **Lab release is now StreamLink Next** (2026-12-16, user's go: "go on 3"). `lab-latest` ships the Next app under the
  Lab app's id, so the Lab app on the TV offers it as an update (the old Lab app is replaced). Tested on the user's
  computer (Android TV emulator, build 330): a sent link found in 11.7 s, picture 2.5 s later, a popup blocked,
  disguised video unwrapped. Not yet on the TV: check speed and picture on the Onn. "Copy for Claude" now also hides
  bare host names (it leaked one in the first report).
- **Rebuild Phase 1, Next skeleton** (2026-12-16): built on the session branch `claude/zen-goodall-2qbumk`, compiles in
  CI (artifact `StreamLink-Next-apk`, never released; only built with `-PwithNext`, so it cannot block Sports/Lab).
  Home with QR, address and pairing code; phone page (`next-phone.html`, `/api/v1`, local-host check + PIN): send,
  remote, Copy for Claude, forget learned facts, update; finder (hidden browser), checker (remembered referer, origin
  forms), one player run by core's `PlayerBrain` (jump to live, next source, reload page; other steps report "not in
  this version yet"), playlist fix + unwrap, "No working stream" with Try again / Pick a source / Use the site's
  player; report screen; crash lines; updater. Not on the TV yet: it installs as its own app (`com.streamlink.tv.next`)
  only if sideloaded. Which Phase 1 rows are built: `CHECKLIST.md` Next column. Waiting on the user: OK to switch the
  `lab` release to Next (replaces the Lab app on the TV), and the Phase 1 gate (a sent link plays) checked on the TV.
- **Review fixes on lab** (2026-12-15, user's go: "do all the fixes you think are worth it, push to lab"): from three
  code reviews. Audio errors with tunneling off no longer loop on "play without tunneling"; failed piece connections
  are always closed; piece read timeout 30 s -> 10 s (a hung piece is retried before the 20 s stall check reloads the
  page); smooth mode may catch up at 1.02x plus a once-a-minute "Live delay now" line; no crash when the TV's browser
  engine is missing or updating (`SafeWeb.create`); the clean player drops its web view when the renderer dies; the
  phone server refuses requests not addressed to a local name/number (`HostCheck`); Wi-Fi lock while playing; phone
  server and home errors are logged. Not tested on the TV. Check on Lab: long smooth game (does "Live delay now" stay
  flat, speed above 1.00 after a stall, also when tunneled?), fewer "fell behind live", phone page still works by IP.
  Not done (deliberately): `Report.muted` during prefetch (prefetch stops when a play starts), signing-key rotation.
- **Home empty right after kickoff** (2026-12-13, build 325 report + user's go on option 1): ESPN was checked at 12:00:44,
  before the noon NFL kickoffs, so no NFL game was live and the next NFL check was 5 min away; Live games and the
  featured card stayed empty though the lists had streams. Now a league also gets the 30 s checks when a game starts
  within 10 min or is past its start but still "not started" at ESPN (up to 60 min). Unit tests only; not tested on
  the TV. Check: at the next kickoff, home fills within about 30 s.
- **Wrong site move: thetvapp.plus → thetvapp.su** (2026-11-29, user's go): on 11-28 two quiet (no games) reads started
  a move check; the check didn't re-read the old site (which had 51 games a moment later) and accepted thetvapp.su,
  a different page of 8 channel tiles, so all 3 thetvapp lists moved there. Fix: empty reads start a move check only
  after 3 in a row over 12 h; the old address is read once more before any trial (events: no move); a trial must look
  like the old list (`SiteHealth.sameKind`: a game list needs at least one item with a time or live mark); a read that
  failed with "internet disconnected" never counts (11-29 17:05: the box had just woken up, the later ping saw the
  internet back, and the move happened again on build 323). The bad
  move is not undone by code: the user changes the 3 addresses back to thetvapp.plus on the phone page. Unit tests
  only; not tested on the TV. Check: thetvapp lists show games again; no "Moved:" line for a site that still reads.
- **strikeout streams are DRM-encrypted; won't decrypt yet** (2026-11-22, build 320 report + user's go): strikeout's
  found stream (`cenc.mpd`, CENC) plays its manifest fine but every video/audio track reports "NOT supported on this
  device" — ExoPlayer has no DRM license, not a real codec problem. The site's player lives in a sandboxed iframe, so
  a browser-side network watcher can't see its license call, but our own hidden WebView already can (it already saw
  the manifest inside that same iframe). Added: (1) WebView remote debugging always on (`chrome://inspect` from a
  computer on the same network) for watching a stubborn site live; (2) StreamSniffer now notices the first POST made
  after a stream is found and reports its host + header names as "Possible license request" (observes only; no body
  read, no key obtained). Neither tested on the TV yet. Still open: read a real strikeout report for that log line,
  decide if the license call is reusable or per-session, and whether to pursue DRM (risky/per-site) or fall back to
  the site's own player (`SitePlayerActivity`, simpler, loses native controls) for DRM-locked sites.
- **Ranks belong to sites** (2026-11-22, user's go: "rank by the general domain"): `Ranking.siteOf` = the site's name
  without its ending (thetvapp.plus and thetvapp.to are one site; whole host when the name is under 5 letters). Every list
  of a site shares the site's rank; ranks count sites; existing ranks became each site's best list rank. A site's lists
  stay together in every order (TV Lists screen groups the same way). Phone page: one heading per site with the Rank
  picker; lists under it keep sports / Rename / Address / remove. Not tested on the TV.
- **strikeout list shows its footer links, not games** (2026-11-22, user's go on C): strikeout.im/nfl's 12 fold-out game
  rows lost by one point to three short footer links ("Live Now | Upcoming | Top"; the "Live" word counted as a live
  marker and saved them from the short-text penalty). Reader: the short-text penalty now only spares groups with real
  clock times; link-less lines between a winner's linked rows (same box) are its date headings, not extra rows. Also a
  strikeout.im recipe (reaches the TV without a build). Saved page `strikeout-nfl.html` in the list harness. Tested
  here only, not on the TV. Check: strikeout NFL list shows the games under their dates. Playing them still depends
  on the open posamari item below.
- **Release left as a draft** (2026-11-22, build 316): GitHub left `sports-latest` unpublished, so the TV's update check
  got HTTP 404. The publish steps (sports, lab) now publish a draft and fail the build if the release isn't public or
  its version.json can't be downloaded. This session can't edit releases itself; a fresh build replaces the release.
- **Stall storms, wrong tunneling strikes, bad sources** (2026-11-22, user's go; build 315 report: a picture-hidden
  Crackstreams stream stalled 85 times in 12 min with video buffered, was picked twice, and wrongly struck tunneling off
  for good). (A) `StallStorm`: 4 stalls within 60 s while playing (none in the first 10 s of a start) -> "This stream keeps
  stalling…; moving on": ready backup, else another site, else a toast to pick a source. (B) If stalls with >= 2 s
  buffered go on (5 s+ after the restart, within 2 min) once tunneling was turned off, the strike is taken back (and
  tunneling back on if it had turned it off). (C) A storm source (and its page) is marked bad for 4 h
  (`AutoSwitch.markBad`): never a backup, quick pick or automatic switch. Not tested on the TV. Still open: (D) why the
  picture-hidden stream plays badly (needs a Save sample), (E) skip one repeatedly broken piece instead of leaving.
- **Server slowdowns: blame the server, switch sooner** (2026-11-22, user's go; build 314 reports). (1) An empty buffer no
  longer counts as tunneling trouble ("audio stopped while the video kept coming" is skipped when under 1.5 s is
  buffered), and low delay isn't switched to smooth for a stall within 10 s of a (re)start or while no video bytes came
  for 4 s. (2) While playing: buffering with no video bytes for 8 s and a ready backup -> "No video from this server for
  8s; switching to the ready backup now" (no backup: the usual 20 s check). Before the picture: 20 s with the playlist
  answering but zero video bytes -> another source/site before a page reload ("The playlist works but no video came…").
  Not tested on the TV. Check: a mid-game server slowdown switches within ~10 s; tunneling stays on.
- **Short live playlists: play point kept inside the list** (2026-11-22, user's go; logs 2026-11-21/22, 206 of 223 failures
  "fell behind live"). Relays often list only 3-4 pieces (12-20 s); smooth's 20 s (and its 12 s minimum) were clamped to the
  oldest listed piece, which the server deletes moments later (404 pieces, then jump-to-live loops: 40 stalls in 10 min).
  Build 313 moved the play point with a seek when the playlist arrived: that cut the first piece's download and EVERY
  start failed ("Unexpected read attempt", user's 15:46 report), and it turned tunneling off for good. Build 314: the
  first fresh playlist's length is remembered per stream (`LiveWindow`, this app run); if the start is unsafe the play
  restarts at once (~0.1 s in, before any picture) with the delay set up front, and later starts/jumps to live use it
  directly. Play point: 1.5 pieces after the oldest piece, 2 from the newest (middle when too short). Smooth's 12 s
  minimum is gone. Tunneling is turned back on once ("Tunneled playback: back on…"). Line: "Live delay: the playlist
  holds only Ns of video; starting again Xs behind live…". Not tested on the TV. Rule: never seek while a live stream's
  first pieces load. Check:
  fewer "fell behind live" and piece 404s on ntv.st / thetvapp. Next round (agreed list): 44-byte pieces, clean player
  "media sequence mismatch", network-engine shutdown leak, frame counter, marking manual source switches.
- **Home stays current while a stream plays** (2026-11-21, user's go on B): home no longer freezes under the player.
  It refreshes scores about once a minute and quietly redoes its rows (low priority; forced every 5 min for clock text),
  so Back shows current rows at once. No list re-reads during playback (hidden browser could stutter the Onn). Report
  line "Home: updated in the background while playing". Not yet tested on the TV. Check: smooth playback on a long game;
  home current the moment you exit.
- **Lists fixes: reedstreams home page, streamfree cards, strikeout source log** (2026-11-21, user's go; build 292 logs):
  reedstreams' list is the site's home page, so the data file's sport filter had no address part and dropped every
  event ("no events in it" every read, then a 19-24 s page read, once 0 events). Recipe now `{path:-1|*}` (`*` = no
  filter). streamfree: a time-only schedule with no links (its rows open nothing when clicked) beat the linked game cards;
  a link-less winner now gives way to a linked card group (3+ rows, scores >= 25). strikeout's posamari player still
  finds no stream ("Authorization failed" in the frame); the frame note now says what the video's source is (blob = fed
  by a script, or host + file ending). Next: decide from that line (relax popup blocking for it, or skip strikeout's
  streams). Check: reedstreams "data file" line with events, streamfree shows game cards and they play.
- **streamfree reads its data file** (2026-11-21, user's go): the page is drawn by script from `/streams` (events
  grouped per sport, ~60, start in seconds, link /player/<sport>/<id>; `/fixtures/all` is the link-less schedule).
  Data-file recipe added; feeds may now group events in an object of arrays. Check: "data file" line for streamfree
  with ~60 events, Michigan vs Villanova-style games open their player page.
- **Edit a list's address** (2026-11-21, user's go): phone page "🔗 Address" button per list. Keeps name, sports and
  rank (a host-only name follows the new site); refuses an address another list has; forgets the old address's events
  and hold-off and reads the new one at once. Phone page only (TV option later if wanted). Check on the TV: change
  reedstreams to its football page, events show within seconds, rank/sports kept.
- **Player game tiles, 6 + "+N" by excitement** (2026-11-21): check the bigger tiles don't crowd the picture, order
  doesn't jump around annoyingly between score updates, flames show on close late games.

Trimmed 2026-11-20 (cleanup): the long per-build notes were cut to one line each. The full older text is in this
file's git history (commit 3680843 and earlier).

### Built, still to check on the TV
- **Loading screen on a stale return** (2026-11-28, user's go on option 1): the app stays running for days (report:
  4½ days), so coming back to home was not a fresh start and showed days-old games, redrawn ~10 s later. Now
  `onRestart` shows the loading screen when no league's today scores are fresh (older than 15 min), and it waits for
  a fresh today fetch plus a drawn home (cap 15 s). Back from a watch scores are ~1 min old, so it doesn't show.
  Report line: "Home: scores N min old on return; showing the loading screen". Check on the TV: after a long time away,
  the loading screen shows, then an up-to-date home. Also seen in that report, not acted on: ~4 s gap between "stream
  found" and the player starting (usually under 1 s); offered a timing line there.
- **Massive underdog within a score = upset** (2026-11-21, user's go on defaults; Lab first): football only, a 14+ point
  underdog within 7 (trailing or tied) in the 2nd half gets +8 "upset" (and the flame); leading keeps +8/+12. Basketball
  left out. Check on the TV: flame shows on such games, featured card doesn't switch too eagerly.
- **Picked source fails -> back to the stream underneath** (2026-11-21, user's go; Lab logs: a failed Source-panel pick
  opened another copy of the playing stream each time, stacking players so Back replayed them all). A page the viewer
  picked (not an automatic switch) with no stream now closes, toast + "going back to the stream you were watching", and
  the player underneath resumes at live. Check: pick a dead source, land back on the game, one Back leaves the player.
- **Low delay memory per stream, not per server** (2026-11-21, user's go): one slow Michigan stream had put every
  thetvapp game (same main server) on smooth for 6 h. Key = server + path of the main playlist; old entries no longer
  match. Check: other thetvapp games start on low delay again; if they still say "ran out of video on this stream
  recently", those streams share one address path and the key needs another part.
- **Restore restart not reported as a crash** (2026-11-21): "Last exit: restarted to apply a settings backup".
- **Settings backup/restore** (2026-11-21, user): phone page "Download settings backup" (zip: every settings file,
  sport/city photos, saved game matches; not logs) and "Restore from a backup…" (checked, staged, swapped in at the next
  start; the app restarts itself). Works Sports -> Lab. Check on TV: download from Sports, restore into Lab, lists,
  ranks and photos all there; report says "Settings restored from a backup file".
- Checked on the TV by the user (2026-11-21): the file split (steps 1 and 3), the signing-key build, the UI + playing
  batch, the app logo / polished look and list reading performance. Removed from this list.
- **City photos search city + state** (2026-11-21, user): "Chicago Illinois", "London England"; landscape-only filter
  was already on. Older saves (and their Next photo/framing fixes) are searched again once.
- **Faster cold home, smarter low delay, quick fix for broken inner servers** (2026-11-21, user's go on A+B+E; build
  291/292 logs). (A) A broken secure connection on a server the main playlist names re-asks the main playlist (up to 2x)
  before reloading the page (report: 32 s to picture, two ~15 s reloads). (B) Low delay gives up after 2 near-empty stalls
  in 3 min (was 60 s) and the server is remembered for 6 h, so reopening starts on smooth (WVU–Houston stalled 6x, again
  on every reopen). (E) Game matches are saved and reused after a restart, and the home thread runs at higher priority
  (first home took 10–14 s, past the 15 s loading cap; later ones ~0.5 s). The home line now says how many matches were
  new and how long they took: if the first home is still slow with few new matches, the cause is elsewhere. Check on TV.
- **Falling behind live moves on; empty pieces fail** (2026-11-21, user's go on C+D). (C) The 2nd jump back to live within
  2 min tries a ready backup, else another source ("Keeps falling behind the live point; trying another stream"; Tennessee–
  LSU looped 3x on 10 s pieces). (D) A 0-byte video piece counts as a failed load (retried); an inner playlist with no
  ".m3u8" in its address logs "Inner playlist without .m3u8…" instead of taking the "First video chunk" line. Check on TV.
- **Willow: video in the picture's own section** (2026-11-21, user's go; build 287 report: 1x1 PNG + 3 MB "tsDa"
  chunk). Build 285's diagnostics ("Picture layout:" / "Picture unpacked ..." lines) found it; the unpacker now reads
  non-standard PNG sections (as is, or unzipped) before trying pixels. Check on TV: Willow plays in the app; report says
  "Decoded video hidden in the picture's ... section".
- **Chrome engine refused, standard networking retried** (2026-11-21, user's go; build 287 crackstreams ESPN: Chrome's
  engine gets ERR_SSL_PROTOCOL_ERROR from both servers, the page's browser loads their playlists, phone plays on the
  same Wi-Fi; DNS Off + restart ruled out). The check (playlist and first piece) now retries once with Android's
  standard networking; if that answers, the server is remembered as "standard" for the player. First refusal per run logs
  "Network versions:" (Chrome engine + WebView) and "<host> looks up as:" (addresses). Not done: retry through the
  WebView itself, or a bundled Cronet, if standard networking is refused too.
- **AdScore no longer blocked** (2026-11-21, user's go on A; build 283 strikeout ESPN report): the posamari.me player
  needs AdScore's (c.adsco.re) bot-check pass; blocked, it said "authorization failed please reload the page" and the
  finder saw no stream. Removed from the block list everywhere (no popups/redirects come from it). Check on TV: the
  stream is found; if AdScore still rejects the TV's browser, the same message returns and needs another fix.
- **Player frame beats a chat box under it** (2026-11-21, user's go): on narrow pages (the TV's hidden browser is
  ~640 px wide) a chat frame stacked under the player can be bigger and still wider than tall, so the tap hit the chat
  (StreamFree Willow: no stream in 25 s). NUDGE_JS now weights frames: video-shaped (1.3–2.4) ×1 else ×0.15, and an
  `allow` with autoplay/encrypted-media ×2. Checked in a browser at 640×360 (old rule picks the chat, new picks the
  player; one tap on it starts the playlist). Not yet tested on the TV.
- **Throwaway popups + no stuck short search** (2026-11-21, user's go): ntv's players test popups and read a refused
  popup (null) as a sandboxed frame ("Remove sandbox attributes on the iframe tag"; no stream for the finder, ntv at
  31 misses). Build 281's in-page stand-in didn't reach tests run from blank frames (still failed at 1:47), so now the
  app hands every popup an invisible empty window and destroys it (like Brave/uBlock; ntv's admins point users there).
  Site memory gives every 4th miss in a row a full 25 s search. Check on TV (after ntv's 1 h saved result runs out):
  falcon plays in the site player with no sandbox message; raptor shows video, not the green Android placeholder.
  Not built yet (user picked only this): black instead of the placeholder; harder taps on players buried in frames.
- **City photos search the city name only** (2026-11-21, user): "Chicago" instead of "Chicago skyline"; cities saved
  under the old search are searched again once. Check: photos still look like the city, not random street shots.
- **Home fit + Options + Leagues** (2026-11-21, user's go): "Scan the code" line gone, tighter gaps, featured card 260 dp
  (~3.3:1; user's pick) with bigger logos 42, names 26, scores 30, LIVE/league/clock 13-15; Live games and league tiles
  222x136 (were 232x146) so Live games shows without scrolling. "Send a link" -> "Options" panel (Your lists, Check for
  updates, Head start, Close on the left; QR on the right); "Sports" -> "Leagues" (top bar, row, sport screen label).
  Sport screen side card: same look as home (photo behind the whole card, dark from the bottom, 300 dp tall) and "Next
  up" now looks a week ahead (it was 12 h, so Sunday's games showed no card on Friday night). Check all on the TV.
- **City photos + taller card + Sports button + demo games** (2026-11-20, user's go): the featured card shows a photo of
  the game's city from Unsplash (choice A: ahead of the sport photo; the sport's fade still applies), searched once per
  city, widest of 10 results, framed a little below the middle. Phone: tap to frame and "Next photo" per city. Card was
  345 dp tall (now 260, see above); top bar "Sports" jumps down to the Sports row; "Demo games"
  checkbox on the phone fills home with made-up games (off after restart). Key in Actions secret `UNSPLASH_ACCESS_KEY`
  (user added it); production review applied for, not needed. Check: photos appear for Chicago/London/Laramie demo
  games, framing, credit readable, Next photo, focus/scrolling on home, Sports button.
- **Start-up crash fixed** (2026-11-20): the data-file build crashed at start (a recipe placeholder pattern Android's
  regex engine refuses: unescaped "}"; JVM tests passed). Placeholders now read by hand; recipe/data-file errors are caught
  (Throwable) and fall back to the page read. Lesson: no regex with a literal "}" in app code.
- **Data-file recipes + live-card fix** (2026-11-20, user's go; handoff claude/reedstreams-handoff.md): reedstreams and
  ntv lists read from the sites' own data files (every reedstreams sport list, filtered by its address; ntv's 15 s browser
  read gone); page fallback if the file fails. Event finder: two same-class names beat a league label styled like them;
  a game clock ("0:55 - 3rd") or a "liveDot" class marks live. Check: "data file" lines well under 2 s, all games
  present, live college game shows both teams + Live + ESPN score, NFL vs college split right on reedstreams.
- **Home redo speed** (2026-11-20, user's go): build 271 showed featured at 11.8 s (was 20-33) but every home redo
  took 3-7 s, about every 10-30 s. Now matches are kept across score updates and one score round = one redo; a site
  that can't be opened either way is re-tested in a day (streameast was re-tested on every read). Check: "Home: worked
  out" lines well under 1 s after the first, featured card time, menus smoother while scores update.
- **List and home batch** (2026-11-20, user's go on all 5): home skips out-of-date redos + "Home: worked out in X s"
  line (featured card took ~20 s after scores); headings-only quick reads fall back to the browser (thetvapp's empty
  page showed 3 junk rows); lists failing/empty 3x in a row wait 30 min then 2 h; timer re-reads only when the list or
  its sport has something live or within 2 h (else every 2 h); quick-read test ignores time/Live for ESPN games (user:
  ESPN drives those), so roxiestreams should pass. Check: featured card time, "Home: worked out" lines, roxie passes,
  reedstreams/streameast "holding" lines, thetvapp empty page has no junk rows.
- **Quick reads, first TV results** (build 271 report): crackstreams 0.4–0.6 s, thetvapp 0.5–0.7 s, buffstreams pass;
  ntv needs the browser (list built by scripts, ~16 s).
- **Quick list reads** (2026-11-20, user's go on "plain download first"): each site is tested once (quick read + full
  read, compared); sites that match are read from their downloaded HTML only, with the browser as fallback. Check:
  "the quick way finds the same events" lines per site, quick reads well under 2 s, events and Live marks unchanged,
  home fills sooner after a fresh start. Offered, not built: hold re-reads ~30 s after start; back off failing sites
  (streameast SSL error retried 3x in 26 s); home timing line; skip sports no list covers.
- **College basketball scores load last** (2026-11-20, user's go; home took ~17 s to show games): NFL, college football
  and NBA download first, then college basketball. Works with the other session's saved scores + loading screen.
  Check: "Scores timing" shows two "today" lines and the loading screen clears sooner. Offered, not built: an always-on
  background service (advised against: RAM/CPU on the Onn); a 15-min background refresh.
- **Featured photo fills the whole card** (2026-11-20, user's choice over a mini-card preview with a photo beside the
  text): the photo covers the full card, game text sits on top, fade runs from the card's left edge. The TV reports the
  card's real shape to the phone (about 4:1 on the Onn, was 3:1), so the dashed box and the preview (now with stand-in
  text) match. Re-crop photos on the phone. Check on TV: home card matches the phone preview.
- **Home polish batch** (2026-11-20, user's go): fade sliders per photo on the phone (width + darkness, live preview;
  home card only, sport-screen side card keeps the fixed fade); last scores saved to disk and put back on start (today's
  up to 15 min old, coming days 3 h); "Loading games…" screen on a fresh start until first scores or 3 s (not on first
  run with no lists); Left/Right stops at row ends on home (no wrap); sport-screen side card lined up with the first
  game card; featured cards: live NFL/college football always beat NBA/college basketball. Check all on the TV.
- **Home opens on the featured card** (2026-11-20, user): focus went to the Sports row because the card was drawn
  after the first focus pick. Until the user presses a key, focus jumps to the featured card when it appears; keys
  are ignored while the loading screen shows. Loading logo doubled in size. Check on TV.
- **Loading screen waits for games** (2026-11-20, user's choice): it used to hide on the first scores answer (or 3 s),
  but the home redo after that takes ~3-4 s on the Onn, so an empty home showed. Now it hides once the home rows are
  drawn from non-empty scores, at most 15 s; logo + spinner, no text. Check on TV: no empty home on start.
- **Cut-off scores** (2026-11-20, user's go): home featured card showed "1" for 17. Both team lines now sized the
  same and every score spot (featured, side card, small cards) keeps room for 3 digits. Check on the TV.
- **Open: 17 s until home games show** (2026-11-20): cause found, not fixed (user will investigate later). Live games
  and the featured card only show games with a stream, so a cold start waits for the hidden page reader (one page at
  a time, ~8–10 s each) when saved pages are old. Options offered: show games from scores at once with "Finding
  streams…", read the likeliest page first, two readers at once (risky on the Onn), reading while closed.
- **Dead servers** (2026-11-20, user's go on 1, 2, 4): the stream check also tests the first quality level and video piece;
  servers with a broken secure connection are remembered 5 min across sites and re-checked when the app opens; the player
  doesn't retry them and stops reloading a page that hands back the same dead server. Not done (held): trying the other
  network engine first on SSL errors (both engines failed on the same server in the 2026-11-20 report).
- **Strikeout + memory diagnostics** (user's go, 2026-11-21): (1) every frame of the hidden browser reports its size,
  videos and first visible text; a search that finds nothing logs one "Frame <host>: ..." line per frame (strikeout's
  posamari player fetches nothing on the TV, even on the VPN, while a desktop browser loads the stream before play; the
  line shows whether it's the bot check). (2) Trim level 40 now reads "App moved to the background", not "system is low".
  (3) "Memory (<why>): app uses N MB ...; box has N of N MB free" at search start, playback start and Android trims.
  Diagnostics only. Next: read the lines, then decide on a strikeout fix and whether hidden browsers need trimming.
- **Dead-server memory is log only** (user, 2026-11-21, after a log audit): `DeadHosts.ENFORCE = false`. Broken secure
  connections are still recorded, logged ("noted (log only)") and re-checked at start-up, but nothing is skipped, failed
  early, retried less or kept from reloading because of them; every referer is tried again. Why: the same servers failed in
  the TV's own browser and standard networking too (streameast list page all evening, reedstreams data file "Unable to
  parse TLS packet header"), picked by name (pl.playlist4.space fails, pl.nouveautry1.space works), so the likely cause is
  DNS/ISP blocking on the user's network, not the app. Turn ENFORCE back on only when the user asks. Tested on the TV
  (build 290): log only works (thetvapp reloaded past a broken server and played). Build 290's DNS lines show real
  addresses (Cloudflare and others) for the failing servers, yet both engines get non-TLS bytes back, so the block looks
  like a network filter acting on the server name (router security feature or ISP), not DNS. **Confirmed 2026-11-21
  04:35 with a VPN on the TV:** the same servers answer normally (crackstreams ESPN, Willow and ntv NFL Network play;
  reedstreams' list reads again). Open: user to find the filter (router/provider security feature) or keep the VPN on for
  StreamLink only. Still failing on the VPN (app-side, separate): strikeout's posamari player, ntv falcon events.
- **Willow (streamfree) plays** (build 290, TV): "Decoded video hidden in the picture's tsDa section".
- **Dead-server memory can't sink a page alone** (2026-11-21, user's go on 1+2; build 283 crackstreams report: both
  servers skipped from memory, yet the stream plays on the phone): when every stream is on a remembered-down server they
  are tried once anyway; secure-connection failures now say why (certificate not trusted by the TV / no shared security
  version / handshake failed). Next: read the reason in the next report, then decide on the other-engine retry.
- **Featured card + Live games order by excitement, flame on games heating up** (2026-11-20): switch count on a busy
  Sunday/Saturday, focus never jumps, ESPN's live win probability actually arrives, basketball weights untested.
- **Player ping pill** (2026-11-20): reads ~10–60 ms, turns yellow/red when the connection struggles.
- **Referer order + habit taps** (2026-11-20): a 403 report line lists the site's own host first.
- **Shipped habits** (build 245): the "Habit for recipes.json" line appears after playing a site twice; a reinstall
  still shows "Using this site's recipe".
- **Other-games tiles in the player menu + new button order** (2026-11-19): look on a busy Sunday, D-pad into and out
  of the tiles, switch speed, no stutter when the menu opens.
- **RedZone card** on a Sunday. Its "2+ NFL games live" rule is the agent's choice, not yet confirmed by the user.
- **Rename lists** from the phone: the name updates on the TV tiles and cards.
- **Off-air channel** gives up on the first offline verdict; offline streams don't count as habit misses (build 235).
- **Backups while watching** (build 227): no hidden page showing around the picture; a drop switches to a backup.
  Known: a 403 drop on an expiring-code server still renews first (no instant switch).
- **Player network batch** (build 224): new piece/engine report lines and "Timing:" on ntv channels.
- **College basketball, Offline marks, ranked lists, sources rework / show-more / automatic switch (max 3)** (2026-11-19).
- **Standard networking 403 fix**: a reconnect goes back to Chrome's engine ("Server refused standard networking…").
- **Repeating requests as possible playlists** (CrackStreams; "A repeating request may be a playlist").
- **Empty player box pages** ("pressing source button" lines), **live scores** (college `groups=80` and ESPN's live
  clock wording unverified) and **ESPN-driven Live/Final** on every screen.
- **Crisp focus ring** and the **crash/freeze recorder** ("Last exit:" / "Crash:" lines).

### Lab app (2026-11-21, user's go): big redesigns tried here first
- `lab` branch builds "StreamLink Lab" (`com.streamlink.tv.lab`, orange icon, release `lab-latest`), installed next to
  Sports. Big changes go to Lab, bolder (old code can be removed); a change proven on the TV is brought to Sports as its
  own build. Small fixes go to Sports; merge `sports` into `lab` regularly. Run one app at a time on the Onn.
- Order (user's go): games show right away -> playing brain 1a/1b/1c -> one shared hidden browser if memory lines need it;
  then small items (network workarounds out, old switches pruned, sample replay rig, one settings store, leftovers).
- **Lab build 1: games show before streams** (built): right after start, live games whose sport still has an unread
  list show in Live games / featured with "Finding streams…" (OK: "Still finding streams"); stream-only again once every
  list is read (or failed), a list read <5 min ago counts as read, never past 60 s. Check: a cold start fills home in a
  few seconds, cards switch to normal as streams arrive, nothing stream-less after a minute. Build 302 adds the report line
  "Home: N live game(s) shown while their streams are found (...)" / "Home: every shown game has a stream now".
- **Lab build 1: playing brain step 1a** (built, log only): every rescue start logs "Failure: <name> (while playing /
  before the picture; detail)" (fell behind live, tunneled audio, broken secure connection, link expired, server refused,
  stream gone, server error, network, unreadable data, decoder, stalled, video pieces failing, other). Next (1b): those
  names feed one fixed fallback order. Check: reports show one Failure line per problem and nothing else changed.

- **Lab: playing brain step 1b** (built, 2026-11-21, user's go): the player's separate rescue routines are replaced by
  one order (Rescue): the failure name picks the first steps (broken secure connection: ask the main playlist again;
  refused: piece engine, Chrome engine, fresh link, next referer, refused pieces; tunneled audio: tunneling off; behind
  live: jump, or on the 2nd time a backup / another site), then every failure falls through the same tail: engine
  restart, piece fix, next source (before the picture), ready backup (while playing), reload page (max 3), another
  site, browser player. Each step taken logs "Rescue: <step>". Also in Lab: broken secure connections are not retried
  (was ~3.5 s each) and the main playlist may be asked up to 4 times (was 2). Check: plays and recoveries behave as
  before or faster; reports show Failure + Rescue lines; with the VPN off, blocked servers move on within ~1 s.
  Next (1c): remove the code the old routines no longer need.
- **Lab build 304** (2026-11-21, user's go; builds 302/303 logs): (A) re-asks of the main playlist wait 1, 2, then 3 s
  (303 asked every 0.2 s and got the same blocked server 4 times); (B) the 3rd blocked server in a watch shows "Your
  network is blocking this stream's servers. The VPN usually fixes it." + a "Network block" line; (C) before rescuing a
  network-like failure (network, stalled, other, server error) the player checks 1.1.1.1/8.8.8.8: down -> "Failure:
  internet connection down", "Rescue: wait for the internet", cover text, polls every 3 s up to 2 min, then continues
  (19:24 outage used up every source); (D) the finder's check stops on a broken secure connection instead of trying
  every referer (was 6 tries). Check: VPN off -> note appears, re-asks spaced, some games start without a reload;
  pull the router's cable mid-game -> waiting cover, picture returns by itself.
- **Lab build 305** (2026-11-21, user's go; build 304 logs: with the VPN off one Miami try ran 95+ s through re-asks, 3
  reloads and other sites that all use the same blocked main server). NetBlock remembers main servers whose servers
  were blocked 3+ times in 10 min: a new player for one skips re-asks and reloads ("Network block: … skipping"); after
  the 3rd block in a watch only one reload is allowed. "No working stream" now says "Your network is blocking this
  game's servers. Turn on the VPN, then press Try again" when a block is known, and has a Try again button (fresh search).
  Step 1c done: piece failures and refused pieces run through the one order (Rescue.PIECES_FAILING /
  afterRefusedPieces); Refusal.afterRefusal and BrokenTls.refetchMain removed. Check: VPN off -> no working stream
  within ~20 s with the VPN text; VPN on + Try again plays; normal plays unchanged.
- **Lab merged into Sports** (2026-11-21, user's go, option 1): all of Lab through build 305 plus the underdog upset rule went to Sports in one build, before the Lab TV checks above were done. Those checks now apply to Sports.
- **Lab sweep, 10 small fixes** (2026-11-21, user asked; committed to lab, merged into Sports 2026-11-21, not yet checked on the TV): no double
  rescue during the internet check (netChecking); phone page server survives accept() errors; hidden browser teardown
  guarded after a renderer crash; crash/exit report read off the start-up thread; ESPN requests reuse connections;
  player overlay and list 30 s refresh skip unchanged views; card photos scaled to exact size; focus keeps its slot
  when the focused row vanishes; two dead helpers removed. Follow-ups: shared prefs keys, deferred WebView creation,
  Sport/Streams/home per-row updates, ESPN ETags.

- **Lab: sites follow their moves + failure tally** (2026-11-22, user's go on 1–5; brought to Sports the same evening at the user's request, before any TV check): lists on one
  domain are grouped as one site on the Lists screen (heading per site); when a site's read fails (or is empty twice) the
  app looks where it went (redirect, then its name on other endings) and trial-reads up to 3; the first with events moves
  every list of that site, keeping names, ranks, sports and learned habits ("Moved: …"). A site failing ≥1 day (or empty
  ≥3 days) with no move shows "Not working" (Remove / Keep); lists are never removed by themselves. Recipes match the same
  site name on another ending. Reports start with a 7-day playback failure tally (kind, site, stream server). Check: Lists
  screen headings; a fake old ending of a real site (edit an address to e.g. `.xx` of a site you have) moves back within a
  read or two; a report shows the tally. Research the same day: Streamlink has no plugins for our sites; zahori's
  "model proposes a recipe, the app's own checks test it" is the pattern for any later AI repair (DeepSeek, held).

### Known gaps (not scheduled)
- Site times with no zone label (Buffstreams, likely ntv: "Tomorrow 1:15 AM" for a 7:15 PM CT kickoff) are read in the
  TV's zone. Fix per site with a recipe entry: its host + `"zone": "UTC"`. ESPN still fixes matched games.
- Live cards that show only a game clock get no start time from the page (2026-11-20: the clock now marks them live and
  both team names are read, so ESPN supplies the time once matched; data-file sites get exact times).
- Items with no matched game only get their own page's numbered sources; address-less source buttons (Reed's 9) are
  not gathered.
- Links 2–4 on the old test site: the player's signed request never arrives (Cloudflare frame); they stay as
  "site player" entries.
- `renewAccess` doesn't cover path-coded addresses (low value; those codes last ~24 h).

### Offered, not approved
- Per-site playbook (2026-11-19 plan) counted as done (user, 2026-11-21): `SiteHabits` (taps, source button, timing,
  shipped habits), `ServerMemory` (referer per stream server), recipe `zone`, 10-min recipe refresh. "Remember which
  player played" skipped: a site-player shortcut breaks the never-the-site-player-by-itself rule; a clean-player
  shortcut only if reports show the same sites keep ending up there.
- Player design: one failure classifier + one recovery ladder; one owner for the
  shared Chrome engine.
- Speed: open the player frame directly (only if Timing lines show the outer page costs seconds); keep the browser
  engine loaded at app start; pre-find the most likely game; shorter sibling wait for single-quality streams.
- Performance leftovers: player buffer byte cap (~40 MB) and recover only when no bytes arrive; release shrinking
  (R8); list caches out of the main settings file; lighter phone-page polling.
- Faster fallback on sites the finder can't catch (treat "Live" as started; fall back after the first search at 3+
  misses in a row).
- Automatic retry of failed list reads after ~15 min; restyling the player's loading screen; pruning fixes never
  proven to help (needs TV reports, one at a time).

### Splitting the big files (2026-11-20, user's go: option B, one step per build, code moved as is) — finished
- Step 1 done: the player's on-screen parts moved to `PlayerScreen`. Checked on the TV (user, 2026-11-21).
- Step 2 skipped (user, 2026-11-20): the finder's habit and tapping code has no clean edge.
- Step 3 done: the decoder, tunneling and low-delay readings moved to `PlaybackSigns` (readings and verdicts only).
  The network/engine choices (pieces refused or timing out, engine restarts) stay in the player: they are recovery
  decisions, not checks, and need the recovery redesign ("Offered, not approved") to move. Checked on the TV (user,
  2026-11-21). The split is finished.

### Cleanup (2026-11-20, user's go: 1 housekeeping, 2 dead code, 3 signing key) — finished
- Done: unused code removed (no behavior change); this file trimmed; docs say `sports` is the main line; signing key in secrets.
- Branches done by the user (checked 2026-11-20 18:56): default branch is `sports`; only `sports` and `main` remain.
- **Signing key moved to secrets** (user chose option A, same key, 2026-11-20): the user added the two Actions secrets;
  the build signs from them and checks the certificate is unchanged; the key file is gone from `sports` (still on
  `main` for the TV Cleaner, and in history). Updates install normally on the TV (user, 2026-11-21).
- **TV Cleaner: DNS page + self-update** (user OK'd touching `cleaner/` and pushing `main` for this, 2026-11-21;
  build 9). DNS sets the hidden Private DNS (presets AdGuard/Cloudflare/Google/Quad9/Automatic/Off + custom name),
  probes port 853 first, then checks the internet and reverts by itself if it fails. Updates page checks
  `cleaner-latest` on open, offers install (optional "install without asking"), same-signature only, reopens itself.
  Untested on the TV; build 9 must be installed by hand once (older builds have no updater).

Reminder: lay out options and get a "go" before starting any of these.

## Decisions (do not undo without asking)
- **Rebuild on a new foundation: "StreamLink Next"** (user, 2026-12-16, after a five-role review). Built piece by piece in
  the Lab slot; Sports stays the working app (urgent fixes only, copied into Next) until Next passes the gates in
  `docs/rebuild/PLAN.md`. Feature list to keep: `docs/rebuild/CHECKLIST.md`. Cuts accepted: DRM unlocking dropped (those
  sites use the site's own player); site moves only suggested on the phone, never automatic; the clean player merged into
  the one player. Screens: three TV screens (Home, Browse, Player) accepted, keeping the polished looks and the
  featured card. Helpers, if used, run on Haiku. Phase 0 (checklist, harnesses in CI, `:core` module) started the same day.
- **Work moves to Claude Code** (user, 2026-12-15): new sessions start from this repo on `sports`. The claude.ai "Stream link"
  project is an archive; its handoff notes are all built or counted as done. Pushing any branch needs the user's OK.
- **Player "other games" tiles** (user, 2026-11-21): 2 columns, up to 6 bigger game tiles plus a "+N more live"
  tile; switchable games first, sorted by the excitement rating, flame on games heating up.

- **Short search after repeated misses is off** (user, 2026-11-21: don't lock a site out of testing after a fail).
  `SiteMemory.SHORTEN_ENABLED = false`; misses still counted and shown. Temporary; turn back on only when the user asks.

- **`sports` is the main line** (user, 2026-11-20). StreamLink Sports is the only app in use; `test` and the helper
  branches are retired. `main` stays only because the TV Cleaner app builds from it; StreamLink's own `main`/`test`
  releases are frozen.
- **Confirmed on the TV** (2026-11-18 to 11-19): Live games rework works; a broken stream gives up in ~15 s (was ~3 min);
  ntv game picture in 9.7 s, no engine wedge after ~6 h open; early finish + learned habit (picture 10.8 s); picking a
  ready backup Source is "crisp"; a remembered address played in 1.9 s; NBA tile opens; home speed fix "feels much
  better"; TheTVApp and Roxie streams play; disguised "list2" playlists play clean (build 160).
- **No 24/7 channel backups across lists** (user declined 2026-11-19; rarely uses 24/7 streams).
- **Site habits are per site (domain)**, not per page (user, 2026-11-19).

- **Scores load today first, in parallel** (user, 2026-11-19, option A, `sports` branch): today's NFL, college and
  NBA are fetched at once and each draws as it lands; the next two days follow. Each refresh writes a "Scores
  timing" line (per league and total) to the What happened? report, kept across plays. Untested on the TV.
- **Lead works directly; helpers only for big split jobs** (user, 2026-11-19, to save tokens). Replaces "brief a
  smaller-model helper per task".
- **CLAUDE.md kept short to save tokens** (user, 2026-11-19 21:17): it loads on every step, so mechanism detail moved
  to `docs/ARCHITECTURE.md` (read by section on demand). New detail goes there, not into CLAUDE.md.
- **Home "Live now" row removed; one "Live games" row** (user, 2026-11-19 ~20:05; replaces the build 224 "Live now
  narrowing" and the channel-word list). RedZone is the only channel that gets a Live games card (first, while live);
  other always-on channels live in the 24/7 tile. NFL games come before other sports in Live games.
- **Never open the site's player by itself** (user, 2026-11-20): a failure moves to the next stream of the game,
  else a "No working stream" screen with a "Use site's player" button. **Picking a game plays its best stream**
  (user, 2026-11-20); hold OK for the stream list. The home Live games small cards keep their layout (user said fine).
- **Sources come from the app, not from pressing buttons** (2026-11-19): the background link run is retired. The Source
  panel = this page's playable sources, its own numbered addresses (`?source=N`-style, read from the page), and other
  sites' streams for the same game. A stream that goes down switches automatically (after reconnects fail, max 3 per
  watch, dead sources skipped for 5 min). No blind `?source=N` guessing on pages that don't show it.
- **College basketball** (user, 2026-11-19): ESPN scores, its own Sports tile; lowest in the Live games row
  (NFL, college football, NBA, college basketball).
- **Offline marks** (user, 2026-11-19): an event whose stream is dead at the source after its start shows "Offline" and
  leaves the Live rows for 15 min, so it isn't picked again; opening it still searches.
- **Ranked lists** (user, 2026-11-19, replaces "one preferred list"): each saved list can have a rank (#1 best);
  streams follow it everywhere (game screens, home rows, 24/7, phone Live now, the player's other-site sources and
  automatic backup switching). Unranked lists come after all ranked ones, in saved order; new lists start unranked; a
  taken rank pushes the others down. Ranks are set only on the phone (user: no TV control needed); the TV shows them.
  The old preferred list became #1. The playing page's own numbered sources stay first in the Source panel. Never a
  site name in code.
- **"Show more" pressing on index pages** (2026-11-19): only on pages that have such a button, max 4 presses; category
  tabs are not pressed.

- **Several sport tags per list** (2026-11-17, `sports` branch): some index pages mix sports, so a list carries
  any set of NFL / College football / NBA (toggle chips on the phone page; old single tags carried over). An item
  is matched once across all the list's sports (one best game wins, never two sports); unmatched items show in
  "Other" of every sport the list carries. Untested on the TV and on the phone.
- **NBA as a third sport** (2026-11-17, `sports` branch): same ESPN feed scheme, matching rules (shared-city rule
  covers Lakers/Clippers), tag, tile, sport screen and live-games row as football. A list tagged with a sport
  matches scores only against that sport; untagged lists match all. Untested on the TV; ESPN's NBA status wording
  not checked against a live game yet.
- **Sports folders plan** (2026-11-17, `sports` branch): saved lists get a sport tag (NFL, College football, or
  none; set on the phone page when adding, changeable later). ESPN schedule for today plus 2 days. Each stream from
  every tagged list is matched to a game (same both-teams rule as live scores); a game lists all its streams from
  all pages, labeled by page, exact repeats once; unmatched go to "Other". Home: NFL and College football tiles, a
  live-games row (sample of live games with scores; replaces matched games in "Live now"), and a 24/7 tile
  (always-on channels from all lists). Sport screen: Live now / Today / Tomorrow / day after / Other; shows only
  games with streams by default, with an "All games" toggle. Game screen: score card plus stream options. Opening a
  sport re-reads its pages (cached results first). Saved lists and the phone link stay as they are. Later, not
  now: the player's Source panel offering the same game's streams from other pages.
- **Stale site live markers** (2026-11-18): a site's own LIVE marker counts only until 4 h after the listed start
  (Roxie never takes it down); with no start time it is trusted. ESPN still overrides for matched games.
- **Countdowns** (2026-11-18): read "Starts in 1d 19h"-style countdowns as a backup start time; ESPN's kickoff wins
  when the game matches.
- **Live scores** (2026-11-17): NFL, college football and NBA (NBA added 2026-11-17 at the user's OK); scores shown by default (no spoiler hiding); on the
  list rows (short line) and the details card (full block); no team logos for now. A game matches only when both
  teams are named; ties broken by start time, else nothing shown.
- **ESPN decides Live/Final** for matched games, on every screen (list, home "Live now", phone page), over the
  site's own live marker (2026-11-17). Unmatched items keep the start-time rules.
- **Home screen:** TV-home-style dashboard, plus all the other mockup changes (list, player overlay, loading
  screen, phone page).
- **Audio sync adjustment:** built, then reverted at the user's request as clunky. The real cause was a TV audio
  setting on the user's side. Do not bring it back.
- **No early give-up on other sites' players** (2026-11-17): build 153 stopped the search 8 s after tapping a
  player from another site; most streams then fell to the site player, since those players often need 10–15 s.
  Removed at the user's request; site miss counts were reset (new storage key). Do not re-add without asking.
- **Disguised playlist addresses**  (no m3u8/.mpd in them, e.g. `/playlist/123/load-playlist`) are caught by path
  words (playlist, manifest, chunklist, master, index, list as whole words; a trailing number counts) and confirmed by content (#EXTM3U / <MPD)
  before they count as a stream (2026-11-17). Confirmed on the TV in build 160 (a "list2" playlist plays clean).
- **Channel surfing:** removed. Up/Down open the bottom menu, like OK.
- **Sources** have their own button and panel (not under Audio). **Pause** is the first button.
- **"Jump to live"** is styled like the other buttons, not highlighted. The list's Play button stays highlighted.
- **Extra sources:** gathered in the background while watching.
- **Link sources that don't verify** stay in the Source list as "<label> · site player" and open as their own page
  (clean player if a stream is found, else the site player); Back returns to the stream you were on (2026-11-17).
  Untested on the TV.
- **Origin header:** always derived from the referer being tried, not from what was captured.
- **Tunneling:** auto-detect and switch off, not a manual setting only.
- **Agent docs:** `CLAUDE.md` + this file in the repo are the source of truth (2026-11-17). The user's Claude Doc
  "StreamLink — Agent Onboarding Guide" is a summary for the user only, not maintained by agents.
- **Lint (2026-11-20, sports):** Android lint stays non-blocking. Fixed the real items (obsolete version checks,
  unused files, library bumps: Cronet 18.1.1, ZXing 3.5.4, WebKit 1.18.0, test org.json), turned off the
  translation-text checks (SetTextI18n, HardcodedText), and marked the 9 StaticFieldLeak warnings as reviewed
  (application context only; screens detach in onDestroy). Left as-is: fixed landscape orientation, target 34,
  small layout warnings. ktlint (~7,900 formatting-only items) was not mass-applied on purpose, to keep Sports/Test
  diffs readable. The manual Lint workflow now reads the right report file. Untested on the TV.
