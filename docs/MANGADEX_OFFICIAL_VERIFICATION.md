# MangaDex official-site handoff

This is an unreleased Android candidate. It reports a confirmed upstream verification challenge and offers the official browser entry point. It does not complete the website verification in the app, transfer browser state, or prove that verification restores the app's anonymous API calls.

## Production verification, 2026-12-18 UTC

Two Windows direct no-cookie probes did not follow redirects. In the second run, the official API health check at 02:46:23, tags at 02:46:25, manga/list ranking at 02:46:27, and chapter updates at 02:46:28 all returned HTTP 302 from api.mangadex.org to https://mangadex.org/edge/challenge. The regular official website homepage independently returned the same status and destination at 02:46:31. No source-side authentication or CAPTCHA step was automated. Detail, catalogue and first-image validation were not reachable through the anonymous discovery chain.

The [official OpenAPI spec](https://gitlab.com/mangadex-pub/mangadex-api-docs/-/raw/main/static/api.yaml) distinguishes api.mangadex.org as production and api.mangadex.dev as the public development environment. The latter is not an alternative production source. The spec documents the public health check, manga listing, work details, chapter feed and At-Home reader routes. Their documented shape does not imply that the network edge will accept all anonymous callers.

The [official public-client documentation](https://gitlab.com/mangadex-pub/mangadex-api-docs/-/raw/main/02-authentication/public-clients.md) does not document a usable public client flow. A [personal client](https://gitlab.com/mangadex-pub/mangadex-api-docs/-/raw/main/02-authentication/personal-clients.md) is specific to its owner account, not general-purpose authorization for every app user. No client secret, password, session or challenge token is collected. MangaDex's [official guest-access announcement](https://www.reddit.com/r/mangadex/comments/1t3mgt5/mangadex_development_update_api_abuse_enforcement/) describes their guest restrictions and ordinary website login flow.

## Candidate behavior

- A 3xx response to the exact official edge challenge, or a challenge signaled by the official API's explicit mitigation header, stops the operation. The app never follows that response, retries it, sends a token, opens a third-party hostname or attempts a mirror as part of this recovery.
- The manual action appears in single-source search, Discover, per-source Discover diagnostics, the chapter catalogue, and the online comic reader; cached content and navigation remain usable. The system browser opens the fixed official MangaDex homepage or the validated existing work/chapter UUID. The returned Location is never reused as navigation input.
- Ordinary 302 redirects, bare 403/429, unrelated hosts and malformed ids cannot masquerade as successful browsing or a verified challenge. Unknown ids use the fixed official homepage. Existing non-challenge parsing and transport remain unchanged.
- Browser navigation is caused only by a tap. The normal browser owns authentication on the original site. The app does not mark the source verified and does not read or import browser cookies.

The public network record is kept separately from the source checkout. Standalone tests cover exact host/path, scheme/port/user-info, approved UI destinations, mitigation header classification and ordinary redirect/denial behavior. Android build/test/device validation is separate.

Independent Windows Kotlin/JVM test: the production source, immutable official destination builder, Android browser action and added native-flow fixtures compiled against the existing baseline classes. Three plain JUnit policy tests passed. The two request-count / no-follow flow tests are under MangaDexNativeFlowTest for the merged Android suite; they were compiled, not run in Robolectric in this lane.
