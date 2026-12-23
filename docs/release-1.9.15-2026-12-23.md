# Ciallo Reader 1.9.15（320）

## 本次更新

- **爱丽丝书屋线路池改为资源仓库热更新**：`Ciallo-Reader-Sources` 的 `runtime-v5/sources/alicesw/rule.json` 新增 `nativeNovel.hosts` 与 `nativeNovel.publish`（`runtime-v5/catalog.json` rev 7；`v6/manifest.json` rev 20 / `alicesw` 2.1.0）。App 同步目录后优先采用仓库下发的线路与发布页；以后线路变更只需修改资源仓库并重新生成目录，无需再发版。
- **自动读取发布页新地址**：线路池并行抓取 `alicesw.net`、`alicesw.click`、`alicesw.quest`、`alicesw.club`、`alicesw.me` 等发布页，解析新线路并同时保留 `www.` 与裸域候选、过滤发布页自身；发现结果持久化保存。预设线路更新为 2026-12-23 实测可用的 `www.alicesw.homes`、`www.alicesw5.homes`、`alicesw.homes`、`alicesw2/3/4.homes`、`www.alicesw.tw` 等，移除失效的 `alicesw6.homes`。
- **爱丽丝书屋节点管理与自定义线路**：书源管理「爱丽丝书屋」行新增「节点」入口（新增 `AliceSwNodeManager` 与 `AliceSwNodeManagementScreen`），支持单个/全部检测线路、从发布页刷新、手动选择并固化线路，以及添加/删除自定义地址；搜索、发现、详情、章节、官网跳转均跟随当前选定节点，自动容灾不会覆盖用户手动固化的选择。
- **规则校验加固**：`ManagedNativeNovel` 与资源仓库编译器严格校验 `hosts` / `publish` 的域名格式、数量、去重与公共 TLD，拒绝非 HTTPS、内网/保留 TLD 与非法主机。

## 验证与已知边界（如实记录）

- **书源仓库**：`runtime_v5.py --check`（catalog rev 7）、`build_v6.py --check`（manifest rev 20，40 源）、21/21 unittest 全部通过。
- **App 定向单测**：`AliceSw*`（含新增 `AliceSwNodeFeatureTest`）、`ManagedNativeNovelTest`、`DictionaryTest`、`OnlineNovelOfficialLinkTest`、`NovelSourceAuditFixesTest`、`SettingsServicesW6UiTest` 全部通过；新增用例覆盖资源规则校验、自定义节点选择与发布页自动发现。
- **实网核验（2026-12-23，国内网络）**：`www.alicesw.homes`、`www.alicesw5.homes`、`alicesw.homes`、`alicesw5.homes`、`alicesw2.homes`、`www.alicesw2.homes`、`alicesw3.homes`、`www.alicesw1.homes`、`alicesw1.homes`、`alicesw4.homes`、`www.alicesw.tw` 搜索/详情/目录/票据/正文链路通过；`alicesw6/7/8.homes` 与 `www.alicesw.com` 当前在国内网络不可用或 DNS 被污染，已降级保留为后备。
- **已知边界**：全量单测仍有 3 个与本次改动无关的既有失败（`MobiFileImportTest` 的 64MB 字符串导致测试 JVM OOM、`ComicCatalogOrderReconciliationTest` 目录顺序持久化断言失败）；本次未修改这些模块。未进行真机安装复测。

Android 7.0+ · ARM64。APK 沿用既有发布签名（证书 SHA-256 `3ee5fb4018a00457eb24cbbfc43e78967d24069b760a5d386d6c9454b3770794`），可覆盖安装。

## 下载

- [Ciallo-Reader-v1.9.15.apk](https://github.com/roxycon-dev/Ciallo-Reader/releases/download/v1.9.15/Ciallo-Reader-v1.9.15.apk) · 36078357 字节
- SHA-256 `e33125bd706f2e56f0de51102b91288f043386b9847b00d5cc93dc59d790c871`
- [SHA256SUMS.txt](https://github.com/roxycon-dev/Ciallo-Reader/releases/download/v1.9.15/SHA256SUMS.txt)
