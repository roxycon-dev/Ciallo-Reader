# Batch A: 话本小说 / SF轻小说（机器验收案例）

只包含测试。运行目标是同一个 APK 的两次仓库同步，不含发布、正式配置和上游网页正文。

- Android 测试类 `com.example.source.sync.ManagedNativeNovelBatchATest`；独立方法 `ihuabenCore`、`ihuabenDiscover`、`sfacgCore`、`sfacgDiscover`，以及组合方法 `sameInstancesApplyTwoCompiledCatalogsAcrossReaderAndDiscovery`。
- 使用书源仓库编译器直接产出的 `catalog-v2-batch-a-revision-{21,22}.json` 作为 instrumentation assets。38个稳定 ID 不动。若使用五源组合，两条漫画的新版字段解析器必须与测试资产一起集成。
- 使用现有 `PublicNovelSource` 实例各一份、真实匿名传输封装、仓库 JSON 解码器、`ManagedRuntimeCatalogBackend`、`SourceCatalogStore`、Android 的原子存储；仅用截获 HTTP 返回自有虚构文本，不向源站发请求。真实激活字节和实际结果进入 `BatchAProof`，不会在 fixture 安装失败时写入“已过”。
- 搜索、详情、目录、正文，两个修订实际使用不同 selector/API 路径/章节 ID。话本两物理页被合并，拒绝 PAID 或未发布目录和缺免费 SSR 标记的正文；SF 拒绝混有 VIP 的目录与登录页。反向降级拒绝，离线恢复修订 22。
- 发现页分类、原站推荐、更新、分页、发现列表进入详情/正文两版均实际跑；排名分别验证话本女频七日榜和新书、SF 人气/新书/畅销/月票四个固定导航。两版的榜单行 ID 确实变化，不是只改了标签。SF 的受控分页遵循原生 `op=latest&index=1&sign=false` 参数与 ASHX 处理，但改到由 fixture 定义的 HTTPS 同源临时路径。
- 这是一组**有待运行**的 Android instrumentation 验收，不覆盖 Compose、实体设备、公开网络成功、整书下载或任意登录/付费内容。Windows 独立 JVM 用同编译器 3 个小说 profile 的目录完成 **22 个动作两版共44个不同结果，5 个受限情况拒绝，81 次受控 HTTP 请求**，不算 Android 证明。

## 匿名实网证据（与上方受控验收分开）

- 话本《观影西游记2010动画版》曾测原站搜索30条→详情→196 条 FREE/PUBLISHED 的 JSON 目录→公开 SSR 一章1154字（02:41–43 UTC）；03:20 UTC 女频更新 1/2 页 30/31 个同站作品，正常看到下一页链接，同人分类31个同站作品。未验整书 EPUB。
- SF《我的女徒弟们都是未来诸天大佬》曾测原站返回搜索2条、详情、1348项目录（186可见公开/1162锁定），一章原站可见正文约3796字。当前原生 App 对混合 VIP 目录保守拒绝，绝不将这本算 App 目录读通或整书下载。03:20 UTC 分类9个、人气/新书/畅销各20条，月票榜 HTTP 200 但无可识别行，更新首页和原生 ASHX 页各6条。本轮发现 ASHX 的响应 MIME 是 `text/html` 但内容确为 JSON 列表，独立修复不在本测试提交。未获取登录/付费/验证限制内容。

站外实网仅无凭据 GET、无跳转追踪、仅保留统计和开放导航，未保留作品正文。
