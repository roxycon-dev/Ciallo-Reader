# Discover acceptance with a repository refresh

Baseline ownership is read from the Android source and the published 38 IDs; discovery support is separate from search/reading support.

| Behavior | What counts | What does not |
| --- | --- | --- |
| Single-source recommendations | Selecting a verified recommend feed uses its declared route and the site rows in returned order. | Calling a popularity chart a recommendation; adding unrelated search results. |
| Aggregate recommendations | Each participating site must supply a recommendation (or compatible original-site choice under that adapter's previous contract). | Inventing a feed where the source offers none. Generic repository providers with no `recommend` must be unsupported in this view. |
| Category | A native category chip obtains and dispatches its stable ID to the declared same-source route. | Filtering a different list or replacing a failed category with a default list. |
| Ranking | There is an explicitly declared ranking and available range, distinct from suggestions/updates. | Source metadata, an unchecked category label, or artificial rank metrics. |
| Pagination | The controlled next-page request uses the revised parameter/state, no duplicate rows, and no previous revision cursor reuse. | Declaring page 2 without issuing the request, extrapolating extra rows indefinitely, or unvalidated arbitrary next URLs. |
| Opening a card | Tap the real Discover card; dispatch and detail request both use the same original source ID and content ID. | Returning a source display name, calling search as a substitute, or opening a different site silently. |
| Not applicable | The upstream source supplies no verified operation; report unsupported. | Network outage, HTTP denial, login or age restrictions, incomplete adapter, or absence of runtime tests. |

Legacy adapters advertise their native feeds through `BookSource.discoverCatalog` and `BookSource.discover`; those hooks don't demonstrate that a repository-rule change controls them. Some sources offer only one or two dimensions. Evaluate their existing capabilities separately and preserve intentional gates and source identity.

## Controlled Android fixture

`ManagedDiscoverDeviceTest` mounts the production Discover screen and configures its real `DiscoverViewModel` with a normal `SourceManager`. The production backend verifies and commits source-repository compiler snapshots 15 and 16 in one process. HTML is supplied through a controlled, test-only transport; selectors, routing, pagination and source detail are real adapter code. It uses private fixture-only preferences/cache paths. The test verifies actual requests to old and new ranking routes (including the changed page parameter), cards from the revised updates, recommendation and category, and the tapped card's confirmed same-source detail. The controlled detail surface then opens an actual adapter chapter link, takes the chapter image through the exact app media dispatcher, strips caller cookies, decodes the received PNG with Android BitmapFactory and renders the decoded page. The fixture mounts the real Discover surface and real source/media engines but not the production MainActivity navigation graph or reader chrome.

Compiler provenance: `python -B tools/render_discover_test_fixtures.py --updates --out-dir <dir>` in the source repository. SHA-256 rev15: `a003a11d23328f08251ef4c3e7c1eecdff8741eded874cc3a752db050fac4fee`. Rev16: `ca0a92d7d13fc9f05f79faa3ee7070af9be123ef463a2b10ec33a33e42454067`. Both copies must retain LF when applied to a Windows job. Rev16 also pauses the fixture ebook, unrelated to the comic Discover test.

Run on the dedicated emulator with the already-built debug app + androidTest APKs:

```text
adb -s <serial> shell am instrument -w -r -e class com.example.discover.ManagedDiscoverDeviceTest com.aistudio.novelreader.kxmpzq.debug.test/androidx.test.runner.AndroidJUnitRunner
```

Runtime proof of synthetic content is not proof that any live upstream supplies the same feed, authorization, item count or page availability.

Pass `-e catalogProof true` to write `discover-proof.json` and per-operation observations for `discoverRanking`, `discoverRecommendation`, `discoverCategory`, `discoverPagination`, `discoverUpdates`, `discoverDetail`, and `discoverRead` to the test app's unique `discover-proof-*` directory. The APK digest is from the installed package and both catalog digests are computed from the packaged bytes. A successful detail observation records source-route data and stable book ID. A successful controlled read also records the decoded PNG and actual same-source chapter route. The comic fixture does not claim `discoverDownload`. A missing operation is unverified unless independently established as unsupported by that source.
