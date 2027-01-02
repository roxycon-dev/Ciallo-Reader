<div align="center">

<img src="./app/src/main/res/mipmap-xxxhdpi/ic_launcher_round.webp" width="96" alt="Ciallo Reader 图标">

# Ciallo Reader

Android 小说、漫画与电子书阅读器。在线找书，离线续读，也能整理自己的藏书。

**[下载 APK](https://github.com/roxycon-dev/Ciallo-Reader/releases/latest)** · [产品主页](https://roxycon-dev.github.io/Ciallo-Reader/) · [English](README_EN.md)

Android 7.0+ · ARM64 · [更新记录](CHANGELOG.md)

</div>

## QQ 反馈群

**群号 `1131953681`** · 遇到 Bug 或有功能建议，欢迎进群反馈。

<a href="docs/readme-media/qq-feedback.jpg"><img src="docs/readme-media/qq-feedback.jpg" width="220" alt="Ciallo Reader QQ 反馈群二维码，群号 1131953681"></a>

[2.0.8.5 紧急修复（341）](docs/release-2.0.8.5-2027-01-02.md) · 修复 2.0.8.4 启动闪退。请直接下载 APK 覆盖安装，不要卸载或清除数据。

[2.0.8.4 更新说明（340）](docs/release-2.0.8.4-2027-01-02.md) · 长按书架中的 TXT，点「更多 → 重新识别目录」可保留进度、书签和划线重新分章。改善 AVIF 漫画和 Android 7 兼容性。

[2.0.8.3 更新说明（339）](docs/release-2.0.8.3-2027-01-01.md) · 优化存储与迁移界面，小说和漫画均可打开文件夹，新增书籍重命名。

[2.0.8.2 更新说明（338）](docs/release-2.0.8.2-2027-01-01.md) · 阅读器跟随系统深浅色，自定义小说与漫画目录、批量迁移、打开漫画文件夹，改进发现页聚合加载。

[2.0.8.1 更新说明（337）](docs/release-2.0.8.1-2026-12-31.md)：修复备份/恢复与导入后重进丢书、书架白屏卡死；新增有界并行批量导入流水线大幅提速并消除卡顿；修复番茄书评接口（配套书源 `2026.12.31.04` / `fanqie 3.0.4`）；为「划线」页签新增本章与跨章一键「定位」按钮。

[2.0.8 更新说明（336）](docs/release-2.0.8-2026-12-31.md)：修复书源同步被镜像缓存卡在旧版本（防缓存参数、低 TTL 镜像优先、同版本并发探测新版本）；修复番茄无章评章节返回 `comments: null` 报错（配套书源仓库 `2026.12.31.03` / `fanqie 3.0.3`）。

[2.0.7 更新说明（335）](docs/release-2.0.7-2026-12-31.md)：修复番茄小说（公开聚合）评论接口并补齐章评；修复本句与本段评论重复；强化微信读书热门划线跨段/跨子章节定位与分区展示；重构「切换评论源」弹窗；修复漫评重复源栏与繁体搜索回退。

[2.0.6 更新说明（334）](docs/release-2.0.6-2026-12-31.md)：修复 JM、E-Hentai 与 PicACG 漫画封面不显示；重构独立单源漫画评论面板（移除聚合）；全面升级小说评论书籍匹配引擎与跨源搜索弹窗。

[2.0.2 更新说明（329）](docs/release-2.0.2-2026-12-30.md)：全新小说与漫画评论体验。支持纯绘制热力划线、五级段尾气泡、划线定位与分项预览。完善阅文登录、评论锚定、来源容灾与实网探针。

[2.0.1 更新说明（328）](docs/release-2.0.1-2026-12-30.md)：修复关闭 VPN 后所有小说源与漫画源连接失败的问题（动态代理/DNS/认证策略、VPN 与网络切换自动清理连接池并重建 Cronet、阻止残留系统代理泄漏、失效系统代理自动直连回退与 QUIC 解锁、AliDNS `/resolve` 端点修正及 DoH 失败回退系统 DNS）。

[2.0.0 更新说明（327）](docs/release-2.0.0-2026-12-29.md)：新增电子书音量键翻页（适配全部翻页/滚动/纵排模式，听书播放时自动恢复调音量）；新增小说与漫画多源评论系统（段评气泡、热门划线、章评、书评、快捷切源与官网登录）；听书重构为句级同步与左下角小唱片迷你条；强化外部文件「打开方式」与系统分享导入。

[1.10.4 更新说明（325）](docs/release-1.10.4-2026-12-26.md)：重构漫画章节过渡与完结反馈页，视觉重心移至偏中上、移除多余卡片与按钮（保留轻巧 Roxy 陪伴），点击与滑动完全沿用用户个人翻页与触控分区设置。

[1.10.3 更新说明（324）](docs/release-1.10.3-2026-12-26.md)：修复本地 Venera JS 源大尺寸 AVIF 显示失败（#23），修复听书清后台进度丢失并新增句级常驻高亮与断点续听，漫画全部阅读模式新增 Roxy 章节过渡/跳章提醒/完结反馈页（带设置开关），修复 Pixiv 收藏不显示成年人作品并新增已关注画师列表。

[1.10.2 更新说明（323）](docs/release-1.10.2-2026-12-25.md)：修复 E-Hentai 在线阅读器无法打开（>20 页画廊 `nw=session` 302 回跳与 H@H `nl` 重试）、MYCOMIC 直连 QUIC 逐跳头冲突与章节解析、哔哩漫画误判登录/桌面端拦截与验证后搜索失效（书源仓库 `2026.12.25.02` / rev 25）。

[1.10.1 更新说明（322）](docs/release-1.10.1-2026-12-25.md)：修复 E-Hentai 书源、发现页单书源封面缺失、左侧按钮偶发不可点与下拉刷新失效、后台/熄屏下载与更新中断，书源仓库版本号改用 `日期.序号`（如 `2026.12.25.01`）。

[1.10.0 更新说明（321）](docs/release-1.10.0-2026-12-24.md)：修复小说翻页跳闪与单帧错帧（#21、#22）；新增 WebDAV 云同步与云端完整备份、首次启动书源同步横幅；所有书源统一改为远端仓库拉取（不再内置）；增强无 VPN 漫画直连路由与封面预解析加载；全站统一 PaperCrystal 视觉与 Pixiv 页面升级。

[1.9.15 更新说明（320）](docs/release-1.9.15-2026-12-23.md)：爱丽丝书屋线路改为资源仓库热更新并自动从 alicesw.net 发布页发现新地址；新增节点管理，可检测、切换线路及添加自定义地址。

[1.9.14.2 更新说明（319）](CHANGELOG.md)：聚合搜索不再混入突兀的 Pixiv 画师卡片；Pixiv 详情页底栏重构为图标 + 短标签（区分「存相册」与「下书架」）并补齐加入书架下载提示；修复相关作品封面显示为占位文字。

[1.9.14.1 更新说明（318）](docs/release-1.9.14.1-2026-12-20.md)：将 Pixiv 同款 Cloudflare QUIC/HTTP3 直连移植至 PicACG、E-Hentai、nhentai、漫小肆、comick、H-Comic、19漫画、MYCOMIC 与扑飞（`v6/direct-routes.json` rev 2 / manifest rev 19），修复 `js_comick` 1.3.2 短词与网页误判；全面重做 Pixiv 全套 UI、交互与弹簧动效。

[1.9.14 更新说明（317）](docs/release-1.9.14-2026-12-20.md)：通用直连路由层与热更新路由表（`v6/direct-routes.json` / manifest rev18）；Pixiv 专属瀑布流看图体验升级（关注、公开/私密多标签收藏、画师收藏与相关画师、相关作品、评论、Ugoira 归档与免代理原图保存）。

[1.9.13.2 更新说明（316）](docs/release-1.9.13.2-2026-12-20.md)：修复拷贝轻小说有目录但正文为空、无法在线阅读与下载；Pixiv 直连改用 Cronet QUIC/HTTP3。

[1.9.13.1 更新说明（315）](docs/release-1.9.13.1-2026-12-20.md)：番茄书源改为可热更新 JS 书源，正文走签名通道无乱码、支持整本下载；Pixiv 免代理直连；修复书源列表末尾开关与拷贝轻小说插图 EPUB。

[1.9.13 更新说明（314）](docs/release-1.9.13-2026-12-19.md)：新增 Pixiv 原生书源（画师/作品 ID、推荐与榜单、关注画师更新、热门标签），修正双页单页落位，加固登录与更新校验。

[1.9.11.1 热修说明（306）](docs/release-1.9.11.1-2026-12-19.md)：修复书源仓库「校验未通过」，优化国内同步线路。

[1.9.11 更新说明（305）](docs/release-1.9.11-2026-12-19.md)：统一 v6 外置书源仓库、修复爱丽丝书屋下载、新增小说章节字数与 MOBI/KF8 流式导入修复。

[1.7.9.3 更新说明（302）](docs/release-1.7.9.3-2026-12-17.md)：修复分类误删与拖拽瞬移。

[1.7.9.2 更新说明（301）](docs/release-1.7.9.2-2026-12-17.md)：作品手排、手机收藏管理、从当前分类移除。

[1.7.9.1 热修说明（300）](docs/release-1.7.9.1-2026-12-17.md)：分类管理、行内编辑与拖拽排序。

[1.7.9 更新说明（299）](docs/release-1.7.9-2026-12-17.md)：独立多分类、旧数据迁移与漫画源修复。

[1.7.8.1 热修说明（298）](docs/release-1.7.8.1-2026-12-17.md)：修复发现布局、跨段选字与逐页书签。

[1.7.8 更新说明（297）](docs/release-1.7.8-2026-12-17.md)：小说排版、纸张护眼与 3D 精装书架。

[1.7.7.1 热修说明（296）](docs/release-1.7.7.1-2026-12-16.md)：封面预览动效、裁剪返回和收藏选图。

[1.7.7 更新说明（295）](docs/release-1.7.7-2026-12-16.md)：书架与收藏支持自定义封面、双态预览、备份迁移。

[1.7.6 更新说明（294）](docs/release-1.7.6-2026-12-16.md)：修复 ECDICT 等超过 100 万条的 StarDict 词典导入失败。

[1.7.5 更新说明（293）](docs/release-1.7.5-2026-12-16.md)：修复书库聚合搜索卡片与离线词典导入，并带来平板细节和渲染优化。

[1.7.4 更新说明（292）](docs/release-1.7.4-2026-12-15.md)：平板与折叠屏适配、漫画源与离线阅读修复、纯净模式启动修正。

[1.7.3.1 热修说明（291）](docs/release-1.7.3.1-2026-12-14.md)

[1.7.3 更新说明（290）](docs/release-1.7.3-2026-12-14.md)

[1.7.2 更新说明（288）](docs/release-1.7.2-2026-12-14.md)：小说长按选段、缩页分流，选段支持独立开关和时长设置。

[1.7.1 更新说明（287）](docs/release-1.7.1-2026-12-12.md) · 小说在线目录支持单章下载、长按多选和整本补缺。个别章节有问题时，先保存其余可读章节。

[找书与书架](#找书与书架) · [小说与电子书](#小说与电子书) · [听书查词与批注](#听书查词与批注) · [漫画](#漫画) · [统计与个性化](#统计与个性化) · [内置书源](#内置书源) · [备份与互传](#备份与设备互传) · [安装与上手](#安装与上手)

## 找书与书架

<table>
<tr>
<td width="33%" align="center"><img src="docs/readme-media/discover.png" width="220" alt="发现页的漫画推荐"><br><sub>发现页的漫画推荐</sub></td>
<td width="33%" align="center"><img src="docs/readme-media/search.png" width="220" alt="多书源搜索结果"><br><sub>多书源搜索结果</sub></td>
<td width="33%" align="center"><img src="docs/readme-media/detail.png" width="220" alt="作品详情与继续阅读"><br><sub>作品详情与继续阅读</sub></td>
</tr>
<tr>
<td width="33%" align="center"><img src="docs/readme-media/downloads.png" width="220" alt="下载中心的已完成任务"><br><sub>下载中心的已完成任务</sub></td>
<td width="33%" align="center"><img src="docs/readme-media/shelf.png" width="220" alt="书架网格与本地藏书"><br><sub>书架网格与本地藏书</sub></td>
<td width="33%" align="center"><img src="docs/readme-media/shelf-motion.gif" width="220" alt="拖动浏览 3D 书架"><br><sub>拖动浏览 3D 书架</sub></td>
</tr>
</table>

- **搜索与发现**　书库支持小说、漫画和聚合搜索，可从历史搜索重试。用中文、日文或英文关键词搜索别名，按书源筛选。小说和漫画均可从来源提供的推荐、更新、榜单或原站分类进入。
- **收藏与进度**　收藏在线作品、切换可用书源、从最近位置续读。书架支持分类、检索、排序、列表和 3D 展示，以及开合书动效。可批量导入、整理书籍、标记读完，下载的作品也可归入自定义分类。
- **下载与离线**　按来源下载整本小说或选择漫画章节、卷。下载中心显示进度并提供暂停、恢复和重试。下载的漫画章节在书架按作品归并，点开作品可按章号选章离线读。长按任务可多选或全选清理下载记录，已入库的文件仍可从书架管理。

## 小说与电子书

<table>
<tr>
<td width="25%" align="center"><img src="docs/readme-media/novel-layout.png" width="172" alt="小说字体与排版设置"><br><sub>小说字体与排版设置</sub></td>
<td width="25%" align="center"><img src="docs/readme-media/novel-toc.png" width="172" alt="小说目录与章节搜索"><br><sub>小说目录与章节搜索</sub></td>
<td width="25%" align="center"><img src="docs/readme-media/page-turns.gif" width="172" alt="小说仿真翻页"><br><sub>小说仿真翻页</sub></td>
<td width="25%" align="center"><img src="docs/readme-media/vertical.png" width="172" alt="EPUB 竖排正文"><br><sub>EPUB 竖排正文</sub></td>
</tr>
</table>

- **在线读小说**　进入「查看在线目录」，可按章名、卷名或序号搜索，也能筛选未读章节和书签。长按章节可以标记已读或未读。点击章节即可阅读，正文按需加载，支持在当前章或已加载章节中查找文字。
- **按章下载**　在「查看在线目录」中，点章节右侧按钮下载单章，长按可多选。筛选「未下载」查看缺章，点「整本下载」补齐。新章节按目录顺序合并到书架原书。此功能适用于支持分章下载的小说源。
- **还原书内排版**　标题、粗体、斜体、下划线、删除线和上下标等常见样式按格式保留。EPUB 还会读取书内链接的 CSS，以及封面、目录、插图与书籍排版方向。Markdown 和 HTML 以排版后的正文显示。
- **横排与竖排**　按书设置随原书、横排或竖排。竖排保留左右列方向、插图和阅读进度。
- **自定义阅读**　可调字体、字号、字距、行距、边距、亮度和阅读主题。提供仿真卷页、覆盖、平移、渐变、上下滚动等翻页方式。触控分区按阅读模式保存，支持设置点按和滑动动作，并在保存前试读。还支持休息提醒、目录、书签、章内或整书搜索。

- **长按正文选段**：在「设置 → 阅读与交互」或阅读页的「阅读排版」中独立开启或关闭，长按时长可跟随系统，也可设置为 250–2000 毫秒。开启时长按文字只触发选段；长按非文字区域仍可打开缩页预览。关闭选段不影响缩页预览。

| 可导入格式 | 阅读方式 |
| --- | --- |
| TXT | 自动识别 UTF-8、GBK、Big5、Shift-JIS、EUC-KR 等常见编码与章节 |
| EPUB | 图文、目录、常见 CSS 与横竖排 |
| MOBI、AZW、AZW3、PRC | 导入可读的 Kindle/PDB/KF8 正文与支持的样式 |
| DOCX、FB2 | 渲染文字格式并识别章节 |
| Markdown、HTML、XHTML | 将标记渲染为可读正文 |
| DOC、RTF、ODT、FODT | 提取未加密的 Word 97–2003、富文本和 OpenDocument 正文，不保留原排版 |
| UMD、PDB | 文字版 UMD 和 PalmDOC 小说，支持未压缩与 PalmDOC 压缩记录 |
| ZIP、GZ | 单层解包后导入单本小说。多份 TXT、Markdown 或 HTML 的 ZIP 按文件名自然顺序合为一本，独立电子书合集需先解压 |
| CBZ、ZIP | 按顺序阅读压缩包中的漫画图像 |
| PDF | 按原页显示 |

## 听书查词与批注

<table>
<tr>
<td width="25%" align="center"><img src="docs/readme-media/listening.png" width="172" alt="听书播放器"><br><sub>听书播放器</sub></td>
<td width="25%" align="center"><img src="docs/readme-media/speech-settings.png" width="172" alt="听书播放设置"><br><sub>听书播放设置</sub></td>
<td width="25%" align="center"><img src="docs/readme-media/dictionary.png" width="172" alt="选词直达词典"><br><sub>选词直达词典</sub></td>
<td width="25%" align="center"><img src="docs/readme-media/selection.png" width="172" alt="正文选段与阅读时刻"><br><sub>正文选段与阅读时刻</sub></td>
</tr>
</table>

- **听书**　从当前阅读位置或指定段落起播，支持 Android 系统语音、Edge 在线音色和自定义语音接口，选择音色时可搜索并滚动浏览全部音色。可调整语速、音调、段落间隔和睡眠定时，也可跟随朗读高亮，续听上次位置或切换章节。播放期间会提前准备下一段语音。
- **后台播放**　Edge 和自定义语音支持按 15 秒快退或快进。离开阅读页后可继续听，通过通知和锁屏控制播放，听完本章后续播下一章。
- **词典**　长按正文可直接查选中的词，也可在词典面板输入。支持 StarDict ZIP 或同名文件组、未压缩或 zlib 的 MDX v1/v2、带可读词条的 MOBI/PRC，以及浏览器在线查询。导入后的词典可离线使用，支持启停与管理。
- **批注与分享**　选段后可调整范围、复制、加高亮或下划线、写笔记，也可生成带书名与章名的「阅读时刻」PNG，保存或分享。

## 漫画

<table>
<tr>
<td width="25%" align="center"><img src="docs/readme-media/comic-modes.png" width="172" alt="漫画阅读模式与磁吸设置"><br><sub>漫画阅读模式与磁吸设置</sub></td>
<td width="25%" align="center"><img src="docs/readme-media/comic-motion.gif" width="172" alt="横向拖动与磁吸停靠"><br><sub>横向拖动与磁吸停靠</sub></td>
<td width="25%" align="center"><img src="docs/readme-media/translation-before.png" width="172" alt="漫画原文"><br><sub>漫画原文</sub></td>
<td width="25%" align="center"><img src="docs/readme-media/translation-after.png" width="172" alt="气泡内的中文译文"><br><sub>气泡内的中文译文</sub></td>
</tr>
</table>

<p align="center"><img src="docs/readme-media/landscape.png" width="570" alt="漫画横屏双页"><br><sub>漫画横屏双页</sub></p>

- 单页、双页、条漫和无缝滚动，支持左到右、右到左或纵向阅读、磁吸停靠、双击缩放、自动／手动裁边、跨页拆分、自动翻页、背景和预加载数量。
- 内置锐化、线条增强与轻量超分。可手动调亮度、对比度、饱和度、色相、伽马、阴影或设为黑白。JaNai 极速可直接使用，MangaJaNai 完整版首次下载约 76 MB 模型后可离线增强。
- 在设备上检测气泡并识别文本。开启「整页自动翻译」即可使用免 Key 在线翻译，支持日文、英文和韩文转简体中文。可选用自定义 AI 接口。支持原图切换和翻译缓存管理。
- 可保存阅读预设或按作品单独设置。触控分区可拖动四边或四角缩放，用「全屏调整」编辑阅读区边缘。无缝滚动中显示状态栏时，设为「跟随阅读模式」的区域仍可正常滑动。
- 支持平移、渐变和仿真翻页，以及音量键翻页、进度缩略图和沉浸模式。双页可单放封面并校正对齐，条漫可调页间距和自动滚动速度。

## 统计与个性化

<table>
<tr>
<td width="25%" align="center"><img src="docs/readme-media/statistics-calendar.png" width="172" alt="阅读日历"><br><sub>阅读日历</sub></td>
<td width="25%" align="center"><img src="docs/readme-media/statistics-trend.png" width="172" alt="阅读趋势"><br><sub>阅读趋势</sub></td>
<td width="25%" align="center"><img src="docs/readme-media/chapter-ratings.png" width="172" alt="章节评分与神回榜"><br><sub>章节评分与神回榜</sub></td>
<td width="25%" align="center"><img src="docs/readme-media/appearance.png" width="172" alt="主题与强调色"><br><sub>主题与强调色</sub></td>
</tr>
</table>

- 查看总阅读时长、连续阅读天数、阅读历史、日历和趋势。喜欢的章节可打分、收藏在神回榜，并切换榜单样式。
- 可自定义强调色、深浅主题、应用背景、开屏海报、渲染画质、触感、中英文界面和方向锁定。
- 支持手机、平板与横屏布局。可开启极简画质或减少动态效果。
- 设置里的网络工具箱可统一配置代理模式、DoH 与 IPv4 优先，并为常见网络报错提供处理建议。
- 隐私模式可为指定书架分类和「我喜欢的」加 PIN 保护。移除书架分类保护时须输入当前 PIN，临时解锁该分类不能代替验证。设置可查看并清理缓存、配置护眼和时长提醒，以及管理数据。密码箱（设置 → 数据管理）用系统密钥加密保存需要登录的书源账号：登录时自动填入，升级 App 不丢，但不会随备份迁移。

## 内置书源

<img src="docs/readme-media/source-management.png" width="220" alt="书源管理界面">

### 电子书与小说

| 内置书源 | 在应用中可以做什么 |
| --- | --- |
| **Z-Library** | 跨语言电子书检索、查看详情与可用文件格式、账号登录、多节点选择与测速。下载按账号和来源规则提供。登录失败会说明是密码错误、站点验证还是网络问题，并可在应用内用站点网页完成登录。 |
| **爱丽丝书屋** | 国内多线路自动切换，搜索并下载整本 EPUB。2026-11 站点改版后按新接口直连，发现页提供热度榜、收藏榜、最近更新与分类目录。 |
| **番茄小说（公开聚合）** | 查公开作品、识别书籍 ID 或官网链接、查看目录、在线读可用章节，逐章打包 EPUB。 |
| **Novelia** | 查轻小说及译作、查看长篇目录、在线阅读与整本下载。发现支持该源提供的公开日榜。 |
| **Wenku8 Library** | 查轻小说、完整目录元数据与整本 EPUB，发现可按公开热度和更新日期浏览。 |
| **爱下电子书** | 搜书、浏览分类和更新，下载来源提供的整本电子书，已验证样本为 TXT。 |
| **全本小说网** | 搜索、查看目录并整本下载为 EPUB，适合读完本或公开网文。 |
| **话本小说** | 查网文、同人作品并下载整本 EPUB，已验证样本的正文插图会随书保存。 |
| **SF轻小说** | 搜索轻小说，浏览分类与可用榜单，下载可完整获取的作品为 EPUB。 |
| **书阁** | 搜索、目录、在线正文和逐章打包 EPUB。打包时核对目录与章节完整性。 |
| **拷贝漫画·轻小说** | 与拷贝漫画共用 API，搜索轻小说、分卷目录、在线正文与插图，整本下载 EPUB。 |
| **速读谷** | 搜索网文作品、查看目录、在线文字阅读及断点续传整本打包 EPUB。 |
| **笔趣阁** | 搜索网文作品、查看详情与章节目录、在线阅读及整本下载 EPUB。 |
| **顶点小说** | 按书名或作者检索网文、浏览目录、在线阅读与整本 EPUB 下载。 |
| **御宅书屋** | 搜索小说、查看目录元数据、在线文字阅读及整本 EPUB 下载。 |

### 漫画

| 内置书源 | 在应用中可以做什么 |
| --- | --- |
| **Pixiv** | 插画与漫画搜索、热门标签与作品标签点按搜索、插画/漫画推荐与日/周/月/原创/新人等榜单、关注画师更新；支持官方网页登录与 Token 粘贴，按原图清晰度在线阅读与下载。 |
| **MangaDex 漫画** | 多语言标题与别名搜索、原站题材、章节语言、在线阅读和章节下载。 |
| **19漫画** | 中文作品搜索、连载更新、作品详情、目录、在线阅读与下载。 |
| **嬉皮漫画** | 搜索、更新、分类和章节下载。保留源站的章节名、特典与小数话数。 |
| **嗶哩漫畫** | 搜索、分类、近期更新、目录、在线阅读和可用章节下载。 |
| **爱漫画** | 查书、查看分页章节目录，使用可用 HTTPS 阅读线路阅读及下载。 |
| **扑飞漫画** | 搜索与分类浏览，加载目录、在线读图并下载可用章节。 |
| **vomic漫画** | 搜索、目录和登录后的阅读。需要账号的操作在应用内提示。 |

### 书源管理与扩展

- 在「设置 → 书源管理」启用、关闭或验证来源。支持默认顺序、按加载速度排序和自定义顺序。书库的聚合搜索可以同时用多个源，作品有多个可用来源时可切换来源。
- 在「管理书源 → 导入书源」可批量选择 **Venera 兼容 `.js` 文件**，预览名称和版本，再选择安装或替换。本地漫画源可独立启停和删除。也可同步漫画源仓库，或导入支持 CSS、JSONPath 与发现规则的 **Legado JSON** 小说源。
- 发现页为小说与漫画分别记忆来源和筛选。启用的本地书源可展示脚本或规则提供的推荐、分类和榜单。支持单源／聚合、列表／双列／大图、分类多选，以及查看各来源参与和出错状态。
- 在线作品由第三方提供。搜索、在线阅读、可下载章节、账号要求和地区可用性以各来源当前状态为准。[小说源验证记录](docs/source-repair-2026-10-20.md) · [整本 EPUB 验收](docs/novel-guest-sources-verification-2026-10-19.md) · [漫画源验证记录](docs/latest-comic-source-verification-2026-10-18.md)

## 备份与设备互传

<table>
<tr>
<td width="33%" align="center"><img src="docs/readme-media/backup-preview.png" width="220" alt="本地备份恢复预览"><br><sub>本地备份恢复预览</sub></td>
<td width="33%" align="center"><img src="docs/readme-media/device-transfer.png" width="220" alt="设备互传完成"><br><sub>设备互传完成</sub></td>
</tr>
</table>

- **便携备份**　按类别选择书籍、进度、收藏、标注、历史、设置和书源等，导出为 `.ciallo` 文件。导入时可查看预览，选择合并或整机迁移，支持最近一次迁移撤销。可启用自动备份，空书架时按提示恢复。
- **设备互传**　支持同 Wi-Fi、热点与附近 Wi-Fi Direct，核对校验码后开始加密传输。可查看进度、取消或续传。详见 [设备互传与备份](docs/device-transfer.md)。
- **导入规则**　支持旧版 ZIP。默认合并保留本机设置和同标识书源，阅读进度取较新的记录。受保护内容需用 PIN 解锁后选入，账号、Cookie、密钥、密码箱与隐私 PIN 需在新设备上重新配置。

## 安装与上手

1. 在 [GitHub Releases](https://github.com/roxycon-dev/Ciallo-Reader/releases/latest) 下载 ARM64 APK，按系统提示安装。同一版本提供 `SHA256SUMS.txt` 校验文件。
2. 打开「书架 → 导入新书」选择本地文件，或从「书库」选择小说、漫画或聚合搜索。可到「设置 → 书源管理」启用需要的来源。
3. 在小说阅读页点按正文呼出工具栏。点耳机开始听书，长按正文可选段、查词、批注和导出阅读时刻。
4. 应用启动后可自动检查更新，也可到「设置 → 关于 → 检查更新」。同一个面板可选择 GitHub 或国内镜像下载。镜像使用官方校验文件校验 APK，安装仍需按 Android 提示确认。

## 开发、反馈与许可

使用 Kotlin、Jetpack Compose、Material 3、Room 和 WorkManager。需要 JDK 17+、Android SDK 35、Build Tools 36.1.0、NDK 29.0.14206865 和 CMake 3.22.1。运行 `./gradlew :app:assembleDebug` 构建调试版。Windows 使用 `gradlew.bat :app:assembleDebug`。正式构建见 [发布签名](docs/app-signing.md)。

欢迎报告问题和补充复现步骤。感谢所有参与反馈的读者、贡献者，以及分享阅读界面与交互参考的 Wenku8 Flutter 作者和贡献者；Pixiv 书源的登录流程与发现、关注、标签设计参考了 [pixez-flutter](https://github.com/Notsfsssf/pixez-flutter)，感谢其作者与贡献者。[GitHub Issues](https://github.com/roxycon-dev/Ciallo-Reader/issues) · [贡献者](https://github.com/roxycon-dev/Ciallo-Reader/graphs/contributors) · [Wenku8 Flutter](https://github.com/mikufoxxx/Wenku8_Flutter) · [pixez-flutter](https://github.com/Notsfsssf/pixez-flutter)

原创源代码采用 MIT。第三方内容和组件依各自许可使用。漫画翻译示意图取自 David Revoy 的《Pepper&Carrot》第 1 话第 2 页。[MIT 许可](LICENSE) · [第三方许可](docs/vendor-licenses/README.md) · [漫画原作](https://www.peppercarrot.com/en/webcomic/ep01_Potion-of-Flight.html) · [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/)

## Star History

<a href="https://www.star-history.com/#roxycon-dev/Ciallo-Reader&amp;Date">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="https://api.star-history.com/svg?repos=roxycon-dev/Ciallo-Reader&amp;type=Date&amp;theme=dark">
    <img src="https://api.star-history.com/svg?repos=roxycon-dev/Ciallo-Reader&amp;type=Date" alt="Ciallo-Reader 的 GitHub Star 数量变化" width="800">
  </picture>
</a>

## 官方书源仓库与同步

官方目录和可同步的书源规则维护在 [Ciallo-Reader-Sources](https://github.com/roxycon-dev/Ciallo-Reader-Sources)。从 1.9.10 起，可在设置里关闭「启动时自动同步书源」，也可在书源管理里点击「立即同步」。同步失败或离线不会清空已可用的书源。详见[书源同步说明](docs/SOURCE_CATALOG_GUIDE.md)。
