# Batch B：Wenku8 Library / Novelia 可执行书源验收

这两条是独立 Android instrumentation，不改既有 Batch A 测试，非正式目录、推送或实机结论。

- 四个入口：`com.example.source.sync.ManagedNativeNovelBatchBTest#wenku8Core`、`#wenku8Discover`、`#noveliaCore`、`#noveliaDiscover`。使用正式工具产出的 test-only rev31/32、现有 adapter、真实 sync backend/原子库和 App 下载/解析接口。Android 原子回执只来自已通过断言的真实 API 结果，不记录上游或 Compose 成功。
- Wenku8：搜索、强制详情请求、新旧两版对同一个 bookId 117 选出不同且固定白名单的匿名直供路径，真实用和下载 worker 相同的安全分发函数获取自制 EPUB，走完整性检查；Android 测试还用 in-memory Room 走实际 EpubParser，读回原文。发现：原站标签、热度榜、按热度+上涨值的不同推荐、按更新日期、原生 index 的第二页、发现进入详情以及授权 EPUB。回执可给两个固定 HTTPS URL、book ID、实际 EPUB 摘要与验证位，不用不同标题冒充下载变更。在 fixture 上确实更换了选中的 URL；当前原站实际仍 HEAD302，未跟随，不声明该书已下载，不授权随意配置 URL。Wenku 没有在线目录和正文能力。
- Novelia：Syosetu 和 Kakuyomu 的搜索、详情、原生 JSON 目录、译文阅读各走真实代码；发现明确验证两家的日榜/流派、Syosetu 翻页以及发现上下文进详情/正文。Kakuyomu 不请求第二页；原有游客推荐/更新不支持，保留明确失败，不生成假成功。真实中文缺译仍失败，授权限制/401不绕过。
- 受控 Windows JVM：两组链接守卫测试 + 两源合计19动作两版38条结果、55次受控 GET、离线复原r32。源仓全5源38 ID 双快照原字节 SHA: r31 `6aa9e832083412cf92a3731a2e544ef6b10496609aa10d7d84142ff6514ac4c2`；r32 `a46f050e6c794bf98182bbd1e6b98cc449f752990b1080fa7266aefc420ea5bf`。此处的 JVM 只实际跑上面两个源，不跑先前已通过或另分工源；不算 Android 仪表或 Room实跑。

## 匿名实网证据（不是合成验收）

- Wenku《狼与香辛料》前轮搜索1条、详情200、原站标签50；整本原生地址仅 HEAD302 到存储、未跟、未取书。此次分页 `limit=60&page=2` 确实200/60条、70页/4181项，52条有标签/热度，60条有更新时间；没将一页当全量热门榜成功。
- Novelia 此次 Syosetu 综合第2页50书/6页，「幻想：高幻想」第1页50书/2页。Kakuyomu 综合与异世界幻想日榜均 HTTP200/0条，仅27字节 JSON，不算实网恢复。上轮 Syosetu 可获公开日文原文，但样本缺29段译文；App 对中文不够的章继续明确拒绝。
- 全部真实抽样是匿名只读、无登录/令牌/验证码/年龄动作、不追 CDN 存储链接、不保留商业作品正文。
