# Ciallo Reader 1.6.11 · TXT 编码识别修复

版本 **1.6.11 / 272**，2026-11-29，Android 7.0+，ARM64。

本版基于 **1.6.10** 继续开发，包含 1.6.10 的全部更新；主线修复是 TXT 导入时的中文编码误判。

## TXT 编码识别

- **GBK 不再被误判成韩文**：Android 的 EUC-KR 解码器实际是 UHC，能接受大量 GBK 字节。旧评分会把 GBK 中文解出的约 50% 韩文音节当成高分答案，导致整本书按韩文写入书架。现在先校验 GB18030 解码后的常用汉字与 CJK 比例，确认像中文后优先采用 GB18030，再考虑 Big5、Shift-JIS、EUC-KR。
- **采样更大**：编码判断从 64 KiB 提升到 1 MiB，并循环读满 data stream，避免 content provider 单次短读和长 ASCII 前言影响结果。
- **减少异常候选**：对私用区字符、控制字符加重惩罚；EUC-KR 只有在韩文音节比例足够高且无明显异常时才采用。
- **补齐边界**：支持 UTF-32 BOM、Windows-1252 兜底，并容忍样本末尾恰好截断在多字节字符中间。
- 同一套 `CharsetSniffer` 也被 EPUB、Markdown、HTML 的编码嗅探复用，相关导入同步受益。

## 验证

- Android 仪器测试 5/5 通过：
  - 《全职高手》GBK 样本经 `BookRepository` 导入后正文为中文，不含韩文乱码；
  - 《沈策》UTF-8 样本、《家教简历》UTF-8 全文导入正常；
  - UTF-8 / GBK / Big5 / Shift-JIS / EUC-KR 五种编码的 TXT 端到端导入均保留原文标记，无替换字符。
- `CharsetSnifferTest` 6/6 通过（UTF-8、UTF-16 BOM、GBK、Big5、Shift-JIS、EUC-KR、Windows-1252）。
- 正式包：`Ciallo-Reader-v1.6.11.apk`，31,516,874 B，arm64-v8a，`versionCode 272`；
  SHA-256 `8c16664cf0489d9e7475e4d2aeaa9b732f98d53fecbd900b82b555d9cdee1832`。
- 签名沿用固定证书 `CN=Ciallo Reader Release`（SHA-256 `3ee5fb40…0794`），与 1.6.10 同证书；`verify-apk-upgrade.py` 对 1.6.10 APK 的覆盖安装检查通过，可直接升级。

## 注意

旧版本已经导入的书，数据库里保存的仍是之前按错误编码解码的正文；本版不会自动改写旧书，需要删除后重新导入一次。新导入的 TXT 会正常显示。

## 继承 1.6.10

- 爱丽丝书屋改版后按新 `/api/v1/…` 接口重写，线路池更新；
- Z-Library 登录失败原因分类、内置全屏网页登录兜底、登录弹窗垂直居中；
- 密码箱（设置 → 数据管理）加密保存书源账号；
- 听书音色选择改为可搜索、可滚动的全屏列表，修复音色名乱码。

## 下载与反馈

- [打开 GitHub Release](https://github.com/roxycon-dev/Ciallo-Reader/releases/tag/v1.6.11) 下载正式 APK 和 SHA-256 校验文件。支持 Android 7.0+ 和 ARM64。
- QQ 反馈群 `1131953681`。欢迎反馈 Bug 或提建议。[查看群二维码](https://github.com/roxycon-dev/Ciallo-Reader#qq-反馈群)
