# Ciallo Reader 2.0.6（334）更新说明 · 2026-12-31

配套官方书源仓库版本：`2026.12.31.01`（manifest rev `30`，`direct-routes.json` rev `6`）。

## 主要更新

### 1. 修复 JM、E-Hentai、PicACG 漫画封面不显示
- **PicACG（`js_picacg` 1.0.7）**：实测封面地址 `storage-b.picacomic.com/static/tobeimg/...` 会 HTTP 301 重定向至 `img.picacomic.com`，此前直连路由表缺失该域名导致无 VPN 时解析异常。已在 `DirectRouteRegistry` 与 `v6/direct-routes.json` 补充 `img.picacomic.com` 及 `*.picacomic.com` QUIC 路由，并在脚本新增 `buildThumbUrl` 规范化封面与头像 URL 拼接。
- **JM 禁漫天堂（`js_jm` 1.4.1）**：动态分流接口 `/setting?app_img_shunt=1..4` 会切换至 `cdn-msp12.jmdanjonproxy.xyz`、`cdn-msp.jmapiproxy3.cc` 等分流域名，已全面补齐直连路由表，并在 `GenericCoverLoader` 为失败的 `/media/albums/...` 封面提供单次规范主机回退（跨域名回退时自动剥离凭据头）；同步移除 `getImgHeaders()` 中的逐跳/压缩协商头。
- **E-Hentai（`js_ehentai` 1.2.3）**：缩略图主机 `ehgt.org` 为非 Cloudflare 节点，直连明文 SNI 会被重置。新增 `ehgt` DNS 兜底路由及严格证书校验的 `EhentaiThumbnailTls` 无 SNI 缩略图直连通道（保留系统 CA 与 `HostnameVerifier` 严校验）；收藏页 `FavoriteCover` 升级为调用 `resolveCoverRequest` 以保留域名改写（并在委托类返回空头时兼容回退 `getCoverHeaders`）；脚本补齐 Extended 模式 `data-src` 懒加载回退、详情页 `s.exhentai.org -> ehgt.org` 归一化并修复评分样式缺失时的潜在死循环。
- **通用封面加载**：`GenericCoverLoader` 与 `JsComicSource` 统一剥离逐跳/受限请求头，详情页预解析封面 URL 与请求头。

### 2. 漫画评论重构为独立单源面板（不再聚合书源）
- 新增独立单源面板 `ComicCommentsSheet`，`ComicReaderCommentHost` 不再复用小说评论抽屉或聚合逻辑；`NovelCommentRepository.loadChapterSummary(..., isComic = true)` 始终走单源路径（`isAggregated = false`、`bindingSet = null`）。
- 支持「原书源」一键重置、单源社区切换（Bangumi / 豆瓣 / 腾讯动漫 / AniList / Kitsu）、内联单源搜索绑定、自适应双标签（仅当同时存在本话评论与全部漫评时显示）、HTML 评论清洗与楼中楼回复展开。
- 评论设置页拆分「小说评论源」（含聚合多评论源开关）与「漫画评论源」（独立 2×2 开关，无聚合开关且避免豆瓣重复）。

### 3. 全面升级小说评论书籍匹配引擎
- 重构 `CommentMatcher`：新增结构化元数据提取 `extractBookMetadata`（剥离扩展名、宣传括号与状态词，提取内嵌作者、主副标题、续作编号与同人/改编标记）、繁简转换多查询 `searchQueries`、多作者与国籍标签归一化 `authorSimilarity`、混合标题打分（Jaro-Winkler + CJK 二元组 Dice + Levenshtein + 受限包含）、续作/同人/导读惩罚以及偏移容错目录指纹验证 `tocSimilarity`。
- `NovelCommentRepository` 新增 `searchAllNovelProviders` 跨源并行搜索（限流 4 并发），并在自动匹配与发现流程中启用主/回退多查询重试与目录指纹校验。
- `CommentSourceMatchSheet` 默认提供「全部」跨源搜索，新增一键「智能匹配」、繁简/核心书名快捷搜索词 chips、以及匹配置信度与信号徽章（精准匹配 / 高匹配 / 参考 / 目录验证 / 书名一致 / 作者一致 / 作者不同 / 疑似续作或同人）。

## 验证记录

- **书源仓库（`Ciallo-Reader-Sources`）**：`build_v6.py --check` 通过（41 源），单元测试 **81/81 通过**，JS 语法与离线封面处理检查通过。
- **Android 单元测试**：核心前后端联合回归 **47 个测试套件 / 336 项用例全部通过（0 失败 / 0 错误）**；另有完整 `com.example.comments.*` 34 个测试套件全部通过（0 失败）。
- **未验证边界**：未在真实 Android 设备上执行实网封面加载与在线阅读回归测试（已在桌面端验证 `ehgt.org` TLSv1.2 无 SNI 握手返回 `HTTP/1.1 200 OK`，JM/PicACG 经 Cloudflare 边缘返回 `200 OK`，并在 JVM 回环 TLS 测试确认无 SNI 扩展与严格证书校验）。
