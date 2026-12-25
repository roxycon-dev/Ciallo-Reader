# Ciallo Reader 1.10.1（322）

## 本次更新

### 修复
- **E-Hentai 书源不可用**：书源仓库 `v6/sources/js_ehentai` 升级至 `1.2.1`（`Ciallo-Reader-Sources` `d7ba16f` / `2026.12.25.01` / rev 24），将原内置补丁合入远端脚本：修复匿名/未收藏画廊详情空安全、缩略图携带 `nw=session` 与 `Referer`、`loadEp` 返回逐页 `/s/` HTTPS 地址、`onImageLoad` 直接解析 `img#img`、列表 `trimStart` 与标签作者提取；从 `DirectRouteRegistry` 与 `v6/direct-routes.json`（rev 4）移除非 Cloudflare 域名 `s.exhentai.org`。
- **发现页单书源封面不显示**：`JsComicSource.discover()` 返回前批量预解析并缓存 `onThumbnailLoad` 与 `Referer` 请求头，并缓存 `hasThumbnailHook`/`cachedBaseUrl` 减少 QuickJS 互斥锁争用；`DiscoverViewModel` 恢复磁盘缓存页时同步预解析封面；`DiscoverCards.kt` 的 `Cover` 同步读取 `peekCoverRequest`、按 `(cacheKey, source)` 重置失败态并将超时放宽至 15s。
- **发现页左侧按钮偶发点不了与下拉刷新失效**：收紧 `WenkuPlaneDrag` 横向滑切判定（需 `> 1.25×touchSlop` 且 `|dx| > 1.4×|dy|`，纵向优先放行），防止吞掉左侧按钮点击与斜向下拉刷新；修复 `DiscoverScreen.selectDimension` 空 `choices` 回退、`DiscoverMotionRail` 越界下标与最新回调捕获，以及 `DiscoverPodium`/`DiscoverPanels` 可点击父级 `.clip(PaperCrystal.*)`；`PullToRefreshBox` 增加显式 `rememberPullToRefreshState()` 与 `manualRefreshing` 状态支持空列表/错误页/Pixiv 刷新；`DiscoverViewModel.refresh()` 允许打断超过 6s 的卡顿请求并将防抖缩至 600ms。
- **后台或熄屏无法继续下载或更新**：新增 `BackgroundTransferService`（`dataSync` 前台服务 + `PARTIAL_WAKE_LOCK` + `WifiLock` 与合并进度通知），接入应用内更新 `AppUpdateManager`、书籍下载 `DownloadManager`/`DownloadWorker` 与漫画批量下载 `ComicDownloadManager`/`ComicDownloadWorker`；前台保活活跃时允许子 Worker 跳过 Android 12+ 后台 `setForeground` 限制，系统抢占取消保持待续不永久暂停，漫画章节瞬时网络异常自动重试。

### 改进
- **书源仓库版本号展示 `日期.序号`**：接入 `Ciallo-Reader-Sources` `v6/manifest.json` 的 `displayVersion`（`YYYY.MM.DD.NN`，如 `2026.12.25.01`，保留整型 `revision` 兼容旧版），在「官方书源仓库」卡片展示日期序号版本。

## 验证与边界（如实记录）

- **书源仓库**：`python -B tools/build_v6.py --check` 通过；全量测试 **81/81 通过**（`v6/manifest.json` `version 2026.12.25.01` / `rev 24`，40 源，已先于 App 推送至 `Ciallo-Reader-Sources` `main` `d7ba16f`）。
- **Android 单元测试**：`UnifiedSourceRepoTest`、`DirectRouteTest`、`EhentaiImageRoutingTest`、`BackendDownloadPolicyTest`、`BackendDownloadWorkerTest`、`AppUpdateManagerTest`、`DiscoverViewModelTest`、`DiscoverComicRoutesTest`、`DiscoverNavigationTest`、`DiscoverUiTest`、`SourceCatalogSyncCardTest.displaysDateSequenceVersionLabelWhenProvided` 全部通过（107 项）。
- **Release 构建与签名校验**：`:app:assembleRelease`（含 `verifyReleaseSigning`、`lintVitalRelease`、`minifyReleaseWithR8`）构建通过，`apksigner verify` 确认签名证书 SHA-256 与既有发布证书一致。
- **未验证范围**：尚未在真实 Android 设备上执行 E-Hentai 实网翻页与长时间熄屏下载回归测试。

Android 7.0+ · ARM64。APK 沿用既有发布签名（证书 SHA-256 `3ee5fb4018a00457eb24cbbfc43e78967d24069b760a5d386d6c9454b3770794`），可覆盖安装。

## 下载

- [Ciallo-Reader-v1.10.1.apk](https://github.com/roxycon-dev/Ciallo-Reader/releases/download/v1.10.1/Ciallo-Reader-v1.10.1.apk) · 36155324 字节
- SHA-256 `073aed47095e62a4c4b5563b5cff4c92d076725b2d7586904cabc20cc1f92b22`
- [SHA256SUMS.txt](https://github.com/roxycon-dev/Ciallo-Reader/releases/download/v1.10.1/SHA256SUMS.txt)
