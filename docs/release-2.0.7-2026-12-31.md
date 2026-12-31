# Ciallo Reader 2.0.7（versionCode 335）· 2026-12-31

## 更新内容

### 1. 修复番茄小说（公开聚合）评论接口并补齐章评
- 原 `FanqieGateway` 调用的旧端点已失效（`GET /novel/commentapi/idea/list/...` 返回空响应，`POST /novel/commentapi/comment/list/...` 返回 `Code: 110001`）。
- 切换至实测可用的无签名 Dragon Read UGC 接口（`api5-normal-sinfonlineb.fqnovel.com`）：
  - 段评与章评统计：`GET /reading/ugc/idea/list/v/`（读取 `idea_data` 各段及 `para_index=10000` 章评桶）。
  - 段评与章评列表：`GET /reading/ugc/idea/comment_list/v/`（支持分页 `offset`/`next_offset`、`para_src_content` 引用原文、时间戳格式化、作者标识与回复标记）。
- `PublicNovelSource.getChapterComments` 已接通番茄章评。

### 2. 修复小说评论「本句」与「本段」内容一模一样
- 新增严格句评匹配 `CommentMatcher.matchesSentenceQuote`，综合校验范围 IoU、整段防误漏守卫与微信读书长句截断前缀，避免整段评论泄漏到单句。
- 在 `ReaderCommentsSheet` 中当「本句」与「本段」评论列表完全一致时仅渲染单一标签，消除重复体验。

### 3. 强化热门划线定位与分章节展示（含《盐》等名著）
- `WeReadCommentProvider` 热门划线拉取上限从 `100` 提升至 `1000`（`maxBytes = 4MB`）；一级章节自动聚合下属 `level > 1` 子章节划线并在 `NovelCommentItem.chapterTitle` 标注来源章节（如「东山宴 · 一」）；子章节想法补全上限提升至 `10`。
- `CommentMatcher` 新增 EPUB 脚注圆圈数字与装饰符号忽略、4-gram 倒排索引加速、最多 `8` 段跨段精确匹配，以及对长跨章划线（`>=14` 字）的高阈值模糊容错匹配（`>=0.85`）。
- 划线标签页对已锚定划线去重并划分为「本章热门划线」（支持原文定位）与「其他章节热门划线」（展示所属章节徽章）。

### 4. 重构「切换评论源」弹窗体验
- 顶部补充操作说明副标题，已绑定评论源卡片紧凑化（常显「移除」按钮，直观呈现「章节偏移 · 错位微调」步进器）。
- 将裸数字计数改为「搜索结果 · N 本」并附操作指引；点击已绑定书目直接打开评论，绑定/替换或智能匹配后显示确认条与「查看评论」快捷入口。

### 5. 修复漫评面板重复评论源栏与繁体搜索失败
- `ComicCommentsSheet` 打开「搜索绑定」时收起重复评论源栏并提供返回按钮；繁体标题默认优先转简体搜索并支持快捷词 chips，空结果自动回退简体/去标点重试；空提示文案修正为「未找到匹配的漫画」。
- `BangumiCommentProvider` 搜索返回空结果时自动以简体/去标点重试一次。

## 实测其他评论源状态（2026-12-31）

- **正常可达**：起点、纵横、晋江文学城、话本小说、17K 小说网、轻小说文库、豆瓣读书、微信读书、Kitsu、番茄小说（UGC 新接口）。
- **上游限制**：SF 轻小说 App API（`api.sfacg.com`）需未公开的 `SFSecurity` 原生签名（HTTP 401），网页端 `Common.ashx` 当前返回官方「评论系统维护中」；腾讯动漫 `topicList` 在无 Cookie 桌面脚本探测下返回空片段（需真机确认是否风控/Cookie 限制）。

## 验证记录

- 评论后端与 UI 回归测试：`com.example.comments.*`、`ReaderCommentsSheetTest`、`CommentSourceMatchSheetTest`、`ComicCommentsSheetTest`、`CommentSettingsScreenTest` 共 **258** 项用例（**257** 项通过 / **0** 失败 / **1** 项需显式开启的实网探针跳过）。
- 正式签名构建：`:app:assembleRelease`（含 `verifyReleaseSigning`、`lintVitalRelease`、R8 混淆与资源压缩）及 `apksigner` 证书指纹校验通过。
