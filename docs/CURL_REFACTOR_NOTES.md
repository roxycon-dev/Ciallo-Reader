# CURL（仿真 3D）翻页修复实施说明

对应任务书：`curl-refactor-prompt.md`。本次按后续缩小范围优先修复三类反馈：FADE 快速翻页残页、CURL 放大/平移/缩小异常，以及单双页静态阅读的 loader 原图保证。

## 一、最终实现

| 文件 | 改动 |
|---|---|
| `app/src/main/java/com/example/ui/comic/ComicReaderCore.kt` | FADE 离场页随后半段偏移从 1 平滑降到 0；前半段由进场页接管，中点保持不透明；按偏移设置 zIndex，避免两页同时衰减导致信箱区发黑。 |
| `app/src/main/java/com/example/ui/comic/ComicHarismCurl.kt` | CURL 三态渲染、GL 首帧后交接、最终原图静态层与无降采样翻页纹理、原地缩放、请求目标跟踪、外部跳页取消旧动画、缩放态触摸仲裁。 |
| `app/src/main/java/com/example/ui/comic/ComicZoomGesture.kt` | 使用实际内容中心与宽高计算非对称平移边界；修复 rubber-band、边缘判定、焦点保持、双击档位和松手动画。 |
| `app/src/main/java/com/example/ui/comic/ComicImagePipeline.kt` | 增加确定性裁切输出尺寸缓存。 |
| `app/src/main/java/com/example/ui/comic/ComicPageLoader.kt` | 记录裁切输出尺寸；区分阅读预览与最终处理位图；改变输出尺寸的超分档不写入裁切尺寸缓存。 |
| `app/src/main/java/com/example/data/TtsManager.kt` | 通知类音频焦点丢失时降低朗读音量并自动恢复；电话与永久焦点丢失仍暂停。 |
| `app/src/main/java/fi/harism/curl/CurlMesh.java` | 纹理最小/放大滤波器改为 `GL_LINEAR`。 |
| `app/src/main/java/fi/harism/curl/CurlRenderer.java` | 显式页面矩形跨视口重算沿用；新增绘制完成回调，帧纪元只在提交绘制后前进。 |
| `app/src/main/java/fi/harism/curl/CurlView.java` | 页面网格可见性控制、帧回调桥接与方向切换时的卷页中止通知。 |
| `app/src/androidTest/java/com/example/ui/comic/ComicCurlFixDeviceTest.kt` | 单/双页 × LTR/RTL × CURL/FADE 的设备矩阵，覆盖缩放、平移、捏合缩小、方向点按、快速请求、控制栏、边缘返回与截图内容断言。 |
| `app/src/androidTest/java/com/example/ui/comic/ComicFeatureDeviceTest.kt` | 双击、长按、返回退出缩放、CURL 自动阅读、设置面板暂停自动阅读及音量键。 |
| `app/src/androidTest/java/com/example/ui/comic/Reader125CurlDeviceTest.kt` | 左半屏前进拖拽、左右点按与静态背景；改用真实显示截图避免 GL SurfaceView 的 PixelCopy 无数据。 |
| `app/src/androidTest/java/com/example/ui/comic/ReaderModeLoadingDeviceTest.kt` | 七种阅读模式的当前页优先、最终原图与邻页预加载恢复；条漫按视口并发加载校验。 |
| `app/src/androidTest/java/com/example/ui/TouchZoneInteractionDeviceTest.kt` | 自定义分区、原生书角、校准与弹窗动作；GL 书角截图等待帧提交。 |
| `app/src/androidTest/java/com/example/ui/ReaderListeningDataDeviceTest.kt` | 前台听书、段落续听、零间隔预加载与通知音频焦点不中断。 |
| `app/src/debug/java/com/example/ui/comic/ComicVisualProbeActivity.kt` | 合成漫画页探针，并向设备测试提供真实页码回调。 |

### FADE

