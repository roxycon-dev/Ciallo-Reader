# Ciallo Reader 1.6.17

版本 **1.6.17 / 280**（2026-12-07），支持 Android 7.0+ 的 ARM64 设备。

## 本次更新

- **全局网络工具箱**　设置 → 网络工具箱现在统一管理所有书源、下载和图片请求的连接方式：跟随系统、直连、HTTP、SOCKS5 四种代理模式，支持代理用户名密码并加密保存；DoH 可选腾讯 DNSPod、阿里 DNS 或 Cloudflare；IPv4 优先可减少没有 IPv6 路由时的反复连接超时。共享 OkHttp 客户端统一注入，JS 书源与 Z-Library 链路同步生效。
- **网络报错会直接给出处理办法**　工具箱右上角新增「?」使用说明，按「看到什么报错、可能是什么问题、该开哪个开关」整理常见网络故障。书源、下载和错误提示也会带同样的建议：解析失败提示打开 DoH，连接超时或无法连接提示检查代理地址端口或切换直连，代理认证失败（407）提示检查代理账号密码，证书错误提示切换直连并校准设备时间，连接被重置提示更换代理或开关 DoH。
- **拷贝漫画·轻小说**　新增轻小说书源，与拷贝漫画共用 API。支持搜索、详情、分卷目录、卷正文与插图；在线阅读器按顺序显示插图并支持全屏查看，整本下载会逐卷抓取 TXT 和插图并打包 EPUB。节点失败会短暂冷却，成功的节点会被记住。
- **拷贝漫画漫画源节点更新**　移除已失效的 `api.copymanga.tv`，补充 `api.copy202601.com` 与 `api.2026copy.com` 两个候选节点，补丁版本升至 52。原有漫画阅读与下载链路保持独立，本次只调整节点列表。
- **正文 HTML 标签残留修复**　修复部分书源正文中直接显示 `<br>`、`<p>`、`&lt;br&gt;` 或双重实体的问题，在线阅读与 EPUB 打包使用同一份规范化正文。同步审计了同类解析路径，只在书源正文边界处理实体和布局标签，保留 pre/code、普通小于号和图片顺序。

## 升级说明

- 覆盖安装即可，书架、阅读进度、书签、下载记录和设置会保留。
- 已下载的旧书不会自动重写；受正文标签残留影响的书籍需要重新下载或重新导入。
- 网络设置修改后会清理 DNS 缓存，并作用于之后新建的网络客户端；重启应用可让已有客户端全部采用新设置。

## 验证

- `:app:compileDebugKotlin` 通过；`NetworkErrorGuidanceTest` 9 项、拷贝漫画与正文解析回归 35 项通过。
- 正式包 `Ciallo-Reader-v1.6.17.apk`，31,572,698 字节，SHA-256 `743fb22deddb8b8e2bdb70c85a25dc9ef14e369773be60122f3498ced532fc14`。`verifyReleaseSigning` 通过，`verify-apk-upgrade.py` 对 v1.6.10 检查包名、证书、versionCode 与 debuggable 通过。

## English

- **Global network toolbox**: Settings → Network toolbox now manages connections for every source, download, and image request. Choose Follow system, Direct, HTTP, or SOCKS5; proxy credentials are stored encrypted. DoH supports Tencent DNSPod, Alibaba DNS, and Cloudflare, and Prefer IPv4 avoids repeated timeouts on networks without an IPv6 route. The shared OkHttp client applies the policy to JS sources and Z-Library as well.
- **Actionable network errors**: a new “?” guide in the toolbox explains what each common error means and which switch to try. Source, download, and error messages now carry the same advice: open DoH when a host cannot be resolved, check the proxy host/port or switch to Direct on timeouts, check proxy credentials on 407, switch to Direct and verify the clock on certificate errors, and change proxy mode or toggle DoH when the connection is reset.
- **Copy Manga light novels**: a new light-novel source shares the Copy Manga API. It supports search, details, volume catalogues, volume text, and illustrations; the online reader shows images in order with a full-screen view, and full-book downloads fetch TXT and images volume by volume and package them as EPUB. Failed nodes cool down briefly and working nodes are remembered.
- **Copy Manga comic source nodes**: removed the dead `api.copymanga.tv`, added `api.copy202601.com` and `api.2026copy.com`, and bumped the patch to 52. The existing comic reading and download path is unchanged apart from the node list.
- **Literal HTML tags in source text**: fixed ``<br>``, ``<p>``, ``&lt;br&gt;``, and double-escaped entities appearing in source text. Online reading and EPUB packaging now share the same normalized text. The same audit covered other source parsers, while preserving pre/code blocks, ordinary less-than signs, and image order.

## Upgrade notes

- Install over the previous version; shelves, progress, bookmarks, downloads, and settings are kept.
- Existing downloaded books are not rewritten. Books affected by literal HTML tags need to be downloaded or imported again.
- Network changes clear the DNS cache and apply to newly created clients; restart the app so existing clients pick them up.

## 下载

- [Ciallo-Reader-v1.6.17.apk](https://github.com/roxycon-dev/Ciallo-Reader/releases/download/v1.6.17/Ciallo-Reader-v1.6.17.apk) · 31,572,698 字节
- SHA-256 `743fb22deddb8b8e2bdb70c85a25dc9ef14e369773be60122f3498ced532fc14`
- [SHA256SUMS.txt](https://github.com/roxycon-dev/Ciallo-Reader/releases/download/v1.6.17/SHA256SUMS.txt)

[GitHub Release and checksums](https://github.com/roxycon-dev/Ciallo-Reader/releases/tag/v1.6.17)