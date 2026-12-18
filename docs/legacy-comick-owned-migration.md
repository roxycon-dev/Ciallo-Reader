# ComicK: same-ID migration candidate (offline, not released)

This checkout is an isolated candidate based on app revision `6542be62`. Its Android fixture catalogs are **not** publishable source definitions. All documents, titles, chapter data and PNG pixels used in the fixture are created by this project; the mock interceptors never make network calls. No legacy provider script was copied or run.

## Updating the existing provider

The v2 runtime catalog already permits a constrained `nativeComic` profile for `js_comick`. Adding such a profile selects the APK's independent public, safe-rated anonymous implementation; it does not create a second source. The existing `slug//title` book key and `bookKey + U+0001 + hid//type//number//lang` chapter keys are reused exactly. A catalog revision may update routes and parser fields; it does not migrate, rewrite, or remove shelf rows, bookmarks, stored download IDs, or local PNGs. Repository pause keeps the legacy ID visible as unavailable, retains the enablement setting, and does not replace a local provider.

The fixture tests the same saved identity across a catalog update. An upstream title rename may still produce a different search result key because the legacy identity contains the title. An existing key continues to open by slug; there is no shelf alias migration here.

Cold chapter workers now read app source preferences before selecting the provider. A disabled ID never starts an online chapter job. A catalog pause never starts an official or cached legacy job. An existing local same-ID definition wins, even if it does not support comic downloads; it is not silently replaced. This branch does not touch a locally completed chapter. With no installed managed profile or pause the old cache remains the fallback.

## Optional discovery contract

`discoverPath`, `discoverDocumentId`, `discoverRowsKey` must all be populated or all be absent, under `nativeComic` for `js_comick` only. Existing ASCII path, element ID, JSON property and restricted-route rules apply. The app reads a relative same-origin path, uses GET with a fixed `page` parameter, and expects a matching inert `application/json` element containing the defined safe-result rows. The optional `pagination` object with `current_page` and `last_page` is required to follow page 2. Only a public updates feed is supported: at most 20 pages of 120 rows, supplied order, no personalized browsing, filters, recommendation or ranking migration. A card opens the same adapter's normal detail endpoint and carries its old ID. The completed repository compiler must mirror these optional fields before generating any publishable profile.

The parser will not execute JavaScript, follow redirects, reach arbitrary hosts or relay user credentials. The HTML access gate rejects visible blocks before extracting inert JSON; marked hidden or disabled DOM nodes are not read. Explicit denial indicators in JSON stop parsing. Images use the existing protected dispatcher and fixed companion host list. A refused image stays refused, with no fallback request or forwarded response body. When a publicly advertised image cannot be fetched under those rules, the site remains unavailable in this reader.

## Callable Android fixture acceptance

Class `com.example.source.sync.LegacyComickMigrationDeviceTest` (AndroidJUnit4), three independent methods:

1. `legacyComickCoreMediaAndShelfTwoSnapshots`: one runtime/store/manager activates rev 71 and 72 from loaded asset bytes; checks actual search author, synopsis, order, read URLs, decodes self-authored 2×2 vs 3×2 PNGs through the protected media dispatcher, and checks a separate synthetic denial stays 403. A preexisting Room book, bookmark and local page do not change; an invalid next revision does not replace atomic bytes or provider.
2. `legacyComickDiscoverTwoSnapshotsAndGates`: checks actual discovered cards and page 2, cross-links same-ID card → detail, rejects unsupported filter/ranking contracts and marked-hidden, gated or 403 documents.
3. `legacyComickPauseAndLocalCollisionUseSameWorkerOwnership`: checks disabled state survives a revision, a paused placeholder remains visible, and local same-ID provider takes precedence for both browsing and cold-worker selection.

These are fixture cases, not claims about an actual handset, live origin or release. The earlier documented live chain reached public metadata/directory (122 rows; 32 reader URLs) but the live first image returned HTTP 403. This task did not retry it. Go-live still requires a publisher-authorized, normally accessible public safe-media entry point with successful representative chapter/image access, actual confirmation of the upstream public updates document (no assumption that the fixture shape exists there), coverage review for unsupported legacy discovery entry points, matching CI policy, and Android integration acceptance. A denied site is not activated by a synthetic pass.

Regenerate the owned asset snapshots with Python from the repository root: tools/generate_legacy_comick_owned_fixtures.py. Never publish these assets to a real catalog.
