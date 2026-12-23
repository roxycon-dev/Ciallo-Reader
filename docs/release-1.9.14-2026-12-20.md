# Ciallo Reader 1.9.14（317）

## 本次更新

- **通用直连路由层与热更新路由表**：把原先仅服务 Pixiv 的固定边缘 DNS 与 Cronet QUIC/HTTP3 拦截器泛化为 `DirectRouteRegistry` + `DirectCronetTransport` + `DirectRouteInterceptor`，支持精确域名与 `*.domain` 最长后缀通配匹配、`replace`/`fallback` 双模式、共享 Cronet 引擎池（最多 4 槽）与边缘 IP 粘性选择（5 分钟 TTL），以及失败自动回退 OkHttp。证书校验与 SNI 验证强制开启（禁止 `verifyCertificates=false` 与私网/回环/CGNAT IP）；显式代理（`HTTP`/`SOCKS5`）及检测到活跃系统代理的 `SYSTEM` 模式自动跳过直连增强，无系统代理的默认 `SYSTEM` 与 `DIRECT` 模式正常启用。
- **书源仓库 `v6/direct-routes.json` 热更新同步**：接入 `UnifiedSourceRepoFetcher` / `Store` / `Models` / `Registry` / `Runtime`，随 `v6/manifest.json`（rev18）一起完成 SHA-256、体积、结构与版本单调校验、原子落盘及损坏回滚；内置默认路由表保留已验证的 `pixiv` 与 `cdndm5` 配置，不会静默退化为空。
- **Pixiv 专属看图体验升级（参考 PixEz 设计思路，适配纸晶风格）**：
  - 发现和单源搜索的 Pixiv 结果以作品宽高比自适应瀑布流展示，点击直达专属纸晶作品页与画师页；非 Pixiv 路由与书库默认源保持不变。
  - 补全作品页与画师页交互：接入关注/取消关注（修正取消关注时误返回 `true` 的问题）、公开/私密与多标签收藏弹窗（`POST /v2/illust/bookmark/add` / `POST /v1/illust/bookmark/delete`）、画师「收藏」与「相关画师」分页、相关作品、评论加载与 Ugoira 动图元数据/归档流式读取；支持已加载结果本地筛选、本地屏蔽与 `R-18` 角标（遵循纯净模式 `splashPureMode`，元数据缺失 `x_restrict` 时仍 fail-closed 隐藏）。
  - **修复原图保存链路**：为 `PixivOriginalTransport` 接回 `DirectRouteInterceptor` 并补齐 `Referer` 与 `User-Agent` 请求头，避免大陆免代理环境下保存原图失败；Android 10+ 继续经 MediaStore 流式保存，严格保持 HTTPS 与域名校验。
  - 修正顶栏状态栏内边距（`.statusBarsPadding()`）与 `PixivGalleryImage` 默认 `ContentScale.Crop`。
  - 在应用内更新历史中补齐 `1.9.13.1`、`1.9.13.2` 与 `1.9.14` 条目。

## 验证与已知边界（如实记录）

- JVM 定向回归：`Pixiv*`、`network.*`、`UnifiedSourceRepoTest`、`discover.*` 共 24 个测试类、200 项用例全部通过（0 失败 / 0 错误 / 1 跳过，含 `PixivUiSmokeTest` 切至 Robolectric Native 图形模式以正确命中 `SquircleShape` 裁剪卡片）；`SourceTlsVerificationTest` 单独复跑 11/11 通过。合并共 **211 项通过，0 失败**。
- 书源仓库校验（rev18）：`build_v6.py --check`、`runtime_v5.py --check`、20/20 unittest 与 `copymanga_novel_fixture.mjs` / `fanqie_fixture.mjs` 此前已全部通过。
- **验证边界**：本轮打包环境为 Windows 宿主（未接真机实测大陆免 VPN 出口，也未以真实 Pixiv 账号跑端到端在线接口回归）；涉及 `v6/direct-routes.json` 的其他海外/CF 候选源仍未在大陆免 VPN 真机逐一确认，故生产路由表仅保留已验证的 `pixiv` 与 `cdndm5`。

Android 7.0+ · ARM64。APK 沿用既有发布签名（证书 SHA-256 `3ee5fb4018a00457eb24cbbfc43e78967d24069b760a5d386d6c9454b3770794`），可覆盖安装。

## 下载

- [Ciallo-Reader-v1.9.14.apk](https://github.com/roxycon-dev/Ciallo-Reader/releases/download/v1.9.14/Ciallo-Reader-v1.9.14.apk) · 36023389 字节
- SHA-256 `25b3871ffd8c71203eaa0a99e2f375b7c3f076f7e631188a38012e77983a91e8`
- [SHA256SUMS.txt](https://github.com/roxycon-dev/Ciallo-Reader/releases/download/v1.9.14/SHA256SUMS.txt)
