# Batch D MangaDex controlled Android acceptance

This is a candidate for the single `mangadex` ID and the official API-backed `mdapi:` work IDs / `mdapich:` chapter IDs. It neither changes the published repository nor uses the legacy site for test content.

The exact compiler input is `tools/fixtures/comic-batch-d-mangadex-profiles.json`. A single Android adapter instance is built with the default catalog registry provider. The tests install compiled catalog revisions 51 and 52 through the app's real atomic store and check the actual changed response returned to each caller. The production JSON never contains synthetic paths. The closed-world interceptor responds only to documented official API URLs and one real official media-host string; the test never connects to those hosts. Artwork is our own synthetic color blocks. A second DNS guard leaves no test route to the network. These tests exercise the Android native adapter and Discover model, not Compose screens or a real device/network.

| Existing operation | Catalog change | Evidence the device test checks |
| --- | --- | --- |
| Search | `searchLimit` 2 → 3 | Same original Unicode/punctuation query and fixed safe content ratings, 2 vs 3 actual API-shaped work cards; primary work ID and the ordinary multilingual title behavior preserved. |
| Detail | `coverSize` 512 → 256 | A real metadata response shape with the same stable work, author, artist and synopsis; the official same-host cover path changes and the authored JPEG actually decodes at the selected width. Only the two documented thumbnail sizes are legal. |
| Chapter catalogue | `catalogPageLimit` 55 → 60 | Genuine manga feed limit and offsets change, but all 61 chapter IDs are still present and in order. Bounds 50–500 avoid a repository-controlled tiny requested pagination size. |
| Chapter images | `chapterImageQuality` `original` → `data-saver` | On the same original chapter ID, one official manifest provides both documented variants. Android range-probes and decodes the selected authored PNG. The old saved standalone chapter UUID reads the same first page as the current chapter ID. The new variant fails visibly on 403/404 (no original-quality retry, no mirror requests, no challenge changes). |
| Discover | `discoverPageLimit` 2 → 3 | Native tag/category selection with the real tag filter, Popular/New/Completed rankings with real sort/status filters, Latest updates by chapter visibility and work identity, second page offsets/ranks, and a selected category card opening the same work and first decoded page. Existing fixed translation/language and safe ratings are not changed. |

The production defaults stay at 512px, original quality, and the existing 500-item chapter limit; there is no MangaDex user-side source-image quality override in this baseline. Local reader enhancement and settings are not touched. The new variant cannot supply a URL, a new host, credentials, cookies, redirects, or a permission escalation. It chooses a named field from the official same-chapter manifest and only accepts an official uploads host or a recognized `.mangadex.network` host for that new variant. An unrecognized CDN is a limitation, not a signal to fall back. No new recommendation feed, downloadable test, UI acceptance, or legacy HTML route replacement is claimed.

Independently reproduced upstream 302 to MangaDex's validation page remains an unresolved public availability blocker. The earlier user-initiated official-browser link is not evidence that the in-App API now serves chapters. Official policy also requires MangaDex and scanlation-group attribution; this synthetic acceptance does not verify app-wide compliance, obtain new content permission, or add telemetry/reporting for volunteer image nodes. No challenge, verification, paid or login response was simulated as accepted. No additional upstream traffic was generated.

Primary references: [official MangaDex OpenAPI](https://gitlab.com/mangadex-pub/mangadex-api-docs/-/raw/main/static/api.yaml), [official cover variants](https://gitlab.com/mangadex-pub/mangadex-api-docs/-/raw/main/03-manga/covers.md), and [official chapter-image variants and policy](https://gitlab.com/mangadex-pub/mangadex-api-docs/-/raw/main/04-chapter/retrieving-chapter.md).

Only D targets (no re-run of previous MangaDex challenge tests or A/B/C):

* `com.example.source.sync.BatchDMangaDexDeviceTest#mangaDexCore`: `search`, `detail`, `catalog`, `chapterPages`.
* `com.example.source.sync.BatchDMangaDexDeviceTest#mangaDexDiscoverModel`: `discoverCategory`, `discoverRanking`, `discoverUpdates`, `discoverPagination`, `discoverDetail`, `discoverRead`.
