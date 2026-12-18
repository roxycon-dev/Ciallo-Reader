# Batch F: Alice ordinary public heat list, controlled only

The sole new repository field is `alicesw.nativeNovel.discoverHeatCardClass`. Its value
is one permitted ASCII class token, not a selector, host, URL, header, field mapping,
HTML expression or script. The synthetic r81/r82 cases select `board-card-old` and
`board-card-new`; inherited E64 fields and all other entries are unchanged.

- The first-party `https://alicesw4.homes/search` and deterministic `?page=N`
  are App-owned. GET uses the existing isolated public transport, without Cookie,
  authorization, redirects, mirror selection, or verification fallback. A 401,
  403, 3xx, gate or unidentified list is a failure, not a prompt or legacy fallback.
- Parse only visible, scoped `article` cards and the fixed ordinary detail href
  shape `/books/{public bookNo}`. Hidden, recommended, external and query-bearing
  links are outside the list. The next cursor is accepted only if it resolves to
  the App-generated exact next-page form. No card triggers detail fetching.
- The controlled test compares the *same visible fixture card* with the existing
  native parser. The exact `SearchBook.id` is the existing public book number,
  including leading zeroes. It does not establish an authorized internal API ID.
  Original detail clicks and their existing site permissions are unchanged.
- The only test entrypoint is
  `com.example.source.sync.ManagedAliceHeatBatchFTest#aliceSwPublicHeat`.
  It reads real compiler outputs r81/r82, checks their exact digests and the
  unchanged E64 entries, installs them through the runtime backend and Android's
  atomic store, and validates the active rules on owned HTML with one source
  handler. After both revisions and boundary checks pass, only
  `discoverHeatRanking` and `discoverHeatPagination` may emit controlled receipts.
  No E searches, categories, favorites, updates, detail, reader or download are run here.

The previous, single real ordinary GET to the native first-page URL observed HTTP
200, 30 structurally identifiable public cards and a same-path second-page link.
The link was not followed. That limited metadata observation is not a statement
about authorizations, correctness of the native site ordering, a licensed API,
public detail accessibility, or reading/downloading. This patch adds no such proof
or route. Real-site verification, Android execution and publication were not done here.
