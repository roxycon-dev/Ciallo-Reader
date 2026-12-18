# SF 公开更新翻页：仅原生 ASHX 兼容标错的 MIME

站方固定公开 GET `https://m.sfacg.com/API/HTML5.ashx?op=latest&index=1&sign=false` 于
2026-12-18 03:20 UTC 实网返回 200、`text/html; charset=utf-8`，但整个响应恰为 JSON 数组，
可辨认 6 个 (仅公开索引，不含正文) 作品条目。旧客户端的受控配置化路径只允许 JSON/JSONP MIME，没有接受这个声明。

本补丁只对 `m.sfacg.com` 的应用原生 ASHX 路由、无用户名/密码/fragment 的 HTTPS443、完整且唯一的
`op=latest` / `index=1…9999` / `sign=false` 查询，走原来的匿名无重定向检查。对固定无副作用
GET 接收的已知 MIME，读取最多 512 KiB，按严格 UTF-8、整段 JSON 对象数组（最多 1000 行）验证。
复用 catalog 的 RFC 8259 字符、结构、最大深度、重复字段防护；不从 HTML 提取部分 JSON、不执行脚本，
普通配置改路后的 JSONP 不使用该 MIME 例外。版本号、主工作树和远端不变。

- 定向 Windows JVM：本补丁 3 组正/反例 + 原有 SourceCatalogSecurity 12 项，合计 15/15。
- 新真实传输 2026-12-18T03:25:53.950982400Z 在该匿名端点直接收到可用的完整 Array：6 条、1859 字节；
  不保存任何回复内容。不是 Android 实机、生产发布或整本下载验收。
- 月票榜的独立 upstream 空列表仍未修复，不将此补丁说成四榜实网全通。
