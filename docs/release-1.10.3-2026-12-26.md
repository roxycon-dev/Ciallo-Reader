# Ciallo Reader 1.10.3（324）更新说明 · 2026-12-26

本版本包含 **Issue #23** 大尺寸 AVIF 解码修复、听书清后台进度丢失修复与句级高亮/断点续听、漫画阅读器 Roxy 吉祥物章节过渡/完结反馈页，以及 Pixiv 收藏 R-18 显示修复与已关注画师列表。

## 更新内容

### 1. 修复本地 Venera JS 源大尺寸 AVIF 显示失败（#23）
- **根因**：
  1. `ImageBytes.isAvif` 此前仅检查 `ftyp` 主品牌（`avif` / `avis`），遗漏了大图/分块 AVIF 常用的 `mif1` / `msf1` 兼容品牌列表；
  2. `ImageBytes.normalizeImage` 在全局串行锁内强制使用 `ALLOCATOR_SOFTWARE` 与堆 `ByteBuffer`，并对超过像素阈值的 AVIF 直接抛异常回退原始字节，在 Android 12–16 设备的厂商 AV1/HEIF 解码器上易导致大图转码失败；
  3. 转码后未更新响应 `Content-Type`（仍保留 `image/avif`），且 Coil 加载器与本地解码缺少 `ImageDecoder` AVIF 兜底。
- **修复**：
  - `ImageBytes.isAvif` 扩展扫描 `ftyp` 兼容品牌列表；新增 `detectMimeType()`。
  - `ImageBytes.normalizeImage` 移除全局串行锁，改用 AVIF 专用 `Semaphore(2)`；抽出 `decodeAvifBitmap()`（API 31+ 使用 `ByteArray` 源、大尺寸自动 `setTargetSize` 缩放不再抛错、主路径失败自动回退 `ALLOCATOR_DEFAULT` + `ARGB_8888` 软件副本，无透明通道转 95 质量 JPEG 加速降体积）。
  - 新增 `AvifCoilDecoderFactory` 并注册到 `GenericCoverLoader` 与 `buildComicImageLoader`（非 AVIF 零开销直通）；响应头按转码后字节更新真实 `Content-Type`；`OnlineComicReaderScreen` 的 `file:` 分支与 `ComicPageLoader.decodeLocal` 同步接入 AVIF 解码兜底。

### 2. 修复听书清后台进度丢失，新增句级常驻高亮与断点续听
- `ListeningChapter` 新增 `ListeningCheckpoint` 书级断点、`ListeningState.chunkStart/chunkEnd`、缩进偏移对齐的 `spokenParagraphs()`、`spokenParagraphSpan()`、`spokenSentenceEnd()` 与 `spokenSentenceRange()`。
- `TtsManager` 与 `TtsPlaybackService` 改为句级切分播放（自动合并过短碎句），在 `pause()`、`onTaskRemoved()`、`onDestroy()` 与切章时同步 `commit()` 落盘并保留跨章断点；支持按 `charStart` 精准续听与「清除标记」。
- `MainViewModel` 监听 `ttsManager.onProgressSync` 实时同步本地书阅读进度（通过 `ChapterMerger.buildLogicalChapters` 映射物理章节；滚动模式避免将字符偏移写入像素 `scrollOffset`，切章写 `0` 由阅读器开书自动定位到断点句）。
- `ReaderScreen`、`NovelReaderScreen` 与 `ReaderListeningPanel` 朗读中高亮当前句，暂停或清后台重进后保留柔和底色位置标记并自动定位，点击播放默认从上次中断的章节与分句续听。

### 3. 漫画阅读器新增 Roxy 吉祥物章节过渡与完结反馈页（全模式 + 开关）
- 新增 `ComicChapterTransition`（复用 `ComicChapterTitle` 计算同卷明确章号间的跳章数，排除小数话、跨卷、番外/公告误报）与 `ComicChapterTransitionPage`（适配黑/灰/白/纸纹/动态底色、遵循减弱动态/极简画质；正常过渡 `mascot_run`、跳章提醒 `mascot_sad` + 警告横幅、追更/全本完结 `RoxyCelebrationImage` 动图）。
- 统一接入全部 4 种阅读模式：条漫/无缝滚动（尾部 `item`）、单/双/智能双页 Pager 与磁吸（虚拟过渡槽位，进度夹紧到 `0 until spreadCount`）、3D 仿真卷页（`AnimatedVisibility` 浮层 + 返回键关闭）；`ComicReaderConfig` 新增 `chapterTransitionPage`（默认 `true`），`ComicReaderSheets` 翻页设置页提供开关。

### 4. 修复 Pixiv 收藏不显示成年人作品，新增已关注画师列表
- 移除 `DiscoverScreen` 对 R-18 作品的硬编码过滤，并统一 `LibraryScreen` 与 `PixivNavigation` 默认放行 `allowRestricted = true`（不新增开关，不受开屏纯净模式误伤）。
- `PixivModels` 补充 `previewIllustIds`，`PixivSource` 支持 `followingArtists(public/private)` 与画师预览图 R-18 放行。
- 新增 `PixivFollowingArtistsScreen`（公开/悄悄关注分段切换、按昵称或 ID 本地筛选、`PixivFollowChip` 实时同步、3 张可点击作品预览缩略图、下拉刷新、分页与 Roxy 空态/错误态），在发现页接入「已关注画师」入口。

## 验证与产物信息

- **单元测试**：`ImageBytesTest`、`TtsCheckpointAndSentenceTest`、`ComicChapterTransitionTest`、`PixivFollowingAndAdultFilterTest`、`ComicChapterNavigationTest` 全部通过（0 失败）。
- **正式包构建**：`:app:assembleRelease`（含 R8 混淆、资源收缩、Lint Vital 与签名校验）通过。
- **安装包**：`Ciallo-Reader-v1.10.3.apk`（`versionCode = 324`，大小 `36,192,360` 字节）
- **APK SHA-256**：`2f719805db926ead3caf7c51ec5493339ced6dbb3849bbd3b536b408485989df`
- **正式签名证书 SHA-256**：`3ee5fb4018a00457eb24cbbfc43e78967d24069b760a5d386d6c9454b3770794`（与 `signing/release-cert.sha256` 一致，可直接覆盖安装）
