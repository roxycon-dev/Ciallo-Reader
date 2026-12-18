# Batch A: Quanben public operations (local review, not enabled)

Base: Stage5 `4e452603823f0cd5002629bb9c48969edf648573`. No production release,
device action or upstream operation ran in this lane. Do not publish the QA routes
or fixture selectors to the official channel.

## What is independently known

The existing 02:41Z anonymous public audit under `novel-live-audit/results/quanben.json`
found normal `GET /index.php?c=book&a=search&keywords=…` (200, 33 results), `/n/xiyouji/`
(200, title), `/n/xiyouji/list.html` (200, 47 observed HTML links), the first chapter's
public `#content` (200, 6975 characters at the extraction point) and the homepage
discovery (200, 153 observed links). The concrete shipped search selectors are
`.list2` and `h3 a[href]`; the first `.list3` is the default chapter container.
Neither this work nor that audit proves complete EPUB/download, a hotfix against
new upstream markup, or permission for third-party redistribution. The limited,
separate author seed remains under `quanben-author-evidence` and is not rev21/22.

## Candidate Android change

- Retain owned existing HTTPS origin, source/slug/chapter IDs, fixed search fields
  and public category/routes. Restrict shared strict native HTTP hosts to the
  appropriate site's true host allowlist; managed Quanben book/chapter links
  remain validated, not broadened by any author data. Ordinary unconfigured
  requests retain their legacy client and compatibility.
- Configure real search paths, query names and selectors with existing schema
  fields. Configured titles/authors/synopses change actual parsed detail fields,
  not labels. Future unknown search mechanisms (e.g. POST or required credential)
  and proprietary reader framing are not introduced by this patch.
- For managed Quanben search/detail/discover, keep valid same-origin covers
  via the existing protected media dispatcher instead of dropping them just
  because a selector is managed. Resolve against the requested URL; ignore
  cross-origin `<base>`, foreign hosts, scheme/port changes and credentials.
  Managed Quanben inline illustrations use the same protected route; ordinary
  unconfigured sources retain previous behavior. No DNS/redirect/cookie
  protections are relaxed. This test only records protected media targets;
  it does not open or decode images.
- Native recommended and category feeds remain declared by the original site.
  Do not represent those feeds as a ranking it does not advertise.

## Same-APK test handoff

`QuanbenBatchSnapshotDeviceTest` contains separate AndroidJUnit4 CORE and
DISCOVER MODEL methods. It consumes the separately compiled, five-source
`catalog-v2-batch-a-revision-21.json` and `…-22.json` assets from the catalog lane.
Both tests activate snapshots through the real `ManagedRuntimeCatalogBackend`
and `AndroidSourceCatalogStorage` on one app process / adapter instance.
`QuanbenBatchFixture` also exposes `verifyCore`, `verifyDiscover` and
`verifyRevision`; these return actual operation results for Batch A receipts.
CORE checks ordinary GET and exact query keys, real search/detail/catalog/reader
fields, stable book/chapter IDs and safe artwork. DISCOVER MODEL checks
recommended feed, category route, bounded next handling and detail navigation
using the resulting book identity. An unsupported fake ranking is not counted.
No fixture claims Compose gestures or automatic network syncing from GitHub.

Every upstream response in these methods is an owned synthetic document, not
copied novel text. Await compile/install/run of the integration APK before
claiming the new operations are verified; no Gradle or AVD started here.

## EPUB routing follow-up

The normal production source client already embeds the protected media interceptor.
The writer now routes explicitly instead of relying on that construction detail.
A protected token is sent to the existing dispatcher without constructing a
Referer/Cookie/Authorization header, and the outer client refuses actual DNS
resolution. The EPUB-specific raster MIME and 16 MiB transfer limit apply.
Legacy assets continue on the existing source client with the original Referer.
The new transport unit test uses only in-memory responses; it checks dispatch,
caller headers, media MIME and bounds, not a live upstream or a rendered image.

Android Batch A evidence maps emit only verified operations: CORE
`search`, `detail`, `catalog`, `chapterText`; DISCOVER MODEL
`discoverRecommendation`, `discoverCategory`, `discoverPagination`,
`discoverDetail`, `discoverRead`. Protected route URIs are checked, but
neither assertion set emits a media-decoding receipt.
