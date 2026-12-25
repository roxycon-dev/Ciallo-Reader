# Ciallo Reader 1.10.2（323）更新说明 · 2026-12-25

本版本重点修复 **MYCOMIC**、**哔哩漫画** 无法使用以及 **E-Hentai** 搜索 → 详情 → 在线阅读器流程中断的问题，配套官方书源仓库版本 `2026.12.25.02`（rev 25，`direct-routes.json` rev 5）。

## 修复内容

### 1. E-Hentai 在线阅读器全流程修复
- **根因**：`js_ehentai` 的 `loadThumbnails` 此前给分页链接追加了 `&nw=session`（如 `?p=1&nw=session`），实测 E-Hentai 对带 `nw=session` 的分页请求会 302 重定向回第 0 页并丢弃 `p=1`，导致所有超过 20 页的画廊在打开在线阅读器时全部触发 `Repeated gallery page` 失败。
- **修复**：
  - `js_ehentai` 升级至 `1.2.2`：分页与详情请求改为纯 `?p=N` / `?hc=1` 配合 `Cookie: nw=1`（仅在命中内容警告页时回退一次 `nw=session`）；复用详情页已获取的首屏 `/s/` 链接，多页画廊按 3 并发分批拉取避免触发频控；加固 `parseImageUrl`、`loadInfo` 标签与 `parseComments` 空安全；在 `onImageLoad` 中解析并透传 `nl` 节点切换参数。
  - Android 端 `JsComicSource.resolveEhentaiImage` 捕获瞬时解析异常并自动带 `nl` 切换 H@H 节点重试；`JsMessageHandler.fetchImageBytes` 遵循显式代理并将单次 Cronet 超时收紧至 20 秒；`OnlineComicReaderScreen` 在 `/s/` 页解析失败时明确抛出网络异常，避免把网页 HTML 送进图片解码器。

### 2. MYCOMIC 不可用修复
- **根因**：`js_mycomic` 请求头带有 HTTP/1.1 逐跳头 `Connection: keep-alive`，而 `DirectCronetTransport` 此前未过滤该请求头，在 Cronet HTTP/3（QUIC）通道下违反协议规范导致请求失败并回落被阻断的 TCP；同时直连返回 403 且用户已完成浏览器验证时，仍无法回退到已验证的 WebView 会话；远端 v6 脚本也缺少平衡括号章节 JSON 解析补丁。
- **修复**：
  - `DirectCronetTransport` 与 `JsMessageHandler.cronetRequest` 统一过滤 `Connection`、`Keep-Alive`、`Proxy-Connection`、`Transfer-Encoding`、`Upgrade`、`TE`、`Accept-Encoding`、`Content-Length`、`Host`。
  - `js_mycomic` 升级至 `1.1.1`：移除逐跳头，合入平衡括号章节 JSON 解析器 `__cialloChapterJson`（修复章节名含 `]` 导致解析失败或串入推荐章节）并统一图片请求 UA。
  - 直连路由补齐 `www.mycomic.com` 与 `*.biccam.com`；直连若遇 403 且已完成浏览器验证，自动回退已验证的 WebView 会话。

### 3. 哔哩漫画不可用修复
- **根因**：
  1. 书源仓库 `js_bilimanga/meta.json` 误标 `loginRequired: true`，导致在未「登录」前搜索、发现、详情全部被直接拦截为需登录；
  2. 原站章节页 `/read/...` 缺少 `Cookie: night=1` 会返回「抱歉，章节不支持桌面电脑端浏览器显示」空壳页，而客户端此前在浏览器隔离模式下把脚本显式 Cookie 一并清空；
  3. 原站 `/search/` 在用户完成站内图形验证码「验证」后，因直连路由优先级屏蔽了 WebView 验证会话，导致搜索仍然反复要求验证。
- **修复**：
  - `js_bilimanga` 升级至 `1.2.2`：`meta.json` 修正为 `loginRequired: false`，阅读请求携带 `Cookie: night=1`，补齐 `onThumbnailLoad` 与媒体防盗链请求头。
  - Android 端 `JsComicSource` 不再将浏览器验证型书源纳入账号登录门禁；`JsMessageHandler` 保留脚本显式公共 Cookie（同时继续严格隔离旧 `JsCookieJar`），并对已完成验证的哔哩漫画 `/search/` 路由启用已验证 WebView 会话；`MyComicBrowserReader` 同步为哔哩漫画注入 `night=1`。
  - 直连路由新增 `i.motiezw.com`、`w.motiezw.com`、`*.motiezw.com` 加速章节图片加载。

## 验证与产物信息

- **书源仓库测试**：`python -B tools/build_v6.py --check` 与 `python -B -m unittest discover -s tests -v`（81/81 通过），`node --check` 语法校验通过，HTTP/3 实时三源端到端链路验证通过。
- **Android 单元测试**：9 个回归套件共 84 条用例全部通过（0 失败）。
- **安装包**：`Ciallo-Reader-v1.10.2.apk`（`versionCode = 323`，大小 `36,156,044` 字节）
- **APK SHA-256**：`748c6afd18853ed11b5baff632506cfc95a951d92118a59d40d1eb934f48f8ee`
- **正式签名证书 SHA-256**：`3ee5fb4018a00457eb24cbbfc43e78967d24069b760a5d386d6c9454b3770794`（与 `signing/release-cert.sha256` 一致，可直接覆盖安装）

