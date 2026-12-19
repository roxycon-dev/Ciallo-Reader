# Ciallo Reader 1.9.13（314）

## 本次更新

- **新增内置 Pixiv 原生书源**：支持插画与漫画搜索、热门标签与作品标签点按搜索、插画推荐 / 漫画推荐，以及日榜、周榜、月榜、原创周榜、新人周榜、男性向 / 女性向日榜；「发现 → 更新」中提供「关注画师更新」，可关注或取消画师；条目详情显示可点按搜索的标签与画师 ID。数值 ID 搜索会区分画师与作品：顶部先显示画师卡片（头像、画师 ID 与关注按钮），点击即自动搜索该画师，下方再显示同 ID 作品。
- **Pixiv 登录与阅读**：参考 Z-Library 与爱丽丝书屋提供内置官方 PKCE 网页授权（可正常完成邮箱验证与人机验证，应用不接触密码），也可粘贴 `refresh_token` / `access_token`；图片请求自动携带 Pixiv 所需的 Referer 与 UA，支持按原图清晰度在线阅读与章节下载。
- **双页阅读落位修正**：首页单独显示、奇数尾页、未拆宽页等单页跨页现在按书籍奇偶规则落位——从左往右读时奇数页在右侧、偶数页在左侧；从右往左读时奇数页在左侧、偶数页在右侧（覆盖 Compose 翻页与仿真卷页 / 书脊模式）。
- **安全加固**：Z-Library 内置网页登录仅在官方节点域自动填入凭据；应用内更新强制校验官方 SHA-256，缺少官方摘要时仅提供浏览器下载；互传导入恢复日志损坏时不再阻断数据库打开。
- **书源与工程**：官方书源仓库 `build_v6` 增加字段白名单、版本单调、脚本 key / 版本一致性校验与静态扫描基线；修复 debug 版书源管理开发预览卡片重叠；移除 `gradle.properties` 本机 JDK 路径，并新增 Android CI（单元测试与调试包构建）。

## 致谢

Pixiv 书源的登录流程、接口调用方式，以及推荐、榜单、关注与标签设计参考了 [pixez-flutter](https://github.com/Notsfsssf/pixez-flutter)，感谢其作者与所有贡献者。

Android 7.0+ · ARM64。APK 沿用既有发布签名，可覆盖安装。

## 下载

- [Ciallo-Reader-v1.9.13.apk](https://github.com/roxycon-dev/Ciallo-Reader/releases/download/v1.9.13/Ciallo-Reader-v1.9.13.apk) · 35848413 字节
- SHA-256 `1a9f503af22d9894a10edfe5ada6a01f0bb06a6ce9709f3a5ce495b01b048111`
- [SHA256SUMS.txt](https://github.com/roxycon-dev/Ciallo-Reader/releases/download/v1.9.13/SHA256SUMS.txt)
