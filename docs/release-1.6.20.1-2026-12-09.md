# Ciallo Reader 1.6.20.1

版本 **1.6.20.1 / 284**（2026-12-09），支持 Android 7.0+ 的 ARM64 设备。

## 本次更新

- **爱丽丝书屋（`alicesw`）登录体系修正为 JWT Bearer 鉴权**：站点前端把登录令牌存放在 localStorage，调用 `/api/v1/…` 时通过 `Authorization: Bearer <access_token>` 鉴权，浏览器 Cookie 并不参与接口鉴权；旧版把 Cookie 当作登录凭据保存，界面显示登录成功但所有请求仍然 401。本次修复：
  - **账号密码 + 图片验证码登录**：验证码接口 `POST /api/v1/auth/captcha` 返回 4 位图形验证码并下发 `server_name_session` 会话粘性 Cookie；登录时锁定同一线路、回传该 Cookie 与 `Origin`，并同时解析 `data.tokens.access_token` / `data.tokens.refresh_token` 嵌套结构（旧版只读顶层 `data.access_token`，即使账号密码与验证码全部正确也会报“登录成功但未返回访问令牌”）。
  - **粘贴 Token 登录**：可粘贴 `access_token` / `refresh_token`，兼容 `Bearer …`、JWT 原文、JSON（`{"access_token":…,"refresh_token":…}` 或 `data.tokens` 结构）与 `access_token=…; refresh_token=…` 形式；先用 `GET /api/v1/users/me` 校验 access_token，过期则用 refresh_token 换取新令牌对；普通浏览器 Cookie 会被明确拒绝并提示改用 Token 或账号密码登录。
  - **2 小时过期前主动续期**：解析 JWT `exp`（站点 access_token 有效期 7200 秒），在过期前 30 秒主动刷新；刷新流程用互斥锁串行化，避免单次使用的 refresh_token 被并发请求烧掉；接口返回 401 时刷新后自动重试；`isLoggedIn()` 以 refresh_token 优先判断，避免 access_token 过期就判定掉线。
  - **登录弹窗**：第二个页签由「粘贴 Cookie」改为「粘贴 Token」，输入框提示 2 小时有效期，并说明该站使用 localStorage JWT、不使用 Cookie。
- 保留 1.6.20 的全部改动：漫画 3D 仿真翻页放大后滑至左/右边缘触发翻页（翻页重置 1x），以及 14 个内置小说源（`ixdzs8`、`quanben`、`alicesw`、`copymanga_novel`、`biquge_co`、`xyuzhaiwu`、`sfacg`、`ihuaben`、`fanqie`、`xbookcn`、`auto_novel` 等）的下载、目录、鉴权与断点续传修复。

## 升级说明

- 覆盖安装即可，书架、阅读进度、书签、下载记录和设置会保留。
- 若此前在爱丽丝书屋保存过浏览器 Cookie，升级后会被判定为无效凭据；请改用「账号密码 + 图形验证码」登录，或粘贴浏览器 localStorage 中的 `access_token` / `refresh_token`。

## 验证

- 单元测试：`NovelSourceAuditFixesTest`（11/11，含 JWT Bearer 拒收 Cookie、`/users/me` 校验、过期前主动刷新、`data.tokens` 解析与验证码会话 Cookie 绑定）、`AliceSwParserTest`（13）、`FanqieGatewayTest`（8）、`CopyMangaNovelSourceTest`（10）、`PublisherNovelSourceTest`（7）、`WebNovelEndToEndTest`（3，1 跳过）、`GuestNovelIntegrityTest`（7）、`GuestNovelResumeTest`（7）通过：合计 66 项，0 失败、1 跳过。
- `:app:assembleRelease` 构建成功，`:app:verifyReleaseSigning` 与 `:app:lintVitalRelease` 通过。
- 正式包 `Ciallo-Reader-v1.6.20.1.apk`，31,625,126 字节，SHA-256 `8091874ddd263e13ab713dadc4532c0d38314148e57fa59bf47dfb4cdc94a6a7`。
- 本次未做真机安装与爱丽丝书屋在线登录实测（本机网络无法直连站点线路）；结论基于单元测试与站点前端鉴权脚本的接口契约核对。

## English

- **AliceSw (`alicesw`) authentication corrected to JWT Bearer**: the site keeps tokens in `localStorage` and authenticates `/api/v1/...` requests with `Authorization: Bearer <access_token>`; browser cookies are not used for API auth. The previous build stored cookies as credentials, reported a successful login, and then failed every request with 401. This release:
  - **Email/password + image captcha login**: `POST /api/v1/auth/captcha` returns a 4-character captcha and a `server_name_session` sticky cookie; the login request is pinned to the same mirror and carries that cookie plus `Origin`, and parses the nested `data.tokens.access_token` / `data.tokens.refresh_token` payload.
  - **Paste-token login**: accepts access and refresh tokens in `Bearer ...`, raw JWT, JSON (`data.tokens` included) and `access_token=...; refresh_token=...` forms, verifies the access token against `GET /api/v1/users/me`, refreshes with the refresh token when expired, and explicitly rejects browser cookies.
  - **Proactive refresh before the 2-hour expiry**: parses the JWT `exp`, refreshes 30 seconds early, serializes refreshes behind a mutex so a single-use refresh token cannot be burned by concurrent requests, and retries once after a 401. `isLoggedIn()` now prefers a stored refresh token.
  - **Login dialog**: the second tab is now "Paste Token" with a note about the 2-hour access-token lifetime and the Bearer-only auth model.
- All 1.6.20 fixes are retained: zoomed 3D comic curl edge-swipe page turning (new pages reset to 1x) and the comprehensive download/catalog/auth/resume repairs across the 14 built-in novel sources.

## 下载

- [Ciallo-Reader-v1.6.20.1.apk](https://github.com/roxycon-dev/Ciallo-Reader/releases/download/v1.6.20.1/Ciallo-Reader-v1.6.20.1.apk) · 31,625,126 字节
- SHA-256 `8091874ddd263e13ab713dadc4532c0d38314148e57fa59bf47dfb4cdc94a6a7`
- [SHA256SUMS.txt](https://github.com/roxycon-dev/Ciallo-Reader/releases/download/v1.6.20.1/SHA256SUMS.txt)

[GitHub Release and checksums](https://github.com/roxycon-dev/Ciallo-Reader/releases/tag/v1.6.20.1)
