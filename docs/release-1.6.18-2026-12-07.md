# Ciallo Reader 1.6.18

版本 **1.6.18 / 281**（2026-12-07），支持 Android 7.0+ 的 ARM64 设备。

## 本次更新

- **新增四个内置小说书源**：新增 **速读谷**、**笔趣阁**、**顶点小说**、**御宅书屋** 四个小说书源，支持搜索、作品详情、章节目录、在线文字阅读以及可断点续传的整本 EPUB 打包下载；同步完善 GBK / GB2312 到 GB18030 的页面编码兼容，优化小说目录「第 N 章」显示与外链章节的源站跳转体验。
- **滑动条与底部面板拖拽 UI 优化**：重构底部弹窗与面板的垂直拖拽及顶部滑动抓取交互——下拉过程更跟手，上拉时加入渐进式阻尼拉伸反馈，未达关闭阈值松手后改用弹簧曲线平滑回弹；优化触摸阈值起手位移衔接与拖拽速度计算，使连续滑动、折返操作更加自然流畅。
- **书架删书状态 Bug 修复**：修复在书架删除书籍后，撤销窗口内立即点开另一本书再退出回到书架时，刚删掉的书重新出现且仍可点进阅读、再次退出后才消失的问题。将待删除与提交中状态统一交由 ViewModel 级生命周期管理，与撤销提示展示时长对齐，并在关闭提示或进入阅读器时立即落盘提交且在列表刷新完成前持续隐藏，避免界面闪回。

## 升级说明

- 覆盖安装即可，书架、阅读进度、书签、下载记录和设置会保留。

## 验证

- 定向单元测试 36 项通过（含 `PendingBookDeletionsTest`、`WenkuSheetLifecycleTest`、`PublisherNovelSourceTest`、`CopyMangaNovelSourceTest`、`NetworkErrorGuidanceTest`）。
- 正式包 `Ciallo-Reader-v1.6.18.apk`，31,596,466 字节，SHA-256 `3e9594dd074f8fc525db43427b974ce3b9908e0b5bcccefe09f452dce2fab296`，`verifyReleaseSigning` 通过。

## English

- **Four new built-in novel sources**: Added **Sudugu (速读谷)**, **Biquge (笔趣阁)**, **Dingdian Novels (顶点小说)**, and **Yuzhai Bookstore (御宅书屋)** with search, book details, chapter lists, online reading, and resumable whole-book EPUB downloads. Improved GBK/GB2312-to-GB18030 encoding handling, chapter numbering display, and external-link chapter opening on the source site.
- **Slider & bottom-sheet drag UI polish**: Reworked vertical drag handling for bottom sheets and grab-bar panels—smoother finger tracking while pulling down, progressive rubber-band resistance when pulling upward, and spring-based rebound when released below the dismiss threshold. Refined touch-slop handoff and velocity tracking for cleaner back-and-forth dragging.
- **Bookshelf deletion bug fix**: Fixed an issue where deleting a book from the shelf, opening another book before the undo window finished, and returning to the shelf caused the deleted book to reappear (and remain openable) until exiting again. Pending and committing deletions are now tracked at ViewModel scope, aligned with the undo snackbar duration, and committed immediately upon snackbar dismissal or entering a reader without flickering back.

## Upgrade notes

- Install over the previous version; shelves, progress, bookmarks, downloads, and settings are kept.

## 下载

- [Ciallo-Reader-v1.6.18.apk](https://github.com/roxycon-dev/Ciallo-Reader/releases/download/v1.6.18/Ciallo-Reader-v1.6.18.apk) · 31,596,466 字节
- SHA-256 `3e9594dd074f8fc525db43427b974ce3b9908e0b5bcccefe09f452dce2fab296`
- [SHA256SUMS.txt](https://github.com/roxycon-dev/Ciallo-Reader/releases/download/v1.6.18/SHA256SUMS.txt)

[GitHub Release and checksums](https://github.com/roxycon-dev/Ciallo-Reader/releases/tag/v1.6.18)
