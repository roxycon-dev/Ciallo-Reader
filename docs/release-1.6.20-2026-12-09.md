# Ciallo Reader 1.6.20

版本 **1.6.20 / 283**（2026-12-09），支持 Android 7.0+ 的 ARM64 设备。

## 本次更新

- **漫画 3D 仿真翻页缩放边缘滑翻**：放大浏览漫画时滑动到页面左/右边缘并继续同向拖拉即可顺畅触发 3D 翻页；新翻入的页面默认以 1x 原图倍率展示，避免缩放倍率残留造成错位（可在阅读配置中调整）。
- **内置小说源全面排查与修复**：
  - **爱下电子书（`ixdzs8`）**：由于原第三方 `down7` 子域下载证书过期，改为接入主站目录与章节页，支持在线阅读与 4 并发断点续传本地打包 EPUB；同步修复 TXT 完整性校验对章首缩进重复标题的误拒。
  - **全本小说网（`quanben`）**：修复长篇小说 `list.html` 只展示前约 47 章的问题，自动展开 `list.jsonp` 完整目录，并允许正文内装饰性 `<svg>` 不再误杀完整章节。
  - **爱丽丝书屋（`alicesw`）**：区分第 4 章起 HTTP 401 `GUEST_LOGIN_REQUIRED` 鉴权提示与网络故障，避免污染可用线路池或误报书籍不存在；新增邮箱密码/Token/Cookie 登录与自动刷新，支持在登录弹窗内加载并输入 4 位图形验证码、透传 `server_name_session` 会话粘性 Cookie、兼容服务端 `data.tokens` 嵌套令牌结构（失败自动刷新，且对后续触发验证的书源提供动态验证码兜底），整本打包接入断点续传。
  - **拷贝漫画·轻小说（`copymanga_novel`）**：统一详情页格式为 `epub`，支持纯插图卷并增加图片文件头 MIME 识别兜底，正文/插图下载补齐瞬断重试。
  - **其他小说源与下载器统一加固**：笔趣阁（`biquge_co`）增加“内容正在获取中”检测与重试；御宅书屋（`xyuzhaiwu`）目录分页改为多轮广度优先抓取；SF轻小说（`sfacg`）与话本小说（`ihuaben`）允许 VIP/付费作品正常打开详情页并提示原因；番茄公开聚合（`fanqie`）非正常状态码改为可重试网络异常；书阁（`xbookcn`）接入断点续传；Novelia（`auto_novel`）目录核对加入 NFKC 规范化；`DownloadWorker` 将全部章节打包源纳入统一断点续传策略。

## 升级说明

- 覆盖安装即可，书架、阅读进度、书签、下载记录和设置会保留。

## 验证

- 单元测试：`NovelSourceAuditFixesTest`（10/10，含爱丽丝书屋图形验证码登录、`data.tokens` 解析、会话 Cookie 绑定及全内置源验证码契约检查）、`AliceSwParserTest`、`FanqieGatewayTest`、`CopyMangaNovelSourceTest`、`PublisherNovelSourceTest`、`WebNovelEndToEndTest`、`GuestNovelIntegrityTest`、`GuestNovelResumeTest` 及 `ComicCurlGestureArbitrationTest`、`ComicReaderConfigTest`、`ComicGestureLogicTest` 通过；`:app:compileDebugAndroidTestKotlin` 编译通过。
- 正式包 `Ciallo-Reader-v1.6.20.apk`，31,623,042 字节，SHA-256 `0c02ba4f8bec0da83a07ee03d260cfbed9220e9210017f9a2ca9ca01a00acf6c`，`:app:verifyReleaseSigning` 与 `:app:lintVitalRelease` 通过。

## English

- **3D comic curl zoomed edge-swipe page turns**: When zoomed in during 3D curl reading, swiping to the left/right image boundary and continuing cleanly turns to the adjacent page, resetting the newly turned page to 1x origin scale by default.
- **Comprehensive fixes across all 14 built-in novel sources**:
  - **Ixdzs (`ixdzs8`)**: Switched from the expired `down7` archive host to main-host chapter directory and content endpoints with resumable EPUB packing, and prevented echoed chapter headings from failing TXT integrity checks.
  - **Quanben (`quanben`)**: Expanded long-book catalogs via `list.jsonp` instead of truncating at ~47 chapters, and tolerated decorative inline `<svg>` when real text is present.
  - **AliceSw (`alicesw`)**: Handled HTTP 401 `GUEST_LOGIN_REQUIRED` cleanly without poisoning endpoint health caches, added email/password, token, and cookie authentication + refresh with inline image captcha support (`POST /api/v1/auth/captcha`) and dynamic `NEEDS_VERIFICATION` fallback in the login dialog, and added checkpoint resume to EPUB packing.
  - **CopyManga Light Novel (`copymanga_novel`)**: Aligned detail format to `epub`, accepted illustration-only volumes with header MIME fallback, and added IO retries for chapter/illustration downloads.
  - **Additional sources & download worker**: Added placeholder detection and retry for `"内容正在获取中"` (`biquge_co`), multi-wave BFS pagination for `xyuzhaiwu`, graceful VIP notices in `sfacg`/`ihuaben` details, retryable network errors for `fanqie`, checkpoint resume for `xbookcn`, NFKC title comparison for `auto_novel`, and unified `DownloadWorker` retry coverage across all chapter-packed sources.

## Upgrade notes

- Install over the previous version; shelves, progress, bookmarks, downloads, and settings are kept.

## 下载

- [Ciallo-Reader-v1.6.20.apk](https://github.com/roxycon-dev/Ciallo-Reader/releases/download/v1.6.20/Ciallo-Reader-v1.6.20.apk) · 31,623,042 字节
- SHA-256 `0c02ba4f8bec0da83a07ee03d260cfbed9220e9210017f9a2ca9ca01a00acf6c`
- [SHA256SUMS.txt](https://github.com/roxycon-dev/Ciallo-Reader/releases/download/v1.6.20/SHA256SUMS.txt)

[GitHub Release and checksums](https://github.com/roxycon-dev/Ciallo-Reader/releases/tag/v1.6.20)
