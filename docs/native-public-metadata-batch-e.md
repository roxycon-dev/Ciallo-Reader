# E: 爱丽丝书屋公开元数据 / 御宅屋读审

## 爱丽丝书屋

`com.example.source.sync.ManagedAlicePublicBatchETest#aliceSwPublicSearch` 和
`#aliceSwPublicDiscover` 是按现在 App 中真实的 `AliceSwManagedPublicMetadata`
路径编写的 Android tests。两版使用同一 handler，由 Android 原子存储及生产同步后端安装
test-only 仓库编译器 r63/r64，读取实际激活的 `ManagedSourceCatalog` 规则；与 D 的 r52 对照，
验证除了本批明确改动之外所有条目仍相等。测试只在两版都通过时提交受控回执。
确实排除非公开 fixture 条目、验证匿名搜索标题/作者、公开分类、收藏榜、更新列表以及同源可预测第二页。
合法的正向动作只有：`search`；`discoverCategory`、`discoverRanking`（收藏榜，不是热榜）、
`discoverUpdates`、`discoverPagination`。这里只验证这些操作的 schema 和 handler，不是整源、APK、
真实源站、Android 已通过或者可推送的证据。所有样本从零编写，不含真实作品内容。

受治理操作只走已确认普通公开元数据的固定 HTTPS 站方域、三个已知只读 GET 路径；
原生 query 字段名和路由不由仓库改变；无会话、Cookie、授权头、重定向、私密 API 和原站验证交互。
使用 API 自己的响应，只保留普通标识、题名和作者标签；不会暴露封面/文件链接、正文或内嵌载荷。
403 或异常 JSON 停止；翻页由 App 构造，不接收未经验证的外部 cursor。
原热度榜没有迁至 JSON profile，仍以原生热度榜呈现并走已有固定 `/search` 权限约束路径；
不会把匿名列表的 cursor 或规则传给原生调用。测试只检查路由仍存在且固定，不访问或成功验收热度榜。
公开分类加载出错仅回落到既有栏目描述，不移除原生热度榜，也不伪造条目。
原书籍详情、进入阅读、登录与授权、整本/整章下载都不在这轮范围，不声明已验收。

## 御宅书屋 / xyuzhaiwu

历史记录是连接超时，仅能说当时未取得可识别响应；此次没有发起网络请求，不据此宣布源站关停。
读审 D core `6a0a3867`：`WebNovelSources.all()` 注册该原生源，
`LibraryViewModel` 沿用 `SourceManager.registerSource(defaultEnabled=true)`；已经保存的本地
true/false 状态优先。D rev52 仅有书源 ID / 类型 / 标题记录，没有 paused 或新规则。
因此不能说新安装原本默认禁用，也不能把已有静态代码存在算源恢复。没有任何合成正向回执。
本轮没有改变任何已存或新安装的启用策略；新安装默认关闭仅是备选，需用户明确后再决定。

使用整合批次提供的 `BatchEProof`、r63/r64 test-only assets，不另提供中央资产副本。
没有运行 Kotlin/Gradle/ADB，没有联网、改中央资产、启用目录或推送。
