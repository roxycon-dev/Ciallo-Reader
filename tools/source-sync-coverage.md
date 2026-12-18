# Source sync coverage baseline and acceptance

This sheet is for Android v1.9.10 (304), source Git commit `86e0949f`, and the artifact `app/src/androidTest/assets/catalog-304-public.json` (published v1 revision 1, 38 IDs). A row is **not** a claim the upstream currently loads, that the user is authorized to access its content, or that it migrated to the new repository. Native/bundled adapter names and old-repository keys document ownership, not runtime success. The published v1 revision had **zero configured operational overrides**, although the compiled 304 client has some override hooks for 4 rows.

- **S** search, **D** detail, **C** chapters/catalog, **T** readable novel text, **P** comic-image page links, **F** downloadable whole book. On comics the baseline has reader-derived downloading in the app, not a whole-book URL from `getDownloadInfo`.
- The "304 repo hooks" column is granular: a search result container hook alone does **not** qualify a comic as independently repairable. EPUB creation from chapter text, including downloads generated locally by an adapter, is not interchangeable with a proven upstream direct file.
- `legacy-venera` is the old repo-script pathway, **not** Kotlin support for execution from the official data channel. A migration must demonstrate continuity of IDs/progress and permitted core behavior before replacing it; disabling, listing, or changing a display title cannot pass.
- Essential operations are normally S/D/C/T (novel), S/D/C/P (comic), S/D/F (ebook and Wenku8 whole-book source). Additional downloads, discovery, accounts and browser gates are separate from the essential result.

| ID | Kind | 304 implementation | Provider | Implemented shape¹ | 304 repo hooks | Continuity / policy to verify |
| --- | --- | --- | --- | --- | --- | --- |
| `zlibrary` | ebook | native | `ZLibrarySource` | S D F | none | Z-Library-specific service/session and format flow; do not relay credentials |
| `auto_novel` | novel | native | `AutoNovelSource` | S D C T F | none | Source-specific reader/catalog APIs and saved ids |
| `wenku8_library` | novel | native | `Wenku8LibrarySource` | S D F | none | Native whole-book EPUB; no per-chapter web read endpoint |
| `ixdzs8` | novel | native | `IxdzsSource` | S D C T F | none | Native route and chapter identifiers |
| `quanben` | novel | native | `PublicNovelSource.QUANBEN` | S D C T F | none | Public HTML; native EPUB packager |
| `ihuaben` | novel | native | `PublicNovelSource.IHUABEN` | S D C T F | none | Separate public search host; preserve chapter access limits |
| `sfacg` | novel | native | `PublicNovelSource.SFACG` | S D C T F | none | Several fixed hosts; public chapters only |
| `fanqie` | novel | native | `PublicNovelSource.FANQIE / FanqieGateway` | S D C T | none | Public/official path only; protected chunks or API changes not resolved by arbitrary config |
| `sudugu` | novel | native | `WebNovelSource.SUDUGU` | S D C T F | C T | Public catalog and reader selectors; preserve native book/chapter ids |
| `biquge_co` | novel | native | `WebNovelSource.BIQUGE_CO` | S D C T F | C T | Public catalog and reader selectors; preserve native book/chapter ids |
| `dingdian888` | novel | native | `WebNovelSource.DINGDIAN888` | S D C T F | C T | Public catalog and reader selectors; preserve native book/chapter ids |
| `xyuzhaiwu` | novel | native | `WebNovelSource.XYUZHAIWU` | S D C T F | none | Separate multi-page catalog; historical connectivity problems require separate evidence |
| `xbookcn` | novel | native | `XbookcnSource` | S D C T F | none | Native chapter and whole-book generation; preserve saved ids |
| `alicesw` | novel | native | `AliceSwSource` | S D C T F | none | Station reader protocol, guest limits, login/CAPTCHA and access decisions remain local |
| `copymanga_novel` | novel | native | `CopyMangaNovelSource` | S D C T F | none | Special novel-volume representation; preserve blank-text illustration volumes |
| `mangadex` | comic | native | `MangaDexSource` | S D C P | none | Public API + native page-server routing and UUIDs |
| `js_bilimanga` | comic | bundled-js | `assets/js_extra/bilimanga.js` | S D C P | none | Site verification remains user-operated |
| `js_vomic` | comic | bundled-js | `assets/js_extra/vomic.js` | S D C P | none | Existing account/login flow and media URLs |
| `js_pufei` | comic | bundled-js | `assets/js_extra/pufei.js` | S D C P | none | Public reader data + native image handling |
| `js_aimanhua` | comic | bundled-js | `assets/js_extra/aimanhua.js` | S D C P | S | Keep multilingual search and no recommendation results |
| `js_nineteen` | comic | bundled-js | `assets/js_extra/nineteen.js` | S D C P | none | Source-specific paths and feed/layout behavior |
| `js_xipi` | comic | bundled-js | `assets/js_extra/xipi.js` | S D C P | none | Source-specific paths and feed/layout behavior |
| `js_copy_manga` | comic | legacy-venera | `JsSourceRepo: copy_manga` | S D C P | none | Separate stable book/chapter cache |
| `js_copy_manga_multi_accounts` | comic | legacy-venera | `JsSourceRepo: copy_manga_multi_accounts` | S D C P | none | Multiple account namespaces; not equivalent to standard source |
| `js_hot_manga` | comic | legacy-venera | `JsSourceRepo: hot_manga` | S D C P | none | Existing mature-source policy must be retained |
| `js_picacg` | comic | legacy-venera | `JsSourceRepo: picacg` | S D C P | none | Existing account/source admission boundaries must be retained |
| `js_nhentai` | comic | legacy-venera | `JsSourceRepo: nhentai` | S D C P | none | Existing mature-source policy must be retained |
| `js_ehentai` | comic | legacy-venera | `JsSourceRepo: ehentai` | S D C P | none | Mature-source policy and native resolution of reader pages |
| `js_wnacg` | comic | legacy-venera | `JsSourceRepo: wnacg` | S D C P | none | Current search patch and mature-source policy |
| `js_jm` | comic | legacy-venera | `JsSourceRepo: jm` | S D C P | none | Mature-source policy and compiled reader/data/image behavior |
| `js_hitomi` | comic | legacy-venera | `JsSourceRepo: hitomi` | S D C P | none | Existing mature-source policy and image behaviors |
| `js_comick` | comic | legacy-venera | `JsSourceRepo: comick` | S D C P | none | Availability and substitute IDs require independent evidence |
| `js_manwaba` | comic | legacy-venera | `JsSourceRepo: manwaba` | S D C P | none | Source-specific stored work and chapter identifiers |
| `js_goda` | comic | legacy-venera | `JsSourceRepo: goda` | S D C P | none | Source-specific stored work and chapter identifiers |
| `js_mxs` | comic | legacy-venera | `JsSourceRepo: mxs` | S D C P | none | Mature-source policy and compiled patch to page loading |
| `js_manhuaren` | comic | legacy-venera | `JsSourceRepo: manhuaren` | S D C P | none | Compiled legacy chapter-URL patch and saved IDs |
| `js_hcomic` | comic | legacy-venera | `JsSourceRepo: hcomic` | S D C P | none | Existing mature-source policy must be retained |
| `js_mycomic` | comic | legacy-venera | `JsSourceRepo: mycomic` | S D C P | none | Site verification remains user-operated |