- 进场页在偏移 `-1 → -0.5` 淡入，`-0.5 → +0.5` 保持不透明。
- 离场页在 `+0.5 → +1` 淡出，落定为 0，不再永久垫在新页下方。
- `fadeZIndex(offset) = -offset`，进场页在上；Pager 位移仍全额抵消，页面只淡入淡出，不横移。

### CURL 渲染与交接

- IDLE/ZOOM 由 Compose 静态层绘制 loader 最终处理位图，GL 只画背景；CURL 态显示 harism 页面网格。
- 静态层与 GL 使用同一页面矩形。双页按 RTL 展示顺序排列，gap/align/shift 与双页排版同源。
- 进入 CURL 后等待 GL 提交首帧，再隐藏静态层；退出时先恢复落定页静态层，再隐藏网格。
- 快速请求记录最新目标 spread，动画结束时统一提交逻辑页与静态页；GL 迟到帧不再回写旧目标，卷页会话的 `onCurlEnd` 是唯一落定提交点。
- 退出卷页时增加静态层真实绘制回调：只有最终原图完成可见帧绘制后，才在下一帧撤下 GL 页面网格；外部页码同步不得提前隐藏网格，消除落定空白帧。
- 卷页中被双指打断时先取消卷页，再以完整捏合比例初始化缩放，避免手势丢失；双指数量变化时重定位跟踪点，抬指不产生 centroid 跳变。
- 阅读方向在卷页中改变时显式结束当前卷页会话，恢复静态层交接。
- 外部跳页会取消待显示的静态层与缩放状态，防止旧页复活。
- 新配置或同章节跳页等待最终位图时保留上一张 loader 最终原图，避免增强/裁切重算与外部跳页期间静态层短暂空白；就绪判定仍只接受最终位图。

### 缩放与触摸

- 双击按动态档位动画缩放，不再瞬间跳到固定 2.5 倍。
- 内容中心和尺寸取实际单页矩形或双页并集，缩放围绕触控焦点进行。
- 单指移动超过 touch slop 后才进入平移；放大中不启动卷页，松手执行惯性/回弹。
- 捏合缩小只缩小并回弹，不退出阅读器；外部改页会退出缩放。
- 非对称内容边界使用真实 range 端点判断是否可继续平移，rubber-band 同时支持单边与双边范围。

## 二、与任务书的差异

1. 后续产品反馈明确要求 FADE 离场页“平滑消失”，因此将任务书原先“off≥0 保持 1、off≥1 直接为 0”改成后半段线性淡出；这是对原 §3.5 的有意修正。
2. 后续反馈明确要求捏合缩小后仍留在阅读器且页面可见，因此缩小不触发 `onPinchClose` 退出；退出阅读器继续由边缘返回与返回键负责。
3. `snapshotFlow` 无法观察普通 `@Volatile` 写入，因此保留帧纪元字段并增加一次性 listener 桥接到 Compose 状态。
4. `GraphicsLayerScope` 无 `zIndex` 属性，使用 `Modifier.zIndex` 实现任务书规定的层序。

## 三、JVM 验证

定向命令：

```bash
./gradlew.bat :app:testDebugUnitTest \
  --tests 'com.example.ui.comic.ComicCurl*' \
  --tests 'com.example.ui.comic.ComicZoomStateTest' \
  --tests 'com.example.ui.comic.ComicGestureLogicTest' \
  --tests 'com.example.ui.comic.ComicFadeCrossTest' \
  --tests 'com.example.ui.comic.ComicUpgrade28Test' \
  --tests 'com.example.ui.comic.ComicEnhancementZoomTest' \
  --tests 'com.example.ui.comic.ComicHarismCurlTest' \
  :app:assembleDebug :app:assembleDebugAndroidTest \
  -PincludeX86 --offline --no-daemon --no-watch-fs --no-build-cache --max-workers=1
```

结果（1.6.12 最终包）：定向 96 tests，0 failures，0 errors，0 skipped（含新增的长按放大动效 4 项）。

