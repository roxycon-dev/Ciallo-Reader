# releases

**2.0.8.3 / 339** · [GitHub Release](https://github.com/roxycon-dev/Ciallo-Reader/releases/tag/v2.0.8.3) · [下载 APK](https://github.com/roxycon-dev/Ciallo-Reader/releases/download/v2.0.8.3/Ciallo-Reader-v2.0.8.3.apk) · [SHA-256](SHA256SUMS-v2.0.8.3.txt) · [更新说明](../docs/release-2.0.8.3-2027-01-01.md)

优化存储位置和迁移界面，小说与漫画打开文件夹，支持书架重命名。

**2.0.8.2 / 338** · [GitHub Release](https://github.com/roxycon-dev/Ciallo-Reader/releases/tag/v2.0.8.2) · [下载 APK](https://github.com/roxycon-dev/Ciallo-Reader/releases/download/v2.0.8.2/Ciallo-Reader-v2.0.8.2.apk) · [SHA-256](SHA256SUMS-v2.0.8.2.txt) · [发布说明](../docs/release-2.0.8.2-2027-01-01.md)

支持阅读器跟随系统深浅色、自定义小说与漫画目录、批量迁移及打开漫画文件夹，并改进发现页聚合加载。

**2.0.8.1 / 337** · [GitHub Release](https://github.com/roxycon-dev/Ciallo-Reader/releases/tag/v2.0.8.1) · [下载 APK](https://github.com/roxycon-dev/Ciallo-Reader/releases/download/v2.0.8.1/Ciallo-Reader-v2.0.8.1.apk) · [SHA-256](SHA256SUMS-v2.0.8.1.txt) · [发布说明](../docs/release-2.0.8.1-2026-12-31.md)

修复备份/恢复、导入后重进丢书与书架白屏卡死；新增有界并行批量导入流水线大幅提速并消除卡顿；修复番茄小说（公开聚合）书评接口（配套书源 `2026.12.31.04` / `fanqie 3.0.4`）；为「划线」页签本章与跨章热门划线统一新增醒目「定位」按钮。

**2.0.8 / 336** · [GitHub Release](https://github.com/roxycon-dev/Ciallo-Reader/releases/tag/v2.0.8) · [下载 APK](https://github.com/roxycon-dev/Ciallo-Reader/releases/download/v2.0.8/Ciallo-Reader-v2.0.8.apk) · [SHA-256](SHA256SUMS-v2.0.8.txt) · [发布说明](../docs/release-2.0.8-2026-12-31.md)

修复书源同步被镜像缓存卡在旧版本（`manifest.json` 防缓存参数、低 TTL 镜像优先、同版本并发探测后续镜像自动发现新 `revision`）；修复番茄小说无章评章节返回 `comments: null` 报错（配套书源仓库 `2026.12.31.03` / `fanqie 3.0.3`）。

**2.0.7 / 335** · [GitHub Release](https://github.com/roxycon-dev/Ciallo-Reader/releases/tag/v2.0.7) · [下载 APK](https://github.com/roxycon-dev/Ciallo-Reader/releases/download/v2.0.7/Ciallo-Reader-v2.0.7.apk) · [SHA-256](SHA256SUMS-v2.0.7.txt) · [发布说明](../docs/release-2.0.7-2026-12-31.md)

修复番茄小说（公开聚合）评论接口（切换至无签名 UGC 接口并补齐段评与章评）；修复本句与本段评论重复；强化热门划线定位（1000 条拉取、子章节聚合、8 段跨段、脚注符号忽略、高阈值模糊与分区展示）；重构「切换评论源」弹窗；修复漫评重复评论源栏与繁体搜索回退。

**2.0.6 / 334** · [GitHub Release](https://github.com/roxycon-dev/Ciallo-Reader/releases/tag/v2.0.6) · [下载 APK](https://github.com/roxycon-dev/Ciallo-Reader/releases/download/v2.0.6/Ciallo-Reader-v2.0.6.apk) · [SHA-256](SHA256SUMS-v2.0.6.txt) · [发布说明](../docs/release-2.0.6-2026-12-31.md)

修复 JM、E-Hentai 与 PicACG 漫画封面不显示（补齐 PicACG 301 图床与 JM 动态 CDN 路由、新增严格校验的 `ehgt.org` 无 SNI 缩略图直连）；重构独立单源漫画评论面板（移除聚合）；全面升级小说评论书籍匹配引擎与「全部」跨源搜索弹窗。

**2.0.5 / 333** · [GitHub Release](https://github.com/roxycon-dev/Ciallo-Reader/releases/tag/v2.0.5) · [下载 APK](https://github.com/roxycon-dev/Ciallo-Reader/releases/download/v2.0.5/Ciallo-Reader-v2.0.5.apk) · [SHA-256](SHA256SUMS-v2.0.5.txt)

全量评论源修复与聚合段评/章评/书评/划线全适配（热门排序、出处徽章与划线显示门槛），同时整合目录快速滚动条、深色模式跟随系统及多格式本地电子书导入增强。

**2.0.2 / 329（待发布）** · [GitHub Release](https://github.com/roxycon-dev/Ciallo-Reader/releases/tag/v2.0.2) · [下载 APK](https://github.com/roxycon-dev/Ciallo-Reader/releases/download/v2.0.2/Ciallo-Reader-v2.0.2.apk) · [SHA-256](SHA256SUMS-v2.0.2.txt) · [发布说明](../docs/release-2.0.2-2026-12-30.md)

重构小说与漫画评论体验，加入纯绘制热力划线、五级段评气泡、引用定位，以及评论源容灾与熔断。

**2.0.1 / 328** · [GitHub Release](https://github.com/roxycon-dev/Ciallo-Reader/releases/tag/v2.0.1) · [下载 APK](https://github.com/roxycon-dev/Ciallo-Reader/releases/download/v2.0.1/Ciallo-Reader-v2.0.1.apk) · [SHA-256](SHA256SUMS-v2.0.1.txt) · [发布说明](../docs/release-2.0.1-2026-12-30.md)

修复关闭 VPN 后所有小说源与漫画源连接失败（动态代理/DNS/认证、VPN/网络切换自动清理与重建 Cronet、失效系统代理冷却回退直连与 QUIC、AliDNS `/resolve` 与 DoH 失败回退系统 DNS）。

**2.0.0 / 327** · [GitHub Release](https://github.com/roxycon-dev/Ciallo-Reader/releases/tag/v2.0.0) · [下载 APK](https://github.com/roxycon-dev/Ciallo-Reader/releases/download/v2.0.0/Ciallo-Reader-v2.0.0.apk) · [SHA-256](SHA256SUMS-v2.0.0.txt) · [发布说明](../docs/release-2.0.0-2026-12-29.md)

新增电子书全模式音量键翻页（带开关与听书自动退让）、小说与漫画多源原文评论系统、听书句级同步与悬浮迷你条，以及外部文件「打开方式」/分享导入强化。

**1.9.15 / 320** · [GitHub Release](https://github.com/roxycon-dev/Ciallo-Reader/releases/tag/v1.9.15) · [下载 APK](https://github.com/roxycon-dev/Ciallo-Reader/releases/download/v1.9.15/Ciallo-Reader-v1.9.15.apk) · [SHA-256](SHA256SUMS-v1.9.15.txt) · [发布说明](../docs/release-1.9.15-2026-12-23.md)

爱丽丝书屋线路支持资源仓库热更新，自动从 alicesw.net 发布页发现新地址，并新增节点管理与自定义线路。

**1.9.13 / 314** · [GitHub Release](https://github.com/roxycon-dev/Ciallo-Reader/releases/tag/v1.9.13) · [下载 APK](https://github.com/roxycon-dev/Ciallo-Reader/releases/download/v1.9.13/Ciallo-Reader-v1.9.13.apk) · [SHA-256](SHA256SUMS-v1.9.13.txt) · [发布说明](../docs/release-1.9.13-2026-12-19.md)

新增 Pixiv 原生书源（画师/作品 ID、推荐榜单、关注画师更新与热门标签）、双页单页落位修正与登录/更新安全加固。

**1.7.1 / 287** · [GitHub Release](https://github.com/roxycon-dev/Ciallo-Reader/releases/tag/v1.7.1) · [下载 APK](https://github.com/roxycon-dev/Ciallo-Reader/releases/download/v1.7.1/Ciallo-Reader-v1.7.1.apk) · [SHA-256](SHA256SUMS-v1.7.1.txt) · [发布说明](../docs/release-1.7.1-2026-12-12.md)

小说与漫画共用目录操作，支持单章下载、长按多选、保留可读章节和补下缺章。

**1.7.0 / 286** · [GitHub Release](https://github.com/roxycon-dev/Ciallo-Reader/releases/tag/v1.7.0) · [下载 APK](https://github.com/roxycon-dev/Ciallo-Reader/releases/download/v1.7.0/Ciallo-Reader-v1.7.0.apk) · [SHA-256](SHA256SUMS-v1.7.0.txt) · [发布说明](../docs/release-1.7.0-2026-12-12.md)

在线小说复用离线阅读器，新增目录搜索和筛选，优化整本下载、乱码识别与章节分页处理。

**1.6.21 / 285** · [GitHub Release](https://github.com/roxycon-dev/Ciallo-Reader/releases/tag/v1.6.21) · [下载 APK](https://github.com/roxycon-dev/Ciallo-Reader/releases/download/v1.6.21/Ciallo-Reader-v1.6.21.apk) · [SHA-256](SHA256SUMS-v1.6.21.txt) · [发布说明](../docs/release-1.6.21-2026-12-12.md)

漫画整本补缺、目录排序、长图翻页、作品编号、小说下载提速和书架封面优化。

**1.6.20.1 / 284** · [GitHub Release](https://github.com/roxycon-dev/Ciallo-Reader/releases/tag/v1.6.20.1) · [下载 APK](https://github.com/roxycon-dev/Ciallo-Reader/releases/download/v1.6.20.1/Ciallo-Reader-v1.6.20.1.apk) · [SHA-256](SHA256SUMS-v1.6.20.1.txt) · [发布说明](../docs/release-1.6.20.1-2026-12-09.md)

爱丽丝书屋登录改为 JWT Bearer 鉴权（拒收浏览器 Cookie、支持粘贴 Token 与 2 小时过期前主动续期）。

**1.6.20 / 283** · [GitHub Release](https://github.com/roxycon-dev/Ciallo-Reader/releases/tag/v1.6.20) · [下载 APK](https://github.com/roxycon-dev/Ciallo-Reader/releases/download/v1.6.20/Ciallo-Reader-v1.6.20.apk) · [SHA-256](SHA256SUMS-v1.6.20.txt) · [发布说明](../docs/release-1.6.20-2026-12-09.md)

漫画 3D 翻页缩放边缘滑翻与 14 个内置小说源下载/目录/鉴权/断点续传全面修复。

**1.6.19 / 282** · [GitHub Release](https://github.com/roxycon-dev/Ciallo-Reader/releases/tag/v1.6.19) · [下载 APK](https://github.com/roxycon-dev/Ciallo-Reader/releases/download/v1.6.19/Ciallo-Reader-v1.6.19.apk) · [SHA-256](SHA256SUMS-v1.6.19.txt) · [发布说明](../docs/release-1.6.19-2026-12-08.md)

滑动条水滴方向跟随与二维拉伸倾斜 UI 优化。

**1.6.18 / 281** · [GitHub Release](https://github.com/roxycon-dev/Ciallo-Reader/releases/tag/v1.6.18) · [下载 APK](https://github.com/roxycon-dev/Ciallo-Reader/releases/download/v1.6.18/Ciallo-Reader-v1.6.18.apk) · [SHA-256](SHA256SUMS-v1.6.18.txt) · [发布说明](../docs/release-1.6.18-2026-12-07.md)

新增速读谷、笔趣阁、顶点小说、御宅书屋四个小说书源，滑动条与面板拖拽 UI 优化，修复书架删书回弹 Bug。

**1.6.17 / 280** · [GitHub Release](https://github.com/roxycon-dev/Ciallo-Reader/releases/tag/v1.6.17) · [下载 APK](https://github.com/roxycon-dev/Ciallo-Reader/releases/download/v1.6.17/Ciallo-Reader-v1.6.17.apk) · [SHA-256](SHA256SUMS-v1.6.17.txt) · [发布说明](../docs/release-1.6.17-2026-12-07.md)

全局网络工具箱、拷贝漫画轻小说源、正文 HTML 标签残留修复。

**1.6.5 / 266** · [GitHub Release](https://github.com/roxycon-dev/Ciallo-Reader/releases/tag/v1.6.5) · [Android ARM64 APK](https://github.com/roxycon-dev/Ciallo-Reader/releases/download/v1.6.5/Ciallo-Reader-v1.6.5.apk) · [SHA-256](v1.6.5/SHA256SUMS.txt) · [发布说明](../docs/release-1.6.5-2026-11-19.md)

**1.6.1 / 260** · [GitHub Release](https://github.com/roxycon-dev/Ciallo-Reader/releases/tag/v1.6.1) · [下载 APK](https://github.com/roxycon-dev/Ciallo-Reader/releases/download/v1.6.1/Ciallo-Reader-v1.6.1.apk) · [更新说明](../docs/release-1.6.1-2026-11-10.md) · SHA-256 见 Release 附件 `SHA256SUMS-v1.6.1.txt`（构建后生成）。

平板设置按组排版，书库与发现按可用宽度组织结果，书架移除重复阅读空间；加强旋转与窗口重排。更新检测支持启动静默检查、设置手动检查及显式选择的 HTTPS 镜像，镜像需官方 SHA-256，安装包沿用官方签名校验。

**1.6.0 / 259** · [GitHub Release](https://github.com/roxycon-dev/Ciallo-Reader/releases/tag/v1.6.0) · [下载 APK](https://github.com/roxycon-dev/Ciallo-Reader/releases/download/v1.6.0/Ciallo-Reader-v1.6.0.apk) · [更新说明](../docs/release-1.6.0-2026-11-10.md) · [SHA-256](SHA256SUMS-v1.6.0.txt)。UI 与交互重构、全应用宽屏导航与分栏布局、漫画图片预加载数量自定义。

**1.5.14 / 256**：[GitHub Release](https://github.com/roxycon-dev/Ciallo-Reader/releases/tag/v1.5.14) · [更新说明](../docs/release-1.5.14-2026-11-05.md)。下载入口状态纠正、数量徽标完整显示；统一高频状态图标、加载和按压反馈。

**1.5.13 / 255**：[GitHub Release](https://github.com/roxycon-dev/Ciallo-Reader/releases/tag/v1.5.13) · [下载 APK](https://github.com/roxycon-dev/Ciallo-Reader/releases/download/v1.5.13/Ciallo-Reader-v1.5.13.apk) · [发布说明](../docs/release-1.5.13-2026-11-05.md)。

保留抽纸外观，修复低帧率计时拖尾，背景模糊与压暗同步渐变关闭。

**1.5.12 / 254**：[GitHub Release](https://github.com/roxycon-dev/Ciallo-Reader/releases/tag/v1.5.12) · [下载 APK](https://github.com/roxycon-dev/Ciallo-Reader/releases/download/v1.5.12/Ciallo-Reader-v1.5.12.apk) · [发布说明](../docs/release-1.5.12-2026-11-05.md)。

统一下载中心和持久进度；记录逐次确认删除、保留书架文件；EPUB 分批入库及临时文件清理。沿用 1.5.6 起的固定签名，版本编号递增。具体测试与书源范围见发行说明。

本地 APK 不纳入 Git，正式包与校验文件上传 GitHub Release。

**1.5.10 / 252**：[GitHub Release](https://github.com/roxycon-dev/Ciallo-Reader/releases/tag/v1.5.10) · [下载 APK](https://github.com/roxycon-dev/Ciallo-Reader/releases/download/v1.5.10/Ciallo-Reader-v1.5.10.apk) · [SHA256SUMS](https://github.com/roxycon-dev/Ciallo-Reader/releases/download/v1.5.10/SHA256SUMS.txt) · [发布说明](../docs/release-1.5.10-2026-10-29.md)。

公开小说下载持久保存已完成章节和插图，修复网络切换后的从头下载；后台恢复及手动暂停保留断点。21 项相关回归通过，沿用当前固定签名，可覆盖 1.5.6–1.5.9。真机切换网络与源站速度未实测。

**1.5.9 / 251**：[GitHub Release](https://github.com/roxycon-dev/Ciallo-Reader/releases/tag/v1.5.9) · [下载 APK](https://github.com/roxycon-dev/Ciallo-Reader/releases/download/v1.5.9/Ciallo-Reader-v1.5.9.apk) · [SHA256SUMS](https://github.com/roxycon-dev/Ciallo-Reader/releases/download/v1.5.9/SHA256SUMS.txt) · [发布说明](../docs/release-1.5.9-2026-10-28.md)。

修复哔哩与 19 漫画连接、整章下载中断，补齐共享图片 HTTP 凭据保护。两个报告源共 73 页主机下载与离线解码通过。固定签名；系统报毒是否消除尚未确认，未运行模拟器或新查杀测试。

**1.5.8 / 250**：[GitHub Release](https://github.com/roxycon-dev/Ciallo-Reader/releases/tag/v1.5.8) · [下载 APK](https://github.com/roxycon-dev/Ciallo-Reader/releases/download/v1.5.8/Ciallo-Reader-v1.5.8.apk) · [SHA256SUMS](https://github.com/roxycon-dev/Ciallo-Reader/releases/download/v1.5.8/SHA256SUMS.txt) · [发布说明](../docs/release-1.5.8-2026-10-27.md)。

修复紳士漫畫、19 漫画、爱漫画的搜索与图片线路。三个源的 91 页完成全新整章下载和离线解码。沿用 1.5.6 起的新签名。需要账号或网站验证的源保留原提示，未计作本轮通过。

**1.5.7 / 249**：[GitHub Release](https://github.com/roxycon-dev/Ciallo-Reader/releases/tag/v1.5.7) · [下载 APK](https://github.com/roxycon-dev/Ciallo-Reader/releases/download/v1.5.7/Ciallo-Reader-v1.5.7.apk) · [SHA256SUMS](https://github.com/roxycon-dev/Ciallo-Reader/releases/download/v1.5.7/SHA256SUMS.txt) · [发布说明](../docs/release-1.5.7-2026-10-26.md)。

旧系统主页渲染兼容与启动诊断导出改进。现有权限及互传、下载、朗读功能保留；沿用 1.5.6 新固定签名，可覆盖 1.5.6。旧签名版本仍需先备份再迁移。未在 HarmonyOS 3.0 原机确认根治，未进行本版查杀复测。

**1.4.8 / 231**：[GitHub Release](https://github.com/roxycon-dev/Ciallo-Reader/releases/tag/v1.4.8) · [下载 APK](https://github.com/roxycon-dev/Ciallo-Reader/releases/download/v1.4.8/Ciallo-Reader-v1.4.8.apk) · [SHA256SUMS](https://github.com/roxycon-dev/Ciallo-Reader/releases/download/v1.4.8/SHA256SUMS.txt) · [发布说明](../docs/release-1.4.8-2026-10-19.md)。

新增全本小说网、话本小说、SF轻小说，已验证样书的搜索、整本下载、入库和实际阅读。两个旧源改名为 Novelia、Wenku8 Library，增加下载完整性检查；包含收藏封面和漫画回数识别修复。[中文小说免登录源验收](../docs/novel-guest-sources-verification-2026-10-19.md)。

Android 7.0+，arm64-v8a，沿用固定发布签名。APK 为 29,119,208 字节，SHA-256：`0edc7b129db64c4b60f8fae0cc2732a642a47f2a2de04c1201c0faf460cf0fd7`。仓库中的校验副本为 `SHA256SUMS-v1.4.8.txt`。

上个版本：[1.4.7 / 230](https://github.com/roxycon-dev/Ciallo-Reader/releases/tag/v1.4.7) · [发布验证](../docs/release-1.4.7-2026-10-18.md)。
