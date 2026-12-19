# Ciallo Reader 1.9.13.1（315）

## 本次更新

- **番茄书源改为可热更新的 v6 JS 书源**：搜索、官方详情、目录、在线正文与整本 EPUB 下载全部由书源仓库 `v6/sources/fanqie`（3.0.0）下发并在 QuickJS 中运行；以后番茄接口调整只需更新书源仓库即可生效，无需再发 APK。正文改走番茄签名阅读通道（DH 密钥交换 + AES-CBC/gzip 本地解密），免费章节可取得完整明文，不再有字体混淆乱码，也不依赖不稳定的第三方正文网关。未同步仓库或离线首次启动时仍保留内置原生实现兜底。
- **Pixiv 免代理直连**：网络解析层将 Pixiv API、OAuth、账号页与图片域名固定到已验证承载 Pixiv 有效证书的 Cloudflare 边缘地址，保留 SNI 与证书校验；Pixiv 网络错误提示区分 DNS、TLS、超时与不可达。网页授权登录仍受本地 DNS 影响，可先使用「粘贴 refresh_token」登录。
- **拷贝轻小说**：修复插图 EPUB 把内部章节 ID 当作 HTTP Referer 的问题；书源仓库同步 2.1.2 纯文本/插图修复（PC 端为热更新）。
- **书源列表**：修复长书源卡片末尾几项开关点不动的问题（装饰层与可点击行分离）；番茄托管源放开整本下载后，聚合与单源入口统一按书源实际能力显示下载操作。

## 说明

- 书源仓库：`v6/manifest.json` rev 16，番茄源切换为 JS 运行时；拷贝轻小说 2.1.2。
- 建议先完成一次书源同步，再使用番茄搜索/阅读/下载，以启用可热更新的 JS 实现。

Android 7.0+ · ARM64。APK 沿用既有发布签名，可覆盖安装。

## 下载

- [Ciallo-Reader-v1.9.13.1.apk](https://github.com/roxycon-dev/Ciallo-Reader/releases/download/v1.9.13.1/Ciallo-Reader-v1.9.13.1.apk) · 35862281 字节
- SHA-256 `cc32e95e327ee97f16eafbb923264b483c535fa4e3b7e0e3686adbf93988b530`
- [SHA256SUMS.txt](https://github.com/roxycon-dev/Ciallo-Reader/releases/download/v1.9.13.1/SHA256SUMS.txt)
