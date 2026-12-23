# Ciallo Reader 1.9.14.1（318）

## 本次更新

- **坏源直连移植（沿用 Pixiv 同款 Cloudflare QUIC/HTTP3 + 严格 TLS 1.3 + SNI 校验）**：
  - 在内置表 `DirectRouteRegistry.BUILT_IN` 与书源仓库 `v6/direct-routes.json`（rev 2，`v6/manifest.json` rev 19）同步接入 `picacg`、`ehentai`、`ehentai_api`（自有 IP `fallback`）、`nhentai`（精确 `nhentai.net`/`i3`/`t3`，不含在 CF 上握手中断的 `i1`/`i2`/`i4`/`i5`）、`mxs`（漫小肆）、`comick`、`hcomic`、`nineteen`（19漫画，不含在 CF 上超时的 `p3p.18rouman.vip`）、`mycomic` 与 `pufei`（扑飞）。
  - 全部路由强制 `verifyCertificates = true`（严格 CA + SNI 校验），不降低 TLS 安全性；显式代理及活跃系统代理模式下仍自动跳过直连增强。
  - **传输层修复**：`DirectCronetTransport` 自动透传 POST `Content-Type`（保障 PicACG 登录/搜索等请求）、收紧单槽超时至 `12s`、保留跳转 `finalUrl`；`JsMessageHandler` 让命中直连路由的 `nineteen`/`pufei` 等直接走 `SharedHttpTransport` → `DirectRouteInterceptor`，多槽 `callTimeout` 放宽至 `24s`。
- **修复 `comick` 搜索「源站返回网页而非接口数据」（书源 `js_comick` 1.3.2）**：补齐 `X-Requested-With: XMLHttpRequest`（避免 Laravel 302 跳转至首页 HTML），对 `< 3` 字符短关键词（如「雨」）改走浏览列表本地过滤，修复 `encodeURIComponent` 与 `maxPage` 计算。
- **Pixiv 全套 UI / 交互 / 动效重做（PaperCrystal + Liquid Glass + 弹簧物理）**：
  - 新增共享动效原语 `PixivMotionPrimitives.kt`（弹簧按压回弹、爱心绽放按钮与玫红光环、双击作品居中爱心绽放、悬浮毛玻璃状态提示不挤版、图标化弹窗行、毛玻璃圆钮）。
  - 画师头像默认改走 `GenericCoverLoader` 直连加载器；补齐 `artistAvatar`、`bannerUrl` 与相似画师 3 列作品预览条。
  - 全面重做 `PixivMasonryFeed`、`PixivArtworkScreen`（氛围画布、滚动感知毛玻璃顶栏、双击点赞、悬浮底部操作坞、可折叠简介、双列比例相关作品卡、头像评论卡）、`PixivArtistScreen`（横幅重叠头像、统计胶囊、真实收藏接入、3 图预览相似画师卡）、`PixivBookmarkSheet`（公开/私密分段切换 + 作品标签一键勾选）、`PixivSearchFilters`（紧凑 34dp 筛选胶囊）、`PixivRankingBar`（动画日期胶囊）、`PixivTrendingTagsGrid` 与 `PixivUgoiraPlayer`（自然画幅动图播放器 + 悬浮控制条）。
- **应用内更新历史**：在 `ReleaseHistoryDialog` 置顶 `1.9.14.1` 条目。

## 验证与已知边界（如实记录）

- **单元测试**：`Pixiv*`、`network.*`（含新增漫画源直连与 POST/跳转回归）、`UnifiedSourceRepoTest`、`discover.*`、`ManagedComickSourceTest` 共 206 项通过（0 失败 / 1 跳过；`DiscoverW6SurfaceTest` 单独复跑通过）；`SourceTlsVerificationTest` 单独复跑 11/11 通过；`DiscoverUiTest`（含 `1.9.14.1` 历史校验）复跑通过。合计 **217+ 项通过，0 失败**。
- **书源仓库（rev 19）**：`build_v6.py --check`、`runtime_v5.py --check`、20/20 unittest 与 `copymanga_novel_fixture.mjs` / `fanqie_fixture.mjs` 全部通过；`venera_node_runner` 实测 `js_comick` 搜「雨」返回空数组不报错、搜「one」返回真实列表且 `maxPage=2`。
- **已知边界**：`bilimanga`（`89.208.246.213`，非 Cloudflare `nginx` 403）属源站防爬/登录限制，无法通过 CF 边缘直连解决；本机未接大陆无 VPN 真机做端到端复测，`mycomic`/`ehgt` 等在部分出口 IP 仍可能触发站点自身 403 验证。

Android 7.0+ · ARM64。APK 沿用既有发布签名（证书 SHA-256 `3ee5fb4018a00457eb24cbbfc43e78967d24069b760a5d386d6c9454b3770794`），可覆盖安装。

## 下载

- [Ciallo-Reader-v1.9.14.1.apk](https://github.com/roxycon-dev/Ciallo-Reader/releases/download/v1.9.14.1/Ciallo-Reader-v1.9.14.1.apk) · 36058889 字节
- SHA-256 `ad0a1f8cde697bf5236e794681d5f8468bcbd48f17a3893e7fe63419a3e44b6e`
- [SHA256SUMS.txt](https://github.com/roxycon-dev/Ciallo-Reader/releases/download/v1.9.14.1/SHA256SUMS.txt)
