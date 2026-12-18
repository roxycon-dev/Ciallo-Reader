# 拷贝轻小说 Batch B：受控验收，非上线

基线 `c2fdf312`。本目录是独立候选；未改 App 正式目录、线上仓库或 APK，
未启动 Gradle/模拟器。正式资产和 `BatchBProof.kt` 由 Batch B 统筹接入，
本补丁不重复提交这些共享文件。

## 原站已见范围

已保存的 `novel-live-audit/results/copymanga_novel.json`：
2026-12-18 02:41–02:44Z 匿名《狼与香辛料》正常搜索 HTTP/API 200，9条；
`langyuxinxiangliao` 详情 HTTP/API 200；原 `/api/v3/book/{id}/volumes`
HTTP/API 200，27 卷。没有下载原作品正文、章图或整书，没有站点访问绕行。
这不是两版 APK 验收，搜索线路中的探测 limit=15 也不是 App 自带 limit=30。

原生缺少发现：`CopyMangaNovelSource` 没有覆写 `discoverCatalog`、`discover`
或 `supportsDiscoverMetadata`，走 `BookSource.kt:11,14–17` 的空目录、
`DiscoverPage(supported=false)` 和无元数据能力。测试单独断言此边界，不写发现成功收据。

## 最窄新增操作

`readerEncodingKey` 为 `copymanga_novel.nativeNovel` 专用的可选受限 JSON 字段名。
读卷仍使用原生 ID、固定卷 URL、站点拒绝状态、返回卷/作品一致性、锁标志、
原 TXT URL 与下载逻辑。持有已获公开文本后，读取元数据指定字段，仅选择
固定 UTF-8、GB18030 系、Big5、ISO-8859-1 回退解码器；原 BOM/严格 UTF-8
优先级不动，合法空 TXT 插图卷仍不要求编码声明。不执行脚本，不调整请求权限、
客户端下载/CDN、URL、分段范围、配图规则或登录。缺失/非法回退元数据只在
旧数据确实需要 fallback 时拒绝，不吞掉正常 UTF-8。

## 两份编译资产验收

`CopyMangaNovelBatchSnapshotDeviceTest.copyMangaNovelCoreTwoSnapshots` 在
同 APK/同 SourceManager 和同 Native 源对象下，通过真实
`ManagedRuntimeCatalogBackend` 和 Android AtomFile 消费共享 rev31/32。
实际读回已激活目录 bytes，匹配 SHA 以后台收据封套记录四个 op：
`search`、`detail`、`catalog`、`chapterText`。只写 controlled 合成证据。
断言：真实 GET 路由和查询名变化、标题/简介及27卷标题实际变化，源 ID、书
`path_word`、卷 `id` 和已持久化章 ID `book::volume` 字符串与顺序保持；
相同的自制 GB18030 TXT bytes 由两份规则解码成不同的可见正文。未授权卷
不触达其正文，章范围外的行不进入输出，UTF-8 优先级不掉。

`copyMangaNovelOwnedEpubTwoSnapshots` 另测两版经原生 EPUB 打包器选取两卷：
一本自制文本和同一份授权自制 2×2 PNG 的空 TXT 纯插图卷。校验实际生成的
EPUB、章顺序、章文字、嵌入插图及完整性，清理本地临时产物。
这是附加测试，不发 download 收据，不称为原站整书可用。
`copyMangaNovelDiscoverUnsupported` 只验 N/A，不冒充支持。

上述是提交中提供的待运行测试，不是在本 lane 已跑通过的结果。
