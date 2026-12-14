# 平板与折叠屏：窗口及面板回归索引

本表按**使用流程**归并 61 项，不按 Kotlin 调用次数计数。需求中未附逐项编号；这里列出本次核对的入口，关联表单、子菜单和二次确认写在同一行。它不是“61 项均在设备上点过”的声明。纯装饰、不可独立操作的滑块数值浮标等不算窗口；底层容器的定义及转发也不重复计入。

## 形态和基础容器

形态来自当前应用窗口，而不是设备型号。优先使用真实铰链；否则，宽不足 600dp 走手机竖屏，宽至少 600dp 且高不足 500dp 走紧凑横屏。宽至少 900dp、高至少 500dp 且宽大于高走平板横屏。其余使用平板单画布，包括 600–899dp、低于 840dp 高的中间分屏和很宽的竖屏。分栏还须满足扣除侧轨和内边距后的布局宽度。

- **C 确认**：AcrylicDialog / PullOutAlertDialog。宽度取可用宽度的 86% 与资源上限的较小者；长内容和按钮同一滚动宿主。
- **F 表单或动作**：WenkuActionSheet / WenkuSheetDialog。输入类在平板居中并限宽；键盘只占一次高度。长列表自行滚动时不再嵌入同轴无界滚动。
- **R 富面板**：正文净宽依布局而定；双栏内容显式申请横屏 840dp 上限，窄窗退回单栏，并非所有面板都强制双栏。
- **M 就近菜单**：PullOutDropdownMenu / WenkuMenuHost。先按内容测量，再限制在安全区；普通菜单 200–340dp，跟随实际锚点。
- **S 阅读器检查器**：SheetEdge.Start/End 按布局方向镜像，向原侧横滑关闭；竖屏按内容选用底部面板或目录侧栏，系统返回和滑动关闭分开处理。
- **X 全屏或专用工具**：保留独立裁切、图库、原生 WebView 等交互。不得将裁切坐标系绑定到滑入动作。

## 入口核对表

文件名相对于 `app/src/main/java/com/example/`。最后一列是**回归检查点**，不是运行结果。自动化测试使用本地合成内容；账号、密码库、真实网页验证、分享、下载及设备互传不属于此布局验收。

