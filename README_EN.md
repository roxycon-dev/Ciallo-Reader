<div align="center">

<img src="./app/src/main/res/mipmap-xxxhdpi/ic_launcher_round.webp" width="96" alt="Ciallo Reader app icon">

# Ciallo Reader

An Android reader for novels, manga, and ebooks. Find titles online, organize your collection, and pick up where you left off offline.

**[Download APK](https://github.com/roxycon-dev/Ciallo-Reader/releases/latest)** · [Product site](https://roxycon-dev.github.io/Ciallo-Reader/) · [简体中文](README.md)

Android 7.0+ · ARM64 · [Changelog](CHANGELOG.md)

</div>

## QQ feedback group

**Group number `1131953681`** · Join to report bugs and suggest features. Search for the group number in QQ or open the QR code below to scan it.

<a href="docs/readme-media/qq-feedback.jpg"><img src="docs/readme-media/qq-feedback.jpg" width="220" alt="QR code for the Ciallo Reader QQ feedback group, 1131953681"></a>

[2.0.8.5 hotfix (341)](docs/release-2.0.8.5-2027-01-02.md) · Fixes the 2.0.8.4 startup crash. Install the APK over the existing app without uninstalling or clearing app data.

[2.0.8.4 release notes (340)](docs/release-2.0.8.4-2027-01-02.md) · Long-press a TXT book and choose **More → Rebuild contents** to detect chapters again while keeping your place, bookmarks and highlights. Improved AVIF comic rendering and Android 7 compatibility.

[2.0.8.3 release notes (339)](docs/release-2.0.8.3-2027-01-01.md) · Improved storage and migration UI, folder actions for both novels and comics, and book renaming.

[2.0.8.2 release notes (338)](docs/release-2.0.8.2-2027-01-01.md) · System appearance in both readers, custom storage folders with batch migration, folder shortcuts for downloaded comics, and faster initial results in Discover.

[2.0.8.1 release notes (337)](docs/release-2.0.8.1-2026-12-31.md) · Fixes backup/restore, missing books on re-entry, and blank/frozen bookshelf states; accelerates multi-file batch import with a bounded-parallel prepare/parse pipeline, incremental dedup, chunked 100-chapter commits, deferred shelf refresh, and throttled progress; fixes Fanqie book reviews (`2026.12.31.04` / `fanqie 3.0.4`) and adds one-tap in-chapter & cross-chapter highlight locate buttons.

[2.0.8 release notes (336)](docs/release-2.0.8-2026-12-31.md) · Fixes source catalog sync getting stuck on stale mirror caches (cache-busting manifest query, low-TTL mirror ordering, and bounded parallel peer probing when the first mirror matches the installed revision); fixes Fanqie chapters without chapter-end comments failing on `comments: null` (paired with source repo `2026.12.31.03` / `fanqie 3.0.3`).

[2.0.7 release notes (335)](docs/release-2.0.7-2026-12-31.md) · Fixes Fanqie (public aggregator) comments using unsigned Dragon Read UGC endpoints (adds chapter comments); fixes identical sentence/paragraph comment tabs; improves WeRead/multi-paragraph highlight anchoring (1,000 bookmarks, descendant sub-chapters, footnote normalization, 8-paragraph spans, strict fuzzy fallback, and chapter partitioning); redesigns the source-match sheet; fixes duplicate comic comment source rails and Traditional Chinese search fallback.

[2.0.6 release notes (334)](docs/release-2.0.6-2026-12-31.md) · Fixes missing JM, E-Hentai, and PicACG comic covers (redirect/CDN routes and strictly verified no-SNI thumbnail TLS for `ehgt.org`); rebuilds manga comments as a standalone single-source sheet without aggregation; upgrades novel comment book matching with Simplified/Traditional multi-queries, hybrid fuzzy scoring, sequel/fanfic guards, offset-tolerant TOC fingerprinting, all-source search, and confidence badges.

[2.0.2 release notes (329)](docs/release-2.0.2-2026-12-30.md) · Draw-only heat underlines, five-step paragraph pill placement, tap-to-open comments in both reader modes, quote navigation, and expanded novel and manga comment coverage. Includes official Qidian sign-in, provider failover, and live health probes.

[2.0.1 release notes (328)](docs/release-2.0.1-2026-12-30.md) · Fixes all novel and manga sources failing to connect after turning off a VPN (dynamic proxy/DNS/authenticator policy, automatic connection pool eviction & Cronet rebuild on VPN/network changes, stale JVM `ProxySelector` guard on Android 23+, dead system-proxy cooldown with direct & QUIC fallback, AliDNS `/resolve` endpoint fix with DoH fallback to system DNS, and `JsSourceProxy` / `JsMessageHandler` `Proxy.NO_PROXY` & Cronet fallback fixes).

[2.0.0 release notes (327)](docs/release-2.0.0-2026-12-29.md) · Adds volume-key page turning for local and online ebooks across all turn, scroll, and vertical modes (automatically restoring system volume control while TTS is playing); adds multi-source novel & manga comments (paragraph badges, popular underlines, chapter/book reviews, quick source switching, and optional site login); upgrades TTS to clause-level sync with a bottom-left mini vinyl control bar; hardens external "Open with" & share file imports.

[1.10.4 release notes (325)](docs/release-1.10.4-2026-12-26.md) · Streamlines the comic chapter transition & end-of-comic page: shifts visual focus slightly above center, removes heavy cards and extra buttons while keeping a compact Roxy companion, and routes taps/swipes directly through the reader's personal touch-zone and edge-back settings.

[1.10.3 release notes (324)](docs/release-1.10.3-2026-12-26.md) · Fixes large AVIF display failures in local Venera JS sources (#23); fixes TTS progress loss after clearing the app from recents and adds sentence-level persistent highlight & checkpoint resume; adds a Roxy mascot chapter transition, skipped-chapter warning, and end-of-comic celebration page across all comic reader modes (with a settings toggle); fixes Pixiv bookmarks hiding R-18 works (default show all) and adds a Followed Artists list screen (`public` / `private`).

[1.10.2 release notes (323)](docs/release-1.10.2-2026-12-25.md) · Fixes E-Hentai online reader failures (>20-page gallery `?p=N&nw=session` 302 loop and H@H `nl` node retry), MYCOMIC QUIC hop-by-hop header failures & chapter JSON parsing, and BiliManga false login gating, desktop-block page (`Cookie: night=1`), image CDN routing (`*.motiezw.com`), and post-verification search routing (source repo `2026.12.25.02` / rev 25).

[1.10.1 release notes (322)](docs/release-1.10.1-2026-12-25.md) · Fixes E-Hentai source (v1.2.1 & direct routes), missing Discover covers on single sources, occasionally unclickable left buttons and pull-to-refresh failures in Discover, background/screen-off download & update interruptions via `BackgroundTransferService`, and switches the source repository version display to `YYYY.MM.DD.NN` (`displayVersion`, e.g. `2026.12.25.01`).

[1.10.0 release notes (321)](docs/release-1.10.0-2026-12-24.md) · Fixes single-frame page-turn flash and adjacent-page ghosting (#21, #22) across all four animated turn modes; adds WebDAV cloud sync & full backups, first-run source sync banner, fully remote-fetched sources (no bundled sources), expanded no-VPN comic direct routes & pre-resolved cover loading, and unified PaperCrystal UI polish.

[1.9.15 release notes (320)](docs/release-1.9.15-2026-12-23.md) · Alice's Library routes are now hot-updatable from the source repository, discovered automatically from the alicesw.net publish page, and editable through the new node manager with custom addresses.

[1.9.14.2 release notes (319)](CHANGELOG.md) · Removes awkward Pixiv artist cards from aggregate search, redesigns the Pixiv artwork bottom dock with distinct icons, short labels (`存相册` vs `下书架`), and bookshelf download feedback, and fixes missing covers on related artworks.

[1.9.14.1 release notes (318)](docs/release-1.9.14.1-2026-12-20.md) · Extends Pixiv's Cloudflare QUIC/HTTP3 direct routing to PicACG, E-Hentai, nhentai, MXS, ComicK, H-Comic, 19Manhua, MYCOMIC, and Pufei (`v6/direct-routes.json` rev 2 / manifest rev 19), fixes `js_comick` 1.3.2 search, and rebuilds the entire Pixiv UI/UX and spring motion system.

[1.9.14 release notes (317)](docs/release-1.9.14-2026-12-20.md) · Generalized direct-routing layer with hot-updatable `v6/direct-routes.json` (manifest rev18), and PixEz-inspired Pixiv gallery UX upgrade (follow/unfollow, public/private tagged bookmarks, artist bookmarks & related artists, related works, comments, Ugoira archives, and direct-route original image saving).

[1.9.13.2 release notes (316)](docs/release-1.9.13.2-2026-12-20.md) · Fixes Copy novel volumes showing a catalogue but failing to read or download, and moves direct Pixiv access to Cronet QUIC/HTTP3.

[1.9.13.1 release notes (315)](docs/release-1.9.13.1-2026-12-20.md) · Moves the Fanqie source to a hot-updatable JS source with signed-reader full text and whole-book EPUB download, adds proxy-free Pixiv access, and fixes source-switch taps and Copy novel artwork EPUB headers.

[1.9.13 release notes (314)](docs/release-1.9.13-2026-12-19.md) · Adds the built-in Pixiv source (artist/work IDs, picks, rankings, followed-artist updates, trending tags), fixes single-page placement in double-page mode, and hardens sign-in and update checks.

[1.9.11.1 hotfix notes (306)](docs/release-1.9.11.1-2026-12-19.md) · Fixes source repository verification failures and improves mainland China mirrors.

[1.9.11 release notes (305)](docs/release-1.9.11-2026-12-19.md) · Unified v6 external source repository, AliceSw download fix, chapter word count, and MOBI/KF8 streaming import fixes.

[1.7.9.3 release notes (302)](docs/release-1.7.9.3-2026-12-17.md) · Safer category removal and smooth shelf reordering.

[1.7.9.2 release notes (301)](docs/release-1.7.9.2-2026-12-17.md) · Manual work order, Favorites management on phones, and category-only removal.

[1.7.9.1 hotfix notes (300)](docs/release-1.7.9.1-2026-12-17.md) · Category management, inline editing, and drag to reorder.

[1.7.9 release notes (299)](docs/release-1.7.9-2026-12-17.md) · Independent multi-category shelves and manga-source fixes.

[1.7.8.1 hotfix notes (298)](docs/release-1.7.8.1-2026-12-17.md) · Discover layouts, text selection, and per-page bookmarks.

[1.7.8 release notes (297)](docs/release-1.7.8-2026-12-17.md) · Novel layout, paper, and a 3D hardcover shelf.

[1.7.7.1 hotfix notes (296)](docs/release-1.7.7.1-2026-12-16.md) · Cover preview, crop navigation, and favorite artwork.

[1.7.7 release notes (295)](docs/release-1.7.7-2026-12-16.md) · Custom shelf and favorite covers, 2D/3D previews, and backup support.

[1.7.6 release notes (294)](docs/release-1.7.6-2026-12-16.md) · Fixes import of large StarDict dictionaries such as ECDICT.

[1.7.5 release notes (293)](docs/release-1.7.5-2026-12-16.md) · Fixes aggregate novel search cards and offline dictionary import, with tablet polish and rendering optimizations.

[1.7.4 release notes (292)](docs/release-1.7.4-2026-12-15.md) · Tablet and foldable layouts, manga source and offline reading fixes, and Pure Mode startup.

[1.7.3.1 hotfix notes (291)](docs/release-1.7.3.1-2026-12-14.md)

[1.7.3 release notes (290)](docs/release-1.7.3-2026-12-14.md)

[1.7.1 release notes (287)](docs/release-1.7.1-2026-12-12.md) · Download one chapter or long-press to select several. If a chapter is unreadable, you can save the others and fill gaps later.

[Discovery and shelf](#discovery-and-shelf) · [Novels and ebooks](#novels-and-ebooks) · [Listening and annotations](#listening-dictionaries-and-annotations) · [Manga](#manga) · [Stats and appearance](#stats-and-appearance) · [Built-in sources](#built-in-sources) · [Backups and transfers](#backups-and-device-transfer) · [Getting started](#getting-started)

## Discovery and shelf

<table>
<tr>
<td width="33%" align="center"><img src="docs/readme-media/discover.png" width="220" alt="Manga recommendations in Discovery"><br><sub>Manga recommendations in Discovery</sub></td>
<td width="33%" align="center"><img src="docs/readme-media/search.png" width="220" alt="Search results from multiple sources"><br><sub>Search results from multiple sources</sub></td>
<td width="33%" align="center"><img src="docs/readme-media/detail.png" width="220" alt="Title details and resume reading"><br><sub>Title details and resume reading</sub></td>
</tr>
<tr>
<td width="33%" align="center"><img src="docs/readme-media/downloads.png" width="220" alt="Completed tasks in the download center"><br><sub>Completed tasks in the download center</sub></td>
<td width="33%" align="center"><img src="docs/readme-media/shelf.png" width="220" alt="Shelf grid with local books"><br><sub>Shelf grid with local books</sub></td>
<td width="33%" align="center"><img src="docs/readme-media/shelf-motion.gif" width="220" alt="Swiping through the 3D bookshelf"><br><sub>Swiping through the 3D bookshelf</sub></td>
</tr>
</table>

- Search novels and manga across sources, filter by provider, and use Chinese, Japanese, or English title aliases. Reuse search history. Browse recommendations, updates, rankings, shared categories, and source categories.
- Favorite online titles and resume from your saved position. Organize the shelf with categories, search, sorting, a list, and a 3D view with book-opening transitions. Import in batches, organize local and downloaded books, and mark them as finished.
- Download whole novels or selected manga chapters and volumes where the source supports it. Pause, resume, or retry downloads in the download center. Downloaded manga chapters appear under one title on the shelf. Open the title to pick a chapter and read offline. Long-press a task to select individual or all download records for removal. Files already on the shelf remain available.

## Novels and ebooks

<table>
<tr>
<td width="25%" align="center"><img src="docs/readme-media/novel-layout.png" width="172" alt="Novel fonts and typography settings"><br><sub>Novel fonts and typography settings</sub></td>
<td width="25%" align="center"><img src="docs/readme-media/novel-toc.png" width="172" alt="Chapter list and search"><br><sub>Chapter list and search</sub></td>
<td width="25%" align="center"><img src="docs/readme-media/page-turns.gif" width="172" alt="Simulated page turns"><br><sub>Simulated page turns</sub></td>
<td width="25%" align="center"><img src="docs/readme-media/vertical.png" width="172" alt="Vertical EPUB text"><br><sub>Vertical EPUB text</sub></td>
</tr>
</table>

- **Read online**　Open the online chapter list to search by chapter title, volume, or number. Filter for unread or bookmarked chapters. Long-press a chapter to mark it as read or unread. The reader loads text on demand and can search the current chapter or all loaded chapters.
- **Chapter downloads**　For supported novels, tap the download icon beside a chapter or long-press to select several. Filter the online chapter list to see what’s missing. Downloading the whole book fills gaps in the existing shelf copy and keeps chapters in order.
- Keep supported headings, bold, italic, underline, strikethrough, superscript, and subscript. EPUB also reads linked in-book CSS, cover art, chapter lists, illustrations, and writing direction. Markdown and HTML open as rendered text.
- Follow the book’s writing mode or select horizontal or vertical text per book. Vertical reading supports both column directions, illustrations, and saved progress.
- Set typeface, font size, character and line spacing, margins, brightness, and reader theme. Choose page curl, cover, slide, fade, or scroll. Use adjustable touch zones, break reminders, bookmarks, chapter navigation, and chapter or whole-book search.

| Formats | Reading support |
| --- | --- |
| TXT | Automatic UTF-8, GBK, Big5, Shift-JIS, EUC-KR, and Windows-1252 detection with chapter recognition |
| EPUB | Text and images, contents, common CSS, and horizontal or vertical text |
| MOBI, AZW, AZW3, PRC | Readable Kindle, PDB, and KF8 files with supported styling |
| DOCX, FB2 | Formatted text and chapter recognition |
| Markdown, HTML, XHTML | Rendered text |
| DOC, RTF, ODT, FODT | Extract plain text from unencrypted Word 97–2003, Rich Text and OpenDocument files |
| UMD, PDB | Text UMD and PalmDOC novels, including uncompressed and PalmDOC-compressed records |
| ZIP, GZ | Unwrap one novel. ZIPs of TXT, Markdown or HTML chapters are read in natural filename order. Extract collections of independent ebooks before importing. |
| CBZ, ZIP | Ordered comic images |
| PDF | Original page display |

## Listening, dictionaries, and annotations

<table>
<tr>
<td width="25%" align="center"><img src="docs/readme-media/listening.png" width="172" alt="Listening player"><br><sub>Listening player</sub></td>
<td width="25%" align="center"><img src="docs/readme-media/speech-settings.png" width="172" alt="Listening settings"><br><sub>Listening settings</sub></td>
<td width="25%" align="center"><img src="docs/readme-media/dictionary.png" width="172" alt="Look up selected text"><br><sub>Look up selected text</sub></td>
<td width="25%" align="center"><img src="docs/readme-media/selection.png" width="172" alt="Selection and Reading Moment"><br><sub>Selection and Reading Moment</sub></td>
</tr>
</table>

- Start listening at your reading position or a selected paragraph with Android system voices, online Edge voices, or a custom speech endpoint; the voice list is searchable and scrolls through every available voice. Follow the highlighted text, resume listening, or change chapters. Adjust speed, pitch, pauses, and the sleep timer.
- Skip 15 seconds backward or forward with Edge and custom voices. Keep listening in the background, use media controls on the lock screen or in notifications, and continue into the next chapter.
- Long-press text to look up the selection, or enter a word in the dictionary panel. Import StarDict, common MDX v1/v2 files, and MOBI/PRC dictionaries with readable entries for offline use. Manage or disable imported dictionaries, or use a browser lookup.
- Select a passage to copy, highlight, underline, or annotate it. Save or share a Reading Moment PNG with the selected text, title, and chapter.

## Manga

<table>
<tr>
<td width="25%" align="center"><img src="docs/readme-media/comic-modes.png" width="172" alt="Manga modes and page snapping settings"><br><sub>Manga modes and page snapping settings</sub></td>
<td width="25%" align="center"><img src="docs/readme-media/comic-motion.gif" width="172" alt="Horizontal swipes and page snapping"><br><sub>Horizontal swipes and page snapping</sub></td>
<td width="25%" align="center"><img src="docs/readme-media/translation-before.png" width="172" alt="Original manga page"><br><sub>Original manga page</sub></td>
<td width="25%" align="center"><img src="docs/readme-media/translation-after.png" width="172" alt="Translated speech bubbles"><br><sub>Translated speech bubbles</sub></td>
</tr>
</table>

<p align="center"><img src="docs/readme-media/landscape.png" width="570" alt="Manga in a landscape spread"><br><sub>Manga in a landscape spread</sub></p>

- Read in single-page, two-page, webtoon, or seamless scrolling mode. Set reading direction, page snapping, double-tap zoom, automatic or manual trimming, spread splitting, auto page turns, background, and preloading.
- Use built-in sharpening, line enhancement, lightweight upscaling, or fast JaNai. Adjust brightness, contrast, saturation, hue, gamma, shadows, or grayscale. The full MangaJaNai model runs offline after the initial download of about 76 MB.
- Detect speech bubbles and recognize text on device. Turn on full-page translation to translate Japanese, English, or Korean to Simplified Chinese without an API key. A custom AI endpoint is also available. Switch back to the original image or manage cached translations from the reader.
- Save presets or settings per title. Configure tap and swipe actions per reading mode and try them before saving. Resize zones from any edge or corner. Full-screen adjustment gives access to the edges of the reading area.
- Choose slide, fade, or simulated page turns. Turn pages with the volume keys, scrub thumbnails, or hide system bars. Align spreads, show the cover on its own, and adjust spacing or auto-scroll speed in webtoon mode.

## Stats and appearance

<table>
<tr>
<td width="25%" align="center"><img src="docs/readme-media/statistics-calendar.png" width="172" alt="Reading calendar"><br><sub>Reading calendar</sub></td>
<td width="25%" align="center"><img src="docs/readme-media/statistics-trend.png" width="172" alt="Reading trends"><br><sub>Reading trends</sub></td>
<td width="25%" align="center"><img src="docs/readme-media/chapter-ratings.png" width="172" alt="Chapter rating and ranking"><br><sub>Chapter rating and ranking</sub></td>
<td width="25%" align="center"><img src="docs/readme-media/appearance.png" width="172" alt="Themes and accent colors"><br><sub>Themes and accent colors</sub></td>
</tr>
</table>

- View reading time, streaks, history, calendar, and trends. Rate favorite chapters and change how the ranking is displayed.
- Customize accent colors, light or dark themes, backgrounds, startup artwork, graphics quality, haptics, and orientation lock. Switch between Chinese and English.
- Use phone, tablet, and landscape layouts with minimal graphics and reduced-motion options.
- The network toolbox in Settings configures proxy mode, DoH, and IPv4 preference for every source, with guidance for common network errors.
- Use a PIN to protect selected shelf categories and favorites. Settings also provides storage cleanup, eye comfort, reading reminders, and data management. The password vault (Settings → Data management) encrypts sign-in accounts for sources that require them: logins are filled in automatically, it survives app updates, and it is not included in backups.

## Built-in sources

<img src="docs/readme-media/source-management.png" width="220" alt="Source management">

### Ebooks and novels

| Built-in source | What the app supports |
| --- | --- |
| **Z-Library** | Multilingual ebook search, details, available file formats, account sign-in, and node selection and testing. Downloads follow the source and account rules. When sign-in fails, the dialog says whether the password, a site check, or the network is at fault, and you can finish in the site web page inside the app. |
| **Alice’s Library (爱丽丝书屋)** | Automatic endpoint selection, search, and complete EPUB downloads. The site was rewritten in November 2026 and is now read through its current API; Discovery offers the hot list, favorites, recent updates, and categories. |
| **Fanqie Novel (public aggregator)** | Public title search, book IDs and official links, chapter lists, online reading for available chapters, and chapter-by-chapter EPUB downloads. |
| **Novelia** | Search light novels and translations, view long chapter lists, read online, and download complete books. Discovery shows the source’s public daily ranking. |
| **Wenku8 Library** | Find light novels, view catalog metadata, download complete EPUBs, and browse by public popularity or update date. |
| **Aixia Ebooks (爱下电子书)** | Search, categories, updates, and whole-book downloads where provided, including tested TXT books. |
| **Quanben Novels (全本小说网)** | Search, chapter lists, and complete EPUB downloads for available works. |
| **Huaben Novels (话本小说)** | Search web fiction and fan works. Download complete EPUBs with available illustrations. |
| **SF Light Novels (SF轻小说)** | Search light novels, browse categories and available rankings, and download eligible works as EPUB. |
| **Shuge (书阁)** | Search, chapters, online reading, and EPUB packaging with chapter completeness checks. |
| **Copy Manga · Light novels** | Shares the Copy Manga API: light-novel search, volume catalogues, online text and illustrations, and full-book EPUB downloads. |
| **Sudugu (速读谷)** | Search web novels, browse chapter lists, read online, and download resumable whole-book EPUBs. |
| **Biquge (笔趣阁)** | Search web novels, inspect details and chapter lists, read online, and download whole-book EPUBs. |
| **Dingdian Novels (顶点小说)** | Search novels, browse chapter catalogues, read online, and download whole-book EPUBs. |
| **Yuzhai Bookstore (御宅书屋)** | Search novels, view chapter lists, read text online, and download whole-book EPUBs. |

### Manga

| Built-in source | What the app supports |
| --- | --- |
| **Pixiv** | Search illustrations and manga, browse trending tags and tap tags to search, picks and daily/weekly/monthly/original/rookie rankings, and see updates from followed artists; supports official web sign-in or token paste, and original-resolution online reading and downloads. |
| **MangaDex** | Search multilingual titles and aliases. Browse genres and chapter languages, read online, or download chapters. |
| **19 Manga (19漫画)** | Chinese title search, updates, series details, chapter lists, online reading, and downloads. |
| **Xipi Manga (嬉皮漫画)** | Search, updates, categories, and chapter downloads with original titles, extras, and fractional chapter numbers. |
| **Bili Manga (嗶哩漫畫)** | Search, browse categories and updates, and read or download available chapters. |
| **Aiman (爱漫画)** | Search, browse paginated chapter lists, and read or download via the source’s available HTTPS routes. |
| **Pufei Manga (扑飞漫画)** | Search, browse categories, load chapter lists, read online, and download available chapters. |
| **vomic** | Search and browse chapters, with in-app sign-in for gated actions. |

### Source management and extensions

- Enable, disable, or verify providers in **Settings → Source management**. Use the default order, sort by load speed, or set a custom order. Cross-source search can query multiple providers. Switch when a title has another available source.
- In **Source management → Import sources**, select multiple **Venera-compatible `.js` files**, preview source names and versions, and choose which to install or replace. Enable, disable, or remove local sources individually. You can also sync a script repository or import **Legado JSON** with CSS, JSONPath, and supported discovery rules. Enabled sources can contribute the discovery feeds they provide.
- Discovery remembers separate sources and filters for novels and manga. Browse aggregated and single-source lists, updates, rankings, and multiple categories. Inspect participating sources and errors. See results in a list, grid, or large-cover view.
- Third-party availability, sign-in, regional access, and downloadable chapters depend on each service. [Novel source checks](docs/source-repair-2026-10-20.md) · [Whole-book EPUB verification](docs/novel-guest-sources-verification-2026-10-19.md) · [Manga source checks](docs/latest-comic-source-verification-2026-10-18.md)

## Backups and device transfer

<table>
<tr>
<td width="33%" align="center"><img src="docs/readme-media/backup-preview.png" width="220" alt="Local backup restore preview"><br><sub>Local backup restore preview</sub></td>
<td width="33%" align="center"><img src="docs/readme-media/device-transfer.png" width="220" alt="Device transfer completed"><br><sub>Device transfer completed</sub></td>
</tr>
</table>

- Export books, progress, favorites, annotations, history, settings, and sources as a portable `.ciallo` backup. Preview imports, merge or migrate the whole device, and undo the last migration. Enable automatic backups to restore an empty shelf when prompted.
- Transfer files over the same Wi-Fi network, a hotspot, or Wi-Fi Direct. Confirm the pairing code for encrypted transfers with progress, cancellation, and resume. [Device transfer and backup guide](docs/device-transfer.md)
- Import older ZIP backups as well. Merging keeps local settings and matching sources while keeping the latest reading position. Unlock protected content with its PIN before including it. Sign-in sessions, secrets, the password vault, and PINs are set up again on the receiving device.

## Getting started

1. Download the ARM64 APK from [GitHub Releases](https://github.com/roxycon-dev/Ciallo-Reader/releases/latest) and follow Android’s install prompt. Each release includes `SHA256SUMS.txt`.
2. Open **Shelf → Import books** for local files, or search for titles in **Library**. Enable your preferred providers in **Settings → Source management**.
3. Tap the novel reader to show its controls. Select the headphones to start listening. Long-press text to look up a word, mark a passage, or export a Reading Moment.
4. The app checks for updates at startup. You can also use **Settings → About → Check for updates**. The same panel offers GitHub and a mirror for downloads. Mirror APKs are verified against the official checksum, and Android asks you to confirm installation.

## Development, feedback, and licenses

Built with Kotlin, Jetpack Compose, Material 3, Room, and WorkManager. Use JDK 17+, Android SDK 35, Build Tools 36.1.0, NDK 29.0.14206865, and CMake 3.22.1. Run `./gradlew :app:assembleDebug` or `gradlew.bat :app:assembleDebug` on Windows. [Release signing](docs/app-signing.md)

Thanks to the readers and contributors who reported issues, and to the Wenku8 Flutter contributors for sharing reader UI and interaction references. The Pixiv source's sign-in flow and discovery, follow, and tag design were informed by [pixez-flutter](https://github.com/Notsfsssf/pixez-flutter); thanks to its authors and contributors. [GitHub Issues](https://github.com/roxycon-dev/Ciallo-Reader/issues) · [Contributors](https://github.com/roxycon-dev/Ciallo-Reader/graphs/contributors) · [Wenku8 Flutter](https://github.com/mikufoxxx/Wenku8_Flutter) · [pixez-flutter](https://github.com/Notsfsssf/pixez-flutter)

Original project code is MIT licensed. Third-party components and content follow their respective terms. The translation screenshots show page 2 from episode 1 of David Revoy’s *Pepper&Carrot*. [MIT license](LICENSE) · [Third-party licenses](docs/vendor-licenses/README.md) · [Original comic](https://www.peppercarrot.com/en/webcomic/ep01_Potion-of-Flight.html) · [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/)

## Star History

<a href="https://www.star-history.com/#roxycon-dev/Ciallo-Reader&amp;Date">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="https://api.star-history.com/svg?repos=roxycon-dev/Ciallo-Reader&amp;type=Date&amp;theme=dark">
    <img src="https://api.star-history.com/svg?repos=roxycon-dev/Ciallo-Reader&amp;type=Date" alt="GitHub stars over time for Ciallo-Reader" width="800">
  </picture>
</a>
