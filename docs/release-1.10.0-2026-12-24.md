# Ciallo Reader 1.10.0（321）

## 本次更新

### 修复
- **翻页跳闪与单帧叠影/错帧（[#21](https://github.com/roxycon-dev/Ciallo-Reader/issues/21)、[#22](https://github.com/roxycon-dev/Ciallo-Reader/issues/22)）**：网络小说与本地小说向前/向后翻页时，动画落地瞬间会闪出上一页或相邻页（如翻到第 N 页时闪一帧第 N+1 页或第 N-1 页）。原因是翻页提交时页码更新与绘制层偏移复位不在同一帧。现在偏移量与卷页边线保持在终点，直到新页码键被重组观察到后在同一帧切换为静止位，随后再复位动画状态；仿真卷页引擎（`PageCurl` / `PageCurlState` / `PageCurlReaderContainer`）与 `PageTurnContainer` 统一采用该机制，`ReaderScreen` 的仿真翻页页码键补齐 `leaves.stride`。覆盖仿真、覆盖、平移、渐变四种模式，点击连翻与拖动打断一并处理。新增 `ReaderTurnFrameTest.consecutiveTurnsNeverFlashAdjacentOrPreviousPage` 逐帧回归，验证正反连续翻页全帧不回退、不闪邻页。

### 新增
- **WebDAV 云同步**：新增 `WebDavSyncScreen` 与服务器配置页，连接自己的云盘后可同步阅读记录与进度、收藏与收藏分类、书签/划线/神回记录，并支持启动时自动同步与“立即全部同步”；另支持上传完整备份（书架、收藏、阅读记录、书源、设置，云端保留最近 5 份）、查看/恢复/删除云端备份。实现位于新增的 `com.example.sync.webdav` 包（客户端、集合同步、历史同步、配置存储、远端文件提交）。新增 `WebDavSyncTest`、`WebDavSyncUiTest`。
- **首次启动书源同步提示**：新增 `FirstRunSourceSyncOverlay`，全新安装在首次同步远端书源期间显示进度横幅，失败时可重试。
- **备份发现提示**：启动时发现备份的对话框文案精简为“发现备份 / 检测到 …（…），是否恢复？”。

### 书源与网络
- **无 VPN 直连增强**：`DirectRouteRegistry` 为 `copy_manga`、`wnacg` 等漫画源新增 Cloudflare QUIC 直连路由，补充 `i*.nhentai.net` / `t*.nhentai.net` 图床；`cfQuicRoute` 支持独立的 QUIC 提示主机；`DirectCronetTransport` 同步调整。新增 `DirectComicNoVpnLiveDeviceTest` 真机实测用例（需 `liveNoVpnAudit=true` 触发）。
- **封面加载**：新增 `CoverRequest` 与 `peekCoverRequest` / `resolveCoverRequest`，搜索阶段批量预解析封面地址与请求头；`GenericCoverLoader` 使用浏览器 UA 与已登录源的同域 Cookie，支持重试、避免声明 AVIF 以回退 WebP/JPEG、加密图床解密，并使用独立线程池，封面不再被聚合搜索请求饿死；`//` 开头的封面地址自动补全 `https:`。
- **MangaDex 封面**：`uploads.mangadex.org` 对通用浏览器 UA 返回机器人挑战页，改用应用 UA 直接取图。
- **书源目录并发下载**：`UnifiedSourceRepoFetcher` 改为并发下载脚本并保留错误类型。
- **书源全部改为远程拉取，不再内置**：App 不再自带任何书源。移除内置的 `aimanhua`、`bilimanga`、`nineteen`、`pufei`、`vomic`、`xipi` 六个 JS 脚本（`assets/js_extra`）及 `LOCAL_EXTRA_SOURCES` 加载逻辑，它们仍由资源仓库 `Ciallo-Reader-Sources` 的 `v6` 清单提供；原生书源（zlibrary、auto_novel、wenku8、ixdzs8、mangadex、pixiv、xbookcn、alicesw、copymanga_novel 及公共/网页小说源）也仅在已验证的远端清单声明时才创建（`UnifiedSourceRepoRegistry`）。全新安装在首次同步前没有任何书源，升级用户需要先完成一次书源同步；请确认资源仓库已先于 App 推送。
- **资源仓库（`Ciallo-Reader-Sources`）**：已同步推送至 `main`（`eaf9439` / `v6/manifest.json` rev 22，40 源，70/70 单测通过）；更新 `v6/direct-routes.json` 与 `js_copy_manga`、`js_copy_manga_multi_accounts`、`js_hitomi`、`js_hot_manga`、`js_jm`、`js_wnacg` 脚本。

### 界面
- **PaperCrystal 视觉统一**：发现页（卡片、筛选、面板、设置）、神回（章节卡、排名卡/展品、神回弹窗、设置）、书库（搜索控件、结果卡、格式选择、下载面板、来源选择、登录弹窗）、书架（分类管理、选择、搜索、芯片）、收藏、书源管理、阅读器设置面板、帮助、传输页、各类弹窗与按钮统一使用 PaperCrystal 形状与更细的 0.5dp 描边；新增 `PaperTextField`；神回等处的说明文字精简。
- **Pixiv 页面**：画师页、作品页、收藏弹窗、瀑布流、排行条、搜索筛选、热门标签更新为暖曜石渐变遮罩与统一动效基元（`PixivMasonryFeed` 等）。
- **卡片主题色洗底**：默认 `card_tint_mix` 由 8% 收敛到 2.5%，并通过一次性迁移 `migrateCardTweaksDefaultsV3` 仅更新仍是旧默认值的用户。
- **主题名称**：新增“青岚 / 暮堇 / 松墨 / 胭脂 / 陶赭”的英文翻译，补充 WebDAV 相关英文文案。
- **阅读器**：范围批注列表样式更新；章节切换拉动提示、加载失败面板改用 PaperCrystal 样式。

### 文档与测试
- 更新 `PROJECT_GUIDE.md`，新增 `DirectComicNoVpnLiveDeviceTest` 等文件说明；更新 `DirectRouteTest`、`UnifiedSourceRepoTest`、`PaperCrystalTest`。

## 验证与已知边界（如实记录）

- **已通过**：`ReaderTurnFrameTest`（4 个用例）、`GestureBookmarkTest`、`PageTurnTapTest`、`ReaderHoldTest`、`ReaderW5RibbonTest`，以及 `ArchivePolishTest.movingTheFoldRetainsPageIdentityAndDrawsBothDirections`。
- **已知失败（与翻页无关，未处理）**：`ArchivePolishTest` 中 `shelfOffersAllBooksAndManagementWithoutOpeningTheFocusedBook`（找不到“仅显示前 60 本，切换网格查看全部”）与 `allThemeCombinationsAndCustomGrayKeepReadableInk`（对比度 4.09）。
- **未验证**：本次发布包含的 UI 统一、WebDAV 同步、直连路由与封面加载改动，仅编译通过，**未做全量单测，也未进行真机安装与实网复测**。翻页修复同样只经过 Robolectric 逐帧测试，未在真机上确认。
- 工作区中的 0 字节临时文件 `app/missing.jpg` 未纳入本次提交。

Android 7.0+ · ARM64。APK 沿用既有发布签名（证书 SHA-256 `3ee5fb4018a00457eb24cbbfc43e78967d24069b760a5d386d6c9454b3770794`），可覆盖安装。

## 下载

- [Ciallo-Reader-v1.10.0.apk](https://github.com/roxycon-dev/Ciallo-Reader/releases/download/v1.10.0/Ciallo-Reader-v1.10.0.apk) · 36149260 字节
- SHA-256 `7a55261ee7df579b63b0a1b50c1d524148c262f152cc77ff08d4e5a7233aca62`
- [SHA256SUMS.txt](https://github.com/roxycon-dev/Ciallo-Reader/releases/download/v1.10.0/SHA256SUMS.txt)