| # | 类型 | 使用入口 | Kotlin 文件 | 回归检查点 |
|---|---|---|---|---|
| 01 | C | 文件导入进度 | `MainActivity.kt` | 任务执行时禁止误退 |
| 02 | C | 导入结果 | `MainActivity.kt` | 长报告可滚动并能关闭 |
| 03 | C | 本地恢复提示 | `MainActivity.kt` | 恢复中保留忙碌态与取消限制 |
| 04 | C | 格式选择 | `library/FormatPickerDialog.kt` | 遮罩、系统栏、长选项及取消 |
| 05 | F | 书库账号入口 | `library/LibraryLoginDialog.kt` | 键盘、错误提示、退出 |
| 06 | X | 书库网页登录 | `library/ZLibraryWebLoginDialog.kt` | WebView 与键盘只扣一次安全边距 |
| 07 | C | 清空搜索历史 | `library/LibrarySearchControls.kt` | 清除前二次确认 |
| 08 | R | 书源选择 | `library/SourcePickerSheet.kt` | 长来源列表末项可达 |
| 09 | R | 聚合结果快速跳转 | `library/AggregateSearchControls.kt` | 单层面板与来源定位 |
| 10 | R | 小说详情与章节 | `library/NovelBookUi.kt` | 宽屏固定左侧操作，右栏独立滚动 |
| 11 | R | 小说更新 | `library/NovelBookUi.kt` | 长章节列表与更新动作 |
| 12 | F | 下载任务清理 | `library/NovelDownloadPanel.kt` | 取消与确认状态 |
| 13 | R | 书库帮助 | `ui/help/LibraryHelpBottomSheet.kt` | 左右列、单层外框、可读行宽 |
| 14 | R | 发现来源状态 | `discover/DiscoverPanels.kt` | 来源状态变化和关闭 |
| 15 | R | 发现来源选择 | `discover/DiscoverPanels.kt` | 列表首尾、取消、切换 |
| 16 | R | 发现分类及搜索 | `discover/DiscoverPanels.kt` | 横屏 840dp 上限，输入时保留分栏 |
| 17 | R | 同名作品版本选择 | `discover/DiscoverScreen.kt` | 来源列表、长标题、点选 |
| 18 | M | 发现作品快捷操作 | `discover/DiscoverScreen.kt` | 长按与显式菜单入口 |
| 19 | C | 发现偏好及屏蔽名单 | `discover/DiscoverSettings.kt` | 二级窗口关闭顺序、空状态 |
| 20 | R/F | 书架章节列表及删除单章下载 | `ui/HomeScreen.kt` | 封面返回路径、删除确认 |
| 21 | M/F | 书架及收藏分类操作 | `ui/HomeScreen.kt` | 宽屏与触发点同源；窄屏可退回动作面板 |
| 22 | F | 新建及重命名分类 | `ui/HomeScreen.kt` | 输入校验、键盘遮挡 |
| 23 | F | 书架及收藏分类删除 | `ui/HomeScreen.kt` | 默认分类保护，删除前确认 |
| 24 | F | 隐私管理及设置、更改、验证 PIN | `ui/privacy/PrivacyWindows.kt`、`ui/HomeScreen.kt`、`ui/SettingsTabScreen.kt` | 不得绕过隐私验证；只使用合成数据 |
| 25 | F | 书架多选更多操作及移入分类 | `ui/shelf/ShelfSelectionHost.kt` | 分类选择、创建、取消 |
| 26 | F | 重复漫画合并 | `ui/favorite/DuplicateComicSheet.kt` | 单一列表滚动、键盘避让 |
| 27 | R | 收藏换源 | `ui/favorite/SourceMigration.kt` | 候选列表、确认、放弃 |
| 28 | F | 作品详情整本下载确认 | `ui/ComicChaptersScreen.kt` | 批量操作与取消 |
| 29 | M | 小说更多菜单 | `ui/ReaderScreen.kt` | 与真实触发点对齐 |
| 30 | S | 小说目录（本地、在线及后备页） | `ui/ReaderScreen.kt`、`ui/NovelReaderScreen.kt` | 目录从左侧进入，逆向关闭，不吞列表纵向滚动 |
| 31 | S | 小说全文搜索 | `ui/ReaderScreen.kt` | 横屏右轨、输入法、结果跳转 |
| 32 | S | 书签与笔记 | `ui/ReaderScreen.kt` | 长列表与录入区滚动 |
| 33 | S | 小说阅读设置 | `ui/reader/ReadingSettingsPanel.kt` | 竖屏约半高，横屏右轨 |
| 34 | S/F | 小说选文、词典与查询 | `ui/reader/ReaderSelection.kt`、`ui/reader/ReaderDictionarySheet.kt` | 输入时可滚动，词典从右侧进入 |
| 35 | S | 听书参数 | `ui/reader/ReaderListeningPanel.kt` | 横屏右轨，正文仍可预览 |
| 36 | X | 语音源及发音人 | `ui/reader/VoiceSourceDialog.kt`、`ui/reader/VoicePickerDialog.kt` | 大屏限宽 720dp，键盘不重复扣减 |
| 37 | X | 插图及封面图库 | `ui/reader/NovelImageFullscreen.kt` | 点击切换工具、缩放、下拉关闭 |
| 38 | X | 小说与漫画触控区编辑 | `ui/reader/TouchZoneEditor.kt`、`ui/ReaderScreen.kt`、`ui/comic/ComicReaderCore.kt` | 全屏坐标、双手预设和退出 |
| 39 | M | 漫画更多、快捷模式与收藏预设 | `ui/comic/ComicReaderChrome.kt` | 296dp 内容可展开；旋转后重算锚点 |
| 40 | S | 漫画目录 | `ui/comic/ComicReaderChrome.kt`、`ui/comic/ComicReaderSheets.kt` | 竖屏底部，横屏左轨、缩略图 |
| 41 | S | 漫画设置 | `ui/comic/ComicReaderChrome.kt`、`ui/comic/ComicReaderSheets.kt` | 竖屏底部，横屏右轨，横滑关闭 |
| 42 | S/C | 漫画预设及覆盖、删除确认 | `ui/comic/ComicReaderChrome.kt`、`ui/comic/ComicReaderSheets.kt` | 深色容器上的前景对比与嵌套返回 |
| 43 | X | 漫画裁边 | `ui/comic/ComicReaderChrome.kt`、`ui/comic/ComicReaderSheets.kt` | 淡入，裁切坐标不跟侧栏移动 |
| 44 | R/M/C | 阅读日详情、周图书目菜单及详情 | `ui/StatisticsScreen.kt`、`ui/components/WeeklyReadingChart.kt` | 保留日期定位、来源锚点和返回 |
| 45 | R | 年度阅读铭牌预览 | `ui/ReadingPlatePreview.kt` | 预览与操作分列；不实际分享 |
| 46 | M/C | 神回长按、移除及感想 | `god/GodRankingStyles.kt` | 锚点、移除确认与长文本 |
| 47 | R/C | 神回编辑及放弃确认 | `god/GodMomentSheet.kt` | 封面与文字分栏、输入和返回保护 |
| 48 | X | 神回封面裁切 | `god/GodCoverCropScreen.kt` | 上下安全区、独立返回和限宽按钮 |
| 49 | R/F | 缓存清理、存储明细及删除确认 | `ui/CacheManagementScreen.kt`、`ui/StorageDetailDialog.kt` | 汇总与明细分栏，删除需确认 |
| 50 | R | 翻译缓存明细 | `ui/TranslationCacheDetail.kt` | 列表滚动与关闭 |
| 51 | F | 互传工作流及输入 PIN | `transfer/TransferScreen.kt` | 单次 IME 避让，不进行真实传输 |
| 52 | F | 凭证编辑及删除确认 | `ui/CredentialVaultScreen.kt` | 入口静态检查，不读取实际凭据 |
| 53 | F | 网络工具说明 | `ui/NetworkToolboxScreen.kt` | 长说明可读，代理页测试不连接 |
| 54 | C | 自定义分钟数 | `ui/components/SettingsControls.kt` | 输入异常提示与取消 |
| 55 | M/F | 书源信息 | `ui/source/SourceInfoDialog.kt` | 有锚点时就近呈现，否则退回动作面板 |
| 56 | F | 来源排序 | `ui/source/SourceOrderSheet.kt` | 自定义页独立列表、保留保存与返回 |
| 57 | M/F | 书源导入方式、JSON、网络与漫画导入 | `ui/source/SourceManagementScreen.kt`、`ui/source/ComicSourceImportSheet.kt` | 方式靠近入口，输入窗口随键盘收缩 |
| 58 | F | 来源调试记录 | `ui/source/SourceManagementScreen.kt` | 长日志单一滚动，不复制真实记录 |
| 59 | F | 书源登录、节点编辑 | `ui/source/ZLibraryLoginDialog.kt`、`ui/source/ZLibraryNodeManagementScreen.kt` | 长域名与输入；不使用真实账号 |
| 60 | R | 应用更新与版本历史 | `ui/AppUpdateDialog.kt`、`ui/components/ReleaseHistoryDialog.kt` | 长变更说明、操作按钮、历史列表 |
| 61 | F/X | 脚本原生输入及网页验证 | `source/js/JsUiDialogs.kt` | 旋转重算尺寸，保留平台生命周期、取消与 WebView |

## 如何复核

1. 纯策略与布局：`TabletWindowPolicyTest`、`TabletNovelLayoutTest`、`TabletShelfGeometryTest`；Compose 手势和尺寸见 `TabletSurfaceTest`、`FoldReaderSurfaceTest`、`ComicTabletReaderTest`、`TabletShelfSearchComposeTest`、`TabletCatalogComposeTest`、`TabletSettingsWorkspaceTest`。
2. 在空白、离线的 API 35 调试模拟器上，外部设置 mdpi 800×1280 和 1280×800，分别运行 `TabletShellDeviceTest`、`TabletNovelDeviceTest`、`TabletComicDeviceTest`、`TabletShelfDeviceTest`、`TabletCatalogDeviceTest` 和 `TabletSettingsDeviceTest`。设备夹具不自行修改屏幕设置。外层导航与弹窗还可在 360×780 和 914×411 复核。
3. 开启软键盘时，带 `-e checkIme true` 运行设置表单夹具。检查输入焦点、可见高度、关闭顺序。模拟器的窗口尺寸与真实物理铰链、厂商浮动键盘、高刷新率或 GPU 表现不能等同。
