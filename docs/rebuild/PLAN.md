# StreamLink Next — rebuild plan

User's go: 2026-12-16. This plan came from a five-role review (project manager, developer, UI designer, evidence
collector, reality checker) of the `sports` app. The decisions it rests on are in `docs/DECISIONS.md` under
"Rebuild on a new foundation". The feature list the rebuild must keep is `docs/rebuild/CHECKLIST.md`.

## Shape

- **Sports stays the working app** on the TV the whole way through. It gets urgent fixes only, and any fix made there is
  copied into Next.
- **Next is built in the Lab slot** (`lab` branch, `com.streamlink.tv.lab`, release `lab-latest`). Until Next can play
  a sent link, `lab` keeps building the old Lab app.
- **No big bang.** Next is built piece by piece. Every piece ships as a build, gets 1–3 named TV checks, and the next
  piece starts only after those checks.
- **Next replaces Sports only after the gates below pass**, side by side on the same evening's games.

## Foundation rules (what "strong" means here)

1. **Pure rules live in `:core`**, a plain Kotlin module with no Android code. It is built and unit-tested in an agent
   session with plain Gradle and a JDK (no Android SDK), so agents check their own work before the TV does. Both apps
   use it.
2. **One owner per job:**
   - one app state with a named mode (no string modes, no static mailboxes between screens)
   - one manager for hidden browsers (at most two at once, leased by priority: playing > reconnect > backup > list read)
   - one store for settings, versioned, with migrations
   - one store for learned facts (habits, server memory, dead servers, low-delay memory…) with expiry, shown on the
     phone with a "forget" button
   - one event log; the report is a rendering of it
3. **Player recovery is one written ladder** (a state machine): every rescue is a named step with a named reason, and
   every step is logged automatically. A rule is ported only when a report shows it was needed.
4. **Site knowledge is data** (`recipes.json`): domain aliases, list readers, time zones, tap habits, "use the site's
   player". The file is checked on load; a bad file is refused and the last good copy kept.
5. **Graceful degradation:** with the recipes file gone, lists are still read the generic way; a pasted link still
   plays; anything the finder can't play opens in the site's own player (from a button, never by itself).
6. **Every behaviour change can be switched off from the phone page** (Diagnostics), so a bad change never strands the
   user.
7. **Plain report lines with a short code** (`[FIND] Stream seen after 4.2 s`), so agents can search reports.

## Accepted cuts and changes

- Unlocking copy-protected (DRM) streams: dropped. Those sites open in the site's own player.
- Site moves: the app suggests a move on the phone page ("thetvapp may have moved to X — accept?"); it never moves lists
  by itself.
- The separate clean player: merged into the one player (one screen; the engine is an internal choice).
- No more network workarounds for blocked servers: the VPN is the fix; the app says so plainly.
- Recovery fixes never proven on the TV are rebuilt only when a report shows the need.
- City photos, excitement and upset scoring: kept, built late and light.
- Remote WebView inspection: off by default (a Diagnostics switch). Phone page: pairing PIN.

## Screens (user, 2026-12-16: three screens, keep the looks and the featured card)

- **Home:** featured card (photo, score, excitement), Live now (RedZone first), Starting soon, Leagues, Your lists,
  Recent (max 4).
- **Browse:** one screen for a league, a list or 24/7. Sections on the left, game rows on the right; a row opens its
  streams in place.
- **Player:** loading, playing, failed and the site's own player are states of one screen. Buttons: Play/Pause,
  Go live, Sources, Games, More (Quality, Audio, Having trouble?).
- **Phone page:** four tabs: Send, Lists, Look, Help (report, Save sample, backup, updates, Diagnostics).
- **Look:** one set of tokens: Sports' text sizes (user, 2026-12-16: match Sports' polish; replaces the old 14 sp floor), one options panel for every menu, 10 colours, one card family, focus = brighter fill
  + accent ring, no scaling. Details in the UI design notes when Phase 2 starts.

## Phases

| Phase | What | Ships to the TV |
|---|---|---|
| 0 | Feature checklist; JS harnesses run in CI; sample folder; `:core` module with the pure rules moved in | Nothing new (Sports/Lab unchanged) |
| 1 | Next skeleton: app state, event log, settings store, browser manager, finder, verifier, one player with the recovery ladder, phone page Send tab, updater, crash recorder | Next plays a sent link |
| 2 | Daily use: lists, reader, recipes, ranks, ESPN scores, Home and Browse, Sources panel, settings import from a Sports backup | Next can be the daily app |
| 3 | Resilience, one at a time with a TV check each: backups, automatic switch, live window, unwrapping, network notes, site-move suggestions | — |
| 4 | Extras and looks: photos, excitement/upset, game tiles, polish | — |

## Gates: Next replaces Sports only when all hold

1. Cold start to a filled home ≤ 5 s; picture ≤ ~10 s on known-good sites; no slower than Sports on the same game.
2. Every list reads the same or more games; every harness fixture passes.
3. A full 3-hour game with no help; stall and "fell behind live" counts no worse than Sports; 7-day failure tally no
   worse.
4. A dead stream moves on in ≤ ~15 s; VPN off gives the plain "network is blocking" message in ≤ ~20 s; an internet
   drop recovers by itself.
5. Three days running with no crash, freeze or memory growth.
6. A site the finder can't handle opens in the site's own player with no popups or redirects.
7. A settings backup from Sports restores fully; self-update works.
8. With the recipes file unreachable or broken, lists still read and pasted links still play.
9. Every kept feature in the checklist is checked on the TV.

## Working rules for the rebuild

- Helpers, when used at all, run on Haiku (user, 2026-12-16). The lead does most work directly.
- Run `:core` tests locally before every push: `gradle -p core test` (see `core/README.md`).
- Run the JS harnesses when an asset script changes (CI runs them too).
- No new feature while more than ~8 checklist items are "built, not checked on the TV".
- Push only with the user's OK (CLAUDE.md).
