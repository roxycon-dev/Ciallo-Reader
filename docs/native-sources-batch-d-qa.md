# Batch D: Xbookcn and Z-Library boundaries

Test-only catalogue revisions 51/52. All HTML and prose is owned fixture material. No real websites,
credentials, installer changes or existing A–C tests are executed by these methods.

- `ManagedNativeNovelBatchDTest#xbookcnCore`: search, detail, catalogue, chapterText, download.
- `ManagedNativeNovelBatchDTest#xbookcnDiscover`: category, ranking, recommendation, updates,
  pagination, detail, read, download.
- `ManagedNativeNovelBatchDTest#zlibraryMetadata`: search and detail only.

Xbookcn governed mode uses the existing strict anonymous transport, not its legacy authenticated
browser, Cookie jar or fallback. The new fixed-host selectors and existing JSON protocol govern
search, visible scoped discovery and protected details/chapters. 403, age prompts, paywall indicators,
or redirects fail closed. Distinct owned text and catalogue are assembled with the existing
`XbookcnEpub` worker function and `GuestNovelIntegrity` validates the resulting package. Proof is
derived from the actual resulting EPUB chapter names/body, not ZIP timestamp differences. The local
download marker is unchanged for the same book. This is not a claim that repository rules changed
server-side file access, that the real 403 recovered, or that real books were downloaded. The legacy
native adapter describes a canonical redirect for some book URLs; governed mode does not follow it.

Z-Library metadata is restricted to the **already selected** default host compiled into the app;
invalid/unselected/custom mirrors are refused without checking or changing them. Authentication,
session and EAPI clients remain lazy and are never used by managed metadata. Metadata parsers do not
return cover/download URLs or EAPI credentials. The existing authorized native download remains
user-controlled with its original login requirement and only trusted built-in parser inputs;
the fixture uses an empty account store and proves it does not advance to download. There is no
governed EPUB, online text, chapter catalogue, or existing discovery capability to count here.

Until these methods are run, this document records intended coverage, not Android results.
