# 漫画「发现」迁移与验证矩阵

这是 Android 候选分支，未生产发布。字段是受限原生路径、数字或选择器/JSON 键；不替换应用里的发现页、不下发代码、不自动过登录。原书号、分类 ID、榜单 ID 和收藏不变。静态记录不代表源站可访问或 App 实机通过。

## 七个 APK 自带源

| 源 | 已有入口 | 仓库规则实际消费 | 仍固定的行为 |
| --- | --- | --- | --- |
| MangaDex | 官方标签，更新，热门/新作/完结榜，页码，原生详情 | 单独 rankingsPath、categoryPath、updatesWorkPath；旧 tagsPath / updatesPath；discoverPageLimit 1–48 驱动 limit/offset/rank | 官方主机、标签身份、内容分级、分类和榜单含义、授权不下发 |
| 爱漫画 | 全目录、动态标签，更新/人气/周读榜，编辑推荐，普通榜单翻页，详情 | discoverGridClass、discoverCardClass、editorCardClass、discoverCategoryLinkClass、discoverPageLinkClass；仅对应发现区域 | 核对人气榜标题与标签页，页链接必须属于原查询；编辑推荐仍只信任明确标注的区域；多语言搜索不变 |
| Bili 漫画 | 固定题材、更新榜/周榜、翻页、详情 | discoverCardClass、discoverTitleClass、discoverPageLinkClass | 分类值、稳定书号和原站验证不变 |
| 19 漫画 | 动态类型/标签/地区，更新、热门、完结，翻页、详情 | discoverCardClass、discoverCategoryLinkClass、discoverPageLinkClass | 只能用原匹配的分类/榜单路径；阅读权限检查不变 |
| 扑飞漫画 | 动态分类/标签，人气榜、翻页、详情 | discoverRowsKey、discoverCategoryLinkClass、discoverPageLimit，实际改变 size 和后继页判断 | 请求路径、榜单含义、JSONP 检查和原生卡片身份检查不变；搜索仍走原来独立参数 |
| vomic | 固定类型，主页更新，类型分页；没有单独榜单与推荐入口 | discoverTitleKey、discoverIntroKey，在现有授权返回数据中解析 | 登录、令牌、分类路由和分页协议未变化 |
| 嬉皮漫画 | 动态地区和题材；更新、人气、新作、完结榜，翻页、详情 | discoverRowsKey、discoverPageCountKey、discoverCategoryLinkClass | 原排序条件、分类字段核验与书号保持 |

卡片不是简单展示文本：同一 App 的发现查询按不同修订消费不同列表，使用原 ID 打开对应详情。旧本地书号仍直接走源适配器。发现图片沿原提交的严格 HTTPS/CDN 策略；规则不控制 Cookie、来源站或跳转。

## 十六个旧 Venera 源

只核对官方 Venera 配置文本和 APK 兼容补丁，没有执行脚本或将其复制到仓库；未对这些旧发现路径逐项做 App 或实网验收。“独立榜字段”“推荐字段”表示有静态声明，不证明对应路由还在提供内容；没有标记也不等于没有以 explore 实现的热门页。以下均仍由旧渠道维护。

| 原 ID | 旧代码可见的发现入口（均有 explore、类型/分类、分页、详情代码） | 新仓发现接入 |
| --- | --- | --- |
| js_copy_manga | 旧 explore 与分类 | 未迁移 |
| js_copy_manga_multi_accounts | 旧 explore 与分类 | 未迁移；旧账号设置保留 |
| js_hot_manga | 旧 explore 与分类 | 未迁移 |
| js_picacg | 独立榜和推荐字段，APK 明确登录才能浏览 | 未迁移；原授权保留 |
| js_nhentai | 独立榜字段 | 未迁移；原访问与分级限制保留 |
| js_ehentai | 独立榜字段 | 未迁移；原访问与分级限制保留 |
| js_wnacg | 独立榜字段，APK 有发现兼容补丁 | 未迁移；原访问与分级限制保留 |
| js_jm | 独立榜和推荐字段，APK 有发现兼容补丁 | 未迁移；原访问与分级限制保留 |
| js_hitomi | 独立榜和推荐字段 | 未迁移；原访问与分级限制保留 |
| js_comick | 推荐及多个分类；APK 旧侧有发现桥；候选是安全分级的匿名阅读实现 | 发现未迁移，候选不启用；首图 HTTP 403 |
| js_manwaba | 旧 explore 与分类，APK 有发现兼容补丁 | 未迁移 |
| js_goda | 推荐字段 | 未迁移 |
| js_mxs | 推荐字段 | 未迁移 |
| js_manhuaren | 推荐字段；已确认普通读页无静态图片清单 | 未迁移 |
| js_hcomic | 原脚本有独立榜字段；APK 会跳过已知空结果实现 | 未迁移 |
| js_mycomic | 独立榜字段，APK 有发现兼容补丁 | 未迁移；原站验证保留 |

旧代码入口：官方 venera-app/venera-configs。APK 统一发现桥：app/src/main/assets/venera/discover_bridge.js；兼容补丁：JsSourceRepo.patchDiscoverSource。已安装原脚本仍可使用其可用入口，但这不等于由新独立仓库维护。

验证：在一个运行中的 adapter 实例中给六款 APK 脚本切换两份规则修订，观察实际发现列表、分页和选中详情变化。Node 使用 APK 自带 AST instrumentation 与合成网络数据，33/33 通过（27 既有测试、6 新发现测试）。MangaDex 另外加入双修订标签/榜单/页码/旧作品详情的 JVM 回归，由集成环境的 Android Gradle 测试运行确认。没有在此分支跑真机验收。
