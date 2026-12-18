# Managed comic migration, Android candidate only

This is an unshipped Android-side candidate. Repository data cannot supply JavaScript, bytecode, a hostname, an authentication policy, request headers or a reading ticket. Six bundled scripts receive data only through an APK-owned entry point. Existing source IDs, works and chapter IDs are retained. A changed rule snapshot clears derived catalogue caches, not favorites, accounts or offline downloads.

| Source | Fields with a runtime consumer | Not covered |
|---|---|---|
| mangadex | Official fixed API paths (search, detail, feed, metadata, pages, tags, update, browse), search field and limit | Response schema, provider or media changes, legacy mirror |
| js_aimanhua | Verified search grid class, chapter list key, reader row class | Reader identity and pricing checks are unchanged |
| js_bilimanga | Search title, detail title, chapter link, reader image classes | Search CAPTCHA/limit and unlisted CDN |
| js_nineteen | Search card, detail title, catalogue list key, reader row class | Reader permission verification unchanged |
| js_pufei | Detail title, selected catalogue subsection, public image-list field | Decoder, authorization and providers unchanged |
| js_vomic | Search/detail/catalogue title and description keys | Account, session, reader images and authorization unchanged |
| js_xipi | Search result/page-count fields, detail title, chapter list and image payload keys | Reader format, identity, lock checks unchanged |
| js_comick | Dormant APK-built anonymous safe-rated replacement, search/detail/catalogue/reader routes and document fields, old book/chapter storage keys | Live CDN 403; not offered by default. Discovery/ranking and restricted content not migrated. |
| js_copy_manga | Legacy | Native replacement not delivered |
| js_copy_manga_multi_accounts | Legacy | Native multi-account replacement not delivered |
| js_hot_manga | Legacy | Native access-policy replacement not delivered |
| js_picacg | Legacy | Login-required flow not replaced |
| js_nhentai | Legacy | Access/rating rules not replaced |
| js_ehentai | Legacy | Lazy reader/account and rating policy not replaced |
| js_wnacg | Legacy | Reader and rating policy not replaced |
| js_jm | Legacy | Reader/access policy not replaced |
| js_hitomi | Legacy | Search/image/rating rules not replaced |
| js_manwaba | Legacy | Native replacement not delivered |
| js_goda | Legacy | Native replacement not delivered |
| js_mxs | Legacy | Reader/access policy not replaced |
| js_manhuaren | Legacy | Public search observed separately; native reader not migrated |
| js_hcomic | Legacy | Reader/access policy not replaced |
| js_mycomic | Legacy | Verification and session not silently replaced |

An alternate image selector produces anonymous HTTPS media through APK allowlisted endpoints and DNS/redirect-safe transfer. It does not pass cookies or arbitrary headers. An unknown CDN, unsupported scheme or access denial is an explicit error, not a reason to try another host or identity. Unchanged bundled rules retain their stock path.

One same-origin, anonymous Windows ComicK run identified title ID, a safe work and identical legacy chapter IDs, 122 chapter rows over three pages, and 32 image URLs. The first image returned HTTP 403 with both a range probe and ordinary GET. No browser session or credentials were used and no denial was bypassed. Local synthetic tests separately exercise the four core stages, exact saved ID compatibility, lock rejection and off-origin media rejection.

Targeted validation in the offline candidates: the Node fixture runs the checked-in adapter scripts and pinned AST instrumentation across all six sources (27 passed, including one rule-change behavior test per source and Pufei rule/cache isolation). The ComicK and MangaDex rules compile in Kotlin 2.0.21. Four JUnit tests passed against production Kotlin classes with ordinary JVM test transports, not a device. Android integration and live media require separate verification.

### Follow-up check: MangaRen

Anonymous public-search and work requests returned HTTP 200 (22 search entries for 西游记, three actual volumes for the selected work). The saved first-volume URL also returned HTTP 200, but the only static reader element was an empty div, with no source URL, public JSON image manifest or navigable next-page link. The packed site script was not executed or unpacked. This does not prove the original app is broken or its CDN failed; it shows the native declarative candidate has no verified reader input. Keep existing reading unchanged rather than activating a partial replacement.
