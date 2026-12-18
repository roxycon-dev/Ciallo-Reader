Historical design notes for the reducer. The current implementation is described in [the cache contract](venera-targeted-cache-contract.md).

# Legacy Venera: one explicit source, one proposed replacement

This is a pure Kotlin plan and preview reducer, **not** a wired updater. It never obtains metadata or an artifact, runs JavaScript, accesses a network, adopts remote code from the official catalog, publishes a source, or persists a change. It uses the APK-owned 16-ID allowlist supplied by its eventual trusted caller, never an allowlist from an index response. Nothing is enabled by this branch.

## Existing code at baseline `ad34e1f2`

| Code | Scope |
| --- | --- |
| `SourceManagementScreen.kt:481–498` → `SourceViewModel.kt:210–244` | Independent Venera refresh action calls the legacy channel's full install; official data-only catalog has a different control. |
| `LibraryViewModel.kt:329–352`, `SourceManager.kt:154–184` | Startup uses local legacy cache only, separately from official registry restore. Legacy full snapshot publishes non-imported sources by exact ID; install failure does not publish an empty replacement. A complete replacement may retire omitted legacy entries. |
| `JsSourceRepo.kt:422–465`, `ImportedComicSources.kt:86–118` | Legacy declared source key and static declared search capability are checked via Acorn without evaluating plugin code. The static `version` label may default to `1.0.0` if the declaration is absent. This is not proof of runtime/API or saved-item compatibility. |
| `JsSourceRepo.kt:215–242,327–404` | Content-addressed raw script cache and full snapshot persistence already exist. An indexed source that fails staging retains its exact old record when available; a successful install may remove omitted records. Neither behavior implements a single-key replacement. |
| `JsComicSource.kt:98–115`, `ManagedSourceCatalog.kt:106–124` | Runtime ID is exactly `js_` plus the Venera key. `js_copy_manga` and `js_copy_manga_multi_accounts` are two separate catalog identities, not aliases. |
| `JsSourceEngine.kt:249–251`, `venera/_venera_.js:1372–1378` | Current Venera runtime reports `APP.version = 1.7.0`; do not confuse the engine compatibility surface, Android version, index revision and script's own label. |
| `JsMessageHandler.kt:50–60`, `JsCookieJar.kt:15–16` | Existing non-imported plugins may use a shared cookie jar. Exact registry identity does **not** establish account/session isolation or compatibility after any code change. |

## Proposed metadata contract

1. Reject background or official-catalog intent. The eventual app UI must create `EXPLICIT_SOURCE_SELECTION` only for that exact user selection; the enum alone is not an authorization boundary.
2. Join the canonical selected `js_…` ID, exact intended index key, the **static** artifact-declared key and exactly one installed, Venera-owned row. No filename, title, case folding, suffix guessing, nickname, default replacement or prefix alias can establish identity. A missing, ambiguous, local-import or mismatching row is not re-created/downcast.
3. Accept only an already statically validated descriptor. `stagedBlobSha256` is the digest of the exact to-be-addressed staged bytes, not a version claim in the upstream index. The canonical filename must match that digest. This reducer neither verifies any bytes nor makes downloading executable content safe; that would be a different, separately reviewed path. An index-advertised version is deliberately not an input. Version labels stay opaque (same label can accompany different bytes); an inconsistent label for the exact same known bytes fails closed.
4. Produce one compare-and-swap preview, preserving row order and every untouched row by reference. A concurrently changed/deleted/duplicated selected record invalidates the preview; updates to other rows are retained. A rejected or unchanged proposal returns the original list. The reducer has no access to the user's enabled/source selection, preferences, directories, saved books, chapter IDs, accounts or cookies.
5. Every replacement proposal explicitly reports `STATIC_ONLY_SAVED_IDS_UNVERIFIED`. Keeping `sourceId` exact does not prove old book and chapter IDs still resolve. Nothing in the proposal changes those saved identifiers or opens, relogs, reads or downloads content.

For a future pinned-action caller, **before** `decide`, independently compare the approved pin, exact upstream commit and path/filename, and original raw-byte digest. Require an explicit static Acorn version declaration matching the approved pin; an implicit parser default cannot meet that evidence requirement. Also bind these verified raw bytes to the staged local blob (including any local storage framing) before constructing the descriptor. The reducer sees the staged digest/filename only, not the pin or raw artifact, and cannot prove provenance, runtime/API version compatibility, or continuity of saved book/chapter identifiers. That precondition is not implemented by this branch.

The intentionally small offline fixture is `tools/fixtures/ManualVeneraRefreshPlanFixture.kt`. Compile exactly that file with `app/src/main/java/com/example/source/js/ManualVeneraRefreshPlan.kt`, using the existing offline Kotlin compiler/stdlib only, and run `com.example.source.js.ManualVeneraRefreshPlanFixtureKt`. It tests both copy variants independently, a successful ordinary proposal beside a failed multi-account proposal, unavailable/ambiguous selections, disallowed owners and intents, stale selection, metadata rejection and unaffected rows. Do not run the existing live health check or re-run the earlier Android receipt suites for this proposal.
