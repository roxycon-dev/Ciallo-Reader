# Ciallo Reader 1.7.6（294）

- 修复大词库 StarDict ZIP 导入失败：旧版最多接受 100 万条，现支持最多 400 万条，并保留解压后索引大小限制。
- 已用含 3,402,564 条词条的原始 ECDICT StarDict ZIP，在 Android 35 模拟器通过系统文件选择器完整导入并验证离线查词。

Android 7.0+ · ARM64

## English

- Fix import of large StarDict ZIP dictionaries. The entry limit rises from 1 million to 4 million while keeping the expanded-index size limit.
- Verified import and offline lookup of the original 3,402,564-entry ECDICT ZIP through the Android system file picker on an API 35 emulator.
