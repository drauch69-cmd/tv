# Test samples for the rebuild

Recorded pages and reports become tests, so a fix proven once never silently breaks again.

**The repository is public.** Never commit anything the user sent as-is: no real site names, addresses, emails or
report text. Only commit hand-made or sanitized copies, like the existing harness fixtures.

## Where samples live

- **List pages:** `app/src/test/js/fixtures/*.html` (checked by `check-list-extract.js` / `check-list-expand.js`;
  CI runs them in the `harnesses` job).
- **Stream pages:** `app/src/test/js/start/` and `app/src/test/js/links/` fixtures (player start, source buttons,
  page sources).
- **Recovery cases:** `core/src/test/kotlin/com/streamlink/core/rescue/` — a report's sequence of failures becomes a
  `PlayerBrain` test (events in, expected steps out).
- **Recipes:** `RecipeBookTest` checks the shipped `recipes.json` on every build.

## Turning a "What happened?" report or Save sample into a test

1. Strip it: replace every address with `<address N>` (the app's `Redact` does this for "Copy for Claude"), every
   site or team name that isn't needed with a stand-in.
2. Keep only the structure that matters (the page's element layout, the order of failures and their timings).
3. Add the fixture and the test in the same commit as the fix it proves.