漫画包全量：375 tests，11 failed。失败为既有且本次未触及的用例：`ComicFeaturePolishTest` 1 项、`ComicReaderScreenshotTest` 4 项、`Release132Test` 4 项、`Release133Test` 2 项；本次定向 CURL/FADE/缩放/长按用例全部通过。

## 四、Android 模拟器验证

环境：本机 `CialloTranslationNative30` AVD，x86_64，1080×2400，调试包 `-PincludeX86`。

- `ComicCurlFixDeviceTest`：16/16 通过，覆盖单页/双页 × LTR/RTL 的 CURL 缩放、平移、捏合缩小、方向点按、快速请求、外部跳页、控制栏、边缘返回、卷页中捏合和 FADE 前进/后退。
- 耦合回归：29/29 通过，包括 `Reader125CurlDeviceTest`、`ComicFeatureDeviceTest`、`ReaderDirectionDeviceTest`、`ReaderModeLoadingDeviceTest`、`ReaderLoadingStrategyDeviceTest`、`TouchZoneInteractionDeviceTest`；与 16 项矩阵合计 45/45 通过。
- 听书设备回归：`ReaderListeningDataDeviceTest` 5/5 通过，包含通知音频焦点降音量不中断、前台朗读、段落续听和零间隔预加载。
- 每个 CURL 落定帧额外使用真实显示截图断言非空与正确页码；新增 48 张前进/后退落定连续帧截图，并断言静态原图绘制后 GL 网格已撤下。FADE 四种组合共 72 张逐帧截图均非黑屏，进场/离场连续渐变。
- 共保存 176 张矩阵截图并人工复审；静态、放大、平移、缩小、前后翻页、快速翻页与外部跳页均显示预期 loader 最终原图。
- 停止 Gradle 后冷启动调试主界面：`TotalTime=864ms`，前台 Activity 正常恢复，`am_anr` 与 `AndroidRuntime` 均无记录。

## 五、发布产物

- APK：`dist/Ciallo-Reader-v1.6.12.apk`
- 包名：`com.aistudio.novelreader.kxmpzq`；`versionCode=274`；`versionName=1.6.12`
- 大小：31,521,166 bytes；ABI：`arm64-v8a`；`minSdk=24`；`targetSdk=35`
- SHA-256：`30b634d29abacdf33c22adfbb01445070e61283d61806611a1ad314bd7ae5158`
- 签名：APK Signature Scheme v2/v3 均通过；证书 SHA-256：`3ee5fb4018a00457eb24cbbfc43e78967d24069b760a5d386d6c9454b3770794`
- 构建：`./gradlew :app:assembleRelease`（JBR 21）；未使用退役 `.signing` 密钥。Release 变体首次构建若报 `zoneAt / touchZoneGestures / comicTurnTravel` 未解析，删 `app/build/tmp/kotlin-classes/release` 后重编即可（陈旧增量产物，与源码无关）。

## 六、原图使用口径

- 静态阅读与放大：始终使用 loader 管线完成裁切、拆页、旋转、增强后的最终位图，不使用精修预览。
- 3D 翻页正面与双页相邻页：只接受当前精确缓存键的 loader 最终原图，并按页面矩形实际像素合成；不使用阅读预览、旧管线变体，也不再按内存等级降采样。
- 单页背面是刻意设计的 1/6 透纸效果，不属于页面原图。
- 冷缓存/增强未完成时只显示中性纸面与加载反馈，最终原图就绪后替换；不会用预览冒充原图。

## 七、听书音频焦点

- 朗读持续持有 `AUDIOFOCUS_GAIN`，并关闭系统自动暂停。
- 微信等通知触发 `AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK` 时，不暂停朗读，播放音量自动降到 25%；焦点恢复后还原。
- 电话的 `AUDIOFOCUS_LOSS_TRANSIENT` 与其他应用的永久 `AUDIOFOCUS_LOSS` 仍会暂停，避免覆盖通话或长时间占用音频。
- `ReaderListeningDataDeviceTest.notificationDuckDoesNotInterruptSpeech` 已在模拟器上通过。
