# Native novel/ebook rule coverage (Android candidate)

This is the application adapter side of the versioned official catalog. It does not modify the published catalog, any APK, a local user's settings, their library, or source authentication.

`nativeNovel` is a source-specific flat string map. Paths are literal HTTPS same-host paths; application builds the requests, book IDs, and fixed fields. Route overrides for public programmatic sources use an isolated client with no cookies, authorization, proxy, or redirects and reject unexpected host, port, response type, HTTP status and non-public DNS. Authenticated adapters accept **extraction-only** rules after the existing trusted app path checks the response. All discovery routes and origins remain app-owned unless explicitly described below. Absent fields and absent profiles use shipped defaults; local/imported sources are not affected. Routes never allow credentials, userinfo, path traversal or redirects.

| Source ID | Catalog-adjustable behavior | Still app/site-owned |
| --- | --- | --- |
| sudugu | public search path/key/form result rows/link/author/synopsis, detail fields, TOC links, readable body, within-chapter next-page anchor | hostname, POST method and constant fields, canonical book/chapter identity, pagination identity checks |
| biquge_co | same four operations as sudugu | same (site-specific URL/identity rules remain fixed) |
| dingdian888 | same four operations as sudugu | same (site-specific URL/identity rules remain fixed) |
| xyuzhaiwu | same four operations as sudugu | legacy GBK form, canonical URL/identity and paginated TOC validation; no availability claim |
| quanben | GET search path/key/result extraction, detail fields, TOC suffix/link selection and JSONP content field, readable body | JSONP framing, same-book IDs, text/illustration parser and protected-content checks |
| ihuaben | GET search path/key/result extraction, detail fields, public TOC endpoint prefix and JSON list/title keys, readable body under actual public-render marker | publisher access statuses, route identity and login/download policy |
| sfacg | GET search path/key/result extraction, detail fields, TOC route prefix/selectors, readable body | canonical search/site origins, paid chapter checks, chapter identity |
| auto_novel | public API search path/key/list and localized titles, detail route prefix, chapter list/title fields, chapter route prefix and original paragraph key | provider identity validation, translated paragraph completeness and native file download URL |
| wenku8_library | public search/detail path, search key/list and display title, author and synopsis | canonical downloadable EPUB resolver; there is no native web TOC/reader for this source |
| ixdzs8 | search cards/link/author/synopsis, detail display extraction, TOC list/title fields, reader selector | existing website verification/credentials and validated canonical paths |
| xbookcn | search cards/link/author/synopsis, detail fields, TOC links, reader selector | existing website verification/credentials, request origins/paths and canonical IDs |
| alicesw | already-authorized JSON search list/title/author/synopsis, TOC list/title, optional renamed clear chapter body **only if** the existing response explicitly marks the chapter readable | approved site's endpoint, account/login/denial and reader tickets/encoded formats; no added ticket generation, decryption or bypass here |
| copymanga_novel | fixed public API host pool search path/key/results, detail prefix/title/synopsis, TOC prefix/list/title | original volume API, text file/asset handling and authorization |
| fanqie | fixed public official search and directory route/key mapping for list/title; title applies to official search cards | fallback indexing/details, chapter-provider integrations and authorization; no remote override of chapter text |
| zlibrary | scope existing HTML result-card parsing and adapt detail heading/author | authorized domains/credentials/EAPI fallback/access checks and download protocols; not a standalone generic ebook driver |

The first version of this lane does not permit arbitrary native protocol, domain, authentication or DRM changes. Adding an override for any of the above still requires validation against the changed site and the existing stable identity. A catalog profile being present is not an upstream site pass. Keep discovery overrides and special auth capability out of this count. Tests must not treat metadata-only rules as successful full-source replacement.

## Optional hostname migration

Only `sudugu`, `biquge_co`, and `dingdian888` may set `nativeNovel.origin`.
Use a canonical lowercase HTTPS origin, e.g. `https://reader.example.org`;
no path, port override, userinfo, query or fragment. The public DNS policy
is enforced on the **actual connection**. Moved hosts never receive app
cookies or authorization headers; redirects and source links to a different
origin are not followed. The source's native GET/POST format and stable book
and chapter paths remain unchanged. If the new host changes the identity
scheme, search protocol, or requires authorization, this setting alone
cannot migrate that source.

Search (including its existing query fallbacks), details, TOC sequences and
chapter pagination use a stable origin per operation. A catalog revision
received midway through one of these operations applies the next time the
source is called. The exported share URL uses the active origin; previously
copied URLs outside the app cannot be redirected by it. Bookshelf IDs,
chapter IDs, and existing download-queue markers do not include the new
origin. Download worker uses the existing stable marker to identify the book,
then loads its chapters from the source's active origin. One synthetic-flow
test swaps origins between TOC pages and verifies this identity preservation.
No live migration or authorization claim is made.

## Existing native discovery

A source with discovery hooks is not proof that its upstream is online. The
application has native discovery implementations for 9 of the 15 source IDs.
The other six (`sudugu`, `biquge_co`, `dingdian888`, `xyuzhaiwu`,
`copymanga_novel`, `zlibrary`) have no native discovery feeds in this
baseline. No recommendation list or ranking was manufactured for them.

| Source ID | Existing discovery operations | Catalog repair scope |
| --- | --- | --- |
| quanben | original recommendations, topical navigation/categories, source pagination; no separate upstream rankings | category/card extraction, link/metadata selectors, navigation and up to three existing public route substitutions |
| ihuaben | recommendations, channels/categories, updates, seven-day and new-book charts, pagination | same public HTML configuration; original category/sort query semantics remain app-owned |
| sfacg | recommendations, categories, updates, popularity/new/sales/ticket charts, source pagination | same public HTML configuration; existing special JSON paging route remains a strictly parsed JSON path |
| ixdzs8 | original recommendations, topical categories, recent updates, overall/daily/monthly charts | authorized existing HTML category/card extraction only; route preferences and verification remain in App |
| xbookcn | original recommendations, updates, genre/tag lists, popularity chart and pages | authorized existing HTML category/card extraction only; no remote URL or credential changes |
| auto_novel | public Syosetu and Kakuyomu daily ranks/genre lists, native supported pagination; no public guest recs/updates | same public API path/map aliases and result/title keys; platform and ranking/paging parameters unchanged |
| wenku8_library | recommendation, updates, popularity grades, tags, local pages over complete public metadata | aliases for public index/category URLs, list/category/title/score keys; no sharing new metadata across profile revisions or into old disk cache |
| fanqie | recommendation, updates, top lists, male/female categories and source paging | fixed public host catalog routes and recommendation/updates/top/category list keys and title key; no changes to reader/download protocol |
| alicesw | public or site-authorized hot/favorite/update feeds and categories/pages | approved-route HTML cards and JSON category/list/title mapping only; no new access scope, tickets, credentials, cursor paths, or gateways |

For the public discovery routes, a pair like
`discoverRoute1FromPath: "/rank/original.html"` plus
`discoverRoute1ToPath: "/rank/v2"` changes the actual source request without
renaming the selected board ID. Pairs are complete, unique and non-chained;
a path cannot set a query, origin, request method or credentials. Fixed
query parameters and source identity remain app-owned. New HTML extraction
requires both `discoverCards` and `discoverLink`, and rejects hidden and
off-origin results.

Discovery caches are partitioned by the effective source configuration.
A synthetic integration fixture changes a ranking route on the same engine
instance, confirms the old ranking cache is not reused, keeps the board ID
and ordering, and follows only a valid same-origin next page. This is an
adapter-level test, not a promise that all feeds are live upstream today.