¹ Method/call shape from code observation, not successful live responses.

## Candidate v2 controlled Android test

`ManagedRuntimeCatalogDeviceTest` activates two plain repository snapshots through the real Android v2 decoder/backend and `AtomicFile` store in **one APK process**. The input bytes are real output of the source repository compiler (`python -B tools/render_runtime_test_fixtures.py --out-dir <dir>` in the source checkout), committed as test-only assets. Revision 11 SHA-256: `ed645cc698f86878313c0044a53cde00c62e686c36da631fa1c0a1ba66ea0555`; revision 12 SHA-256: `20b6defce84aa2a76e50551b336c8e626889bb3f08c7627962094a123dcd089c`. The original 38 stable entries are retained. The same compiled SUDUGU, BIQUGE_CO and DINGDIAN888 instances change the route/parameter that produces results, detail selection, directory selection and body selection; fixture book IDs are stable and old chapter IDs remain recognizable. Three `repo_` fixture entries are absent before sync and become real, categorized `BookSource`s registered with the application's `SourceManager`. The test follows search→detail→catalog→novel text or comic pages, and search→detail→same-origin EPUB download for ebooks. The comic pages and ebook travel through the real protected media dispatcher with synthetic upstream bytes; the assertions check target binding, drop caller cookies/auth and compare bytes. The synthetic responses are only injected via parser transports; HTTP/DNS/CDN uptime, account behavior, ebook import and real image decoding are **not** claimed. A snapshot with an invalid adapter, removal or kind change is rejected, as are lower/same-version replacements and the last good behavior remains available. A fresh manager/backend also restores the accepted snapshot offline and re-applies the user's selected and disabled sources while proving network is not used.

**Execution once merged, on a dedicated emulator**, from Windows (one Gradle command/build at a time, D TEMP/TMP):

```powershell
.\gradlew.bat :app:assembleDebug :app:assembleDebugAndroidTest --no-daemon --max-workers=2
.\tools\run-source-sync-acceptance.ps1 -DedicatedAvd -Serial emulator-5554 `
  -AppApk <built-debug-apk> -TestApk <built-debug-androidTest-apk> `
  -EvidenceFolder D:\proof -GateScript D:\Ciallo-FullCatalog-20261218\root-acceptance\catalog-release-gate.py
```

The evidence opt-in hashes the actual installed APK and writes real per-operation outcomes; a successful fixture test is only partial scope. The existing source evidence is intentionally partial unless all required real changes are exercised. The gate's current schema reads one primary new-source case (novel); the two other added cases are recorded in `otherAdded`. Add separately backed runtime evidence for each migrated source. Add live upstream samples where accessible and allowed; if the source serves a login/age barrier or rejects access, report this instead of bypassing it or inventing proof.
