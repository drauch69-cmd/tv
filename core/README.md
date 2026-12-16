# :core — StreamLink Next's pure rules

Plain Kotlin, **no Android code**. Builds and tests with plain Gradle and a JDK, so an agent session (which has no
Android SDK) can check its work before anything reaches the TV:

    gradle -p core test

(`core/settings.gradle.kts` makes it a build of its own there; CI builds it as a subproject of the repository and
runs `:core:test` with the app's tests.) org.json is compile-only: Android ships it.

Nothing in the Sports app uses this module: Sports keeps its own copies until Next replaces it (see
`docs/rebuild/PLAN.md`).

## Packages (`com.streamlink.core`)

| Package | What | Status |
|---|---|---|
| `rescue` | `Failure`, `RescueStep`, `Ladder` (the one recovery order), `PlayerBrain` (the player's state machine: events in, steps and report lines out) | New, tested |
| `log` | `EventLog` (one log, area tags, pinned lines), `ReportText`, `Redact` (addresses out for "Copy for Claude") | New, tested |
| `store` | `FactStore` (every learned fact: kind, expiry, cap, forget), `Settings` (one versioned document with migrations, backup import) | New, tested |
| `recipes` | `RecipeBook` (checks `recipes.json`; bad file refused, last good copy kept) | New, tested |
| (top level) | Ported from Sports as is: stream address rules (`StreamUrls`, `Headers`, `StreamModel`), ESPN parsing and matching (`ScoreModel`), dates (`DateGuess`), PNG unwrapping (`PngPixels`, `PngText`, `MediaBytes`), list/site helpers (`SavedListModel`, `SiteKey`, `ChannelFilter`, `ListAddress`), looks (`LookRules`, `PhotoFade`, `CityPhotoRules`), `CrashText`, `HostCheck`, `StallStorm`, `EarlyFinish`, `NetBlock`, `SourceMerge`, `UrlText` | Ported with their Sports tests |

## Rules

- No `android.*`, `androidx.*` or Media3 imports. Anything the Android side knows comes in as plain values
  (see `rescue.Facts`, `rescue.ErrorGroup`).
- No clocks or singletons inside: time is passed in, stores take a `TextSlot`.
- Every file has tests next to it under `src/test`. Port a Sports rule together with its test.
- Report lines are written for the user: plain words, no jargon, addresses only as hosts.
