# Ciallo Reader 2.0.8 (336) — 2026-12-31

本次版本重点修复用户反馈的书源同步卡在旧版本（`2026.12.31.01`）以及番茄小说（公开聚合）部分章节评论失败的两个根因。

## 主要改动

### 1. 书源同步防镜像陈旧缓存（`UnifiedSourceRepoFetcher`）
- **原因**：原同步逻辑请求 `manifest.json` 不带防缓存查询参数，且当首选镜像返回 HTTP 200 且 `revision` 与本地一致时立即结束，导致某节点缓存未刷新时客户端一直停留在旧目录版本（如 `2026.12.31.01` / `rev 30`）。
- **修复**：
  - 请求 `manifest.json` 时默认追加 `?t=<epochSec>` 防缓存参数，并附带 `Pragma: no-cache` 请求头。
  - 调整镜像优先级：低缓存 TTL 的 `gh-proxy.com`、`roxycon-dev.github.io`、`hk.gh-proxy.com`、`cdn.jsdmirror.com`、`cdn.jsdelivr.net`、`testingcf.jsdelivr.net`、`fastly.jsdelivr.net` 优先，长缓存周期（12 小时 `s-maxage`）的 `jsd.onmicrosoft.cn` 与 `gcore.jsdelivr.net` 后移。
  - 当首选镜像返回与本地已安装版本相同的 `revision` 与摘要时，继续有界并发探测后续最多 3 个镜像（3.5 秒预算），发现更新且通过校验的 `revision` 即自动切换升级；否则安全复用本地缓存 Blob。

### 2. 番茄小说（公开聚合）空评论数组兼容
- **原因**：番茄 Dragon Read UGC 接口在章评（`para_index=10000`）或某段落暂无评论时返回 `{"code":0,"message":"SUCCESS","data":{"comments":null,"count":0,"has_more":false}}`。原代码仅接受数组，将 `null` 误判为「源站未返回番茄评论列表」。
- **修复**：
  - Android 原生兜底 `FanqieGateway.kt` 与热更新 JS 书源 `fanqie 3.0.3`（`Ciallo-Reader-Sources` `2026.12.31.03` / `rev 32`）同步将显式的 `comments: null` / `data_list: null` 视作正常空页（`items = []`、`hasMore = false`、`totalCount = 0`）。
  - 已在实网验证有章评书籍（`7143038691944959011`）与无章评书籍（`7380211153592388632`《天物觉醒：我能刻印一切》第 1 章）。

## 验证
- `Ciallo-Reader-Sources`：`build_v6.py --check` 通过（41 个源，`2026.12.31.03` / `rev 32`），`node --check` 通过，`unittest` 82/82 通过，实网 Node.js 双书籍探针通过。
- Android 单元测试：`UnifiedSourceRepoTest`、`SourceCatalogSyncBehaviorTest`、`PublicNovelCommentGatewayTest`、`FanqieGatewayTest` 全部通过。
- 正式版签名校验：固定发布证书 SHA-256 指纹校验通过。
