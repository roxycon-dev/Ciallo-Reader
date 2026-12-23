# Ciallo Reader 1.9.13.2（316）

## 本次更新

- **修复拷贝漫画轻小说「有目录但在线看不了、下载不了」**：根因不在书源接口，而在 QuickJS 桥接——`Network.fetchBytes()` 返回的是 `ArrayBuffer`，quickjs-kt 在把裸 `ArrayBuffer` 传给 `sendMessageSync` 时会丢成空值，`Convert.decodeResponseText` 因此得到空字符串，每卷都报「该卷没有可读取的正文」。现在 JS 运行时把所有字节型 `Convert` 参数先归一化为 `Int8Array` 再交给 Kotlin；书源脚本 2.1.3 也做了兼容包裹（把 `ArrayBuffer` 转成 `Uint8Array`），因此**不升级 APK、只同步书源仓库 rev17 也能修好旧版本**。实机 QuickJS 复测 GBK 卷正文解码正常，在线阅读与整本下载均可用。
- **Pixiv 免代理直连增强（Cronet QUIC/HTTP3）**：在 1.9.13.1 的固定 Cloudflare 边缘 DNS 之上，新增 Cronet 传输——对 Pixiv 主机通过已验证的边缘地址建立 QUIC/HTTP3 连接，TLS 握手加密在 QUIC 内部完成、SNI 不暴露在明文握手里，同时保持证书与 SNI 校验；`addQuicHint` + `HostResolverRules` 把域名固定到边缘 IP，QUIC 不可用时自动回退到共享 OkHttp 的边缘 DNS 路径，显式代理模式仍走代理，非 Pixiv 主机完全不受影响。参考 pixez 的 `NetworkMode.ech` / `http3` 原理移植，未采用其 `compat` 模式（`verifyCertificates=false, sni=false`），避免降低 TLS 安全。
- **修复 E-Hentai H@H 图片路由误判**：全量单元测试复核时发现 `isEhentaiHathImageUrl` 复用了会给 `//host/...` 补 `https:` 的页面地址校验，无 scheme 的协议相对图片地址会被误送进 H@H 专用 Cronet 缓存。现在只有显式 `https://` 且 authority 为 `hath.network` 的图片才走专用传输，其余交回常规图片加载器；页面地址解析行为不变。
- **书源仓库全量复核**：v6 manifest rev17。JS 公开源全部通过实网「搜索 → 详情 → 在线阅读/插画」审计（含 `aimanhua`、`comick`、`copy_manga`、`fanqie`、`goda`、`hitomi`、`jm`、`manhuaren`、`nhentai`、`wnacg`、`copymanga_novel` 等）；12 个原生小说/漫画源在模拟器实网通过「搜索 → 详情 → 在线读取」。需要登录或人机验证的源（BiliManga、MyComic、Picacg、Vomic、E-Hentai、Pepper&Carrot）属于既有登录/验证流程，不是匿名可修的接口故障；SF 轻小说测试书含 VIP 锁定章节，属于源站权限限制。

## 直连验证说明（如实记录）

- 共享 OkHttp 路径实网可达 `Pixiv API`，未登录时返回预期 OAuth `400 invalid_request`（不是网络失败），Pixiv 图片返回 `200`，证明**不经 VPN/代理即可到达 Pixiv**。
- Cronet 路径实测 API `status=400 protocol=h2 len=191`、图片 `status=200`；本地 UDP 监听确认 Cronet 会发出 QUIC Initial 包，但当前 Windows 沙箱与 Android 模拟器网络对外部 UDP/443 全超时，无法在此环境观察到 `h3` 协商成功，故自动回退 HTTP/2。也就是说：**直连已可用，HTTP/3 在阻断 UDP 的网络下会按设计回退**；在允许外部 UDP/443 的正常网络里才会协商出 `h3`。

Android 7.0+ · ARM64。APK 沿用既有发布签名，可覆盖安装。

## 下载

- [Ciallo-Reader-v1.9.13.2.apk](https://github.com/roxycon-dev/Ciallo-Reader/releases/download/v1.9.13.2/Ciallo-Reader-v1.9.13.2.apk) · 35866197 字节
- SHA-256 `f871012bbd75c492680af69cbfbb045ca455a18f7d599db4100cc3cc7b99218e`
- [SHA256SUMS.txt](https://github.com/roxycon-dev/Ciallo-Reader/releases/download/v1.9.13.2/SHA256SUMS.txt)
