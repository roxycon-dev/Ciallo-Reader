# Ciallo Reader 1.6.13 · 下载页多选闪退、返回灰屏与验证码输入修复

版本 **1.6.13 / 275**（2026-12-01），Android 7.0+，ARM64。

本版基于 **1.6.12** 继续开发，主线是修复 GitHub 上 [#13](https://github.com/roxycon-dev/Ciallo-Reader/issues/13)、[#14](https://github.com/roxycon-dev/Ciallo-Reader/issues/14) 两个崩溃/空白页问题，以及书源验证码键盘弹不出来的输入问题。

## 下载中心多选闪退（#13）

- **根因**：多选底栏用 `AnimatedVisibility` 的 `expandVertically / shrinkVertically` 做高度动画，`ExpandShrink` 会在 measure 阶段直接 place 子节点；下载列表视口因此逐帧重排，两者在 App 根部的 lookahead 作用域下记账不一致，抛 `IllegalStateException: Placement happened before lookahead.` 闪退。任务越多越容易命中（少量任务基本不复现，60 条时必现）。
- **修复**：保留「底栏从底部升起、列表被顶上去」的原动效，改为底栏以覆盖层 `slideInVertically + fadeIn` 升入、列表视口用 `Modifier.padding` 同步收缩；尺寸变化改走普通约束，不再走会崩的高度动画路径。
- **验证**：60 条下载任务下连续 16 轮「进入多选 → 全选 → 退出」并叠加选中态滚动，零崩溃；界面观感与修复前一致。

## 整页返回灰屏（#14）

- **根因**：整页退场动画期间页面依然可点击，快速连点两下返回箭头会调用两次 `popBackStack()`；第二次把栈底的书库页也弹掉，返回栈清空后 `currentDestination` 为 null，NavHost 不再组合任何目的地，整屏只剩窗口背景（灰屏）；此时系统返回也没有目的地接手，会直接结束 Activity。
- **修复**：`dismissPaperPage()` 不再弹出栈底页面，并把 320ms 退场窗口内的重复调用折叠成一次；整页导航页统一接管系统返回（缓存管理等没有自备返回处理的页面不再把返回键漏给 Activity）；入场时钟增加独立兜底，转场异常时不会再留下空页。

## 书源验证码键盘弹不出来

- **根因**：JS 书源的验证码输入框（含图片验证码）只调用了 `requestFocus()`，系统不会替程序化取得焦点的输入框自动弹出软键盘。
- **修复**：显式设置对话框窗口的 IME 模式，并在控件挂载后主动 `showSoftInput`。

## 验证

- 新增设备端回归测试 `JsVerificationInputImeTest`：有修复通过，撤掉修复失败（以 `dumpsys input_method` 的 `mInputShown` 为判据）。
- `NovelDownloadPanelTest` 5/5 通过；`assembleRelease` 走 `verifyReleaseSigning` 校验通过。
- 模拟器（Android 15，1080×2400）实测：60 条任务多选压测、连点返回、验证码键盘、设置页与下载页往返均通过。

## 下载

- 正式包：`Ciallo-Reader-v1.6.13.apk`（31,527,870 B，arm64-v8a，`versionCode 275`）；SHA-256 `93cf62b39e69b8082d0bf6ef82efefec1993a54e26d87ace02364524178938c8`。
- 签名沿用 `CN=Ciallo Reader Release`（证书 SHA-256 `3ee5fb40…794`），可直接覆盖安装 1.6.12。

## 注意

- 设置、书源、书架与阅读记录的数据格式均未改动，可直接覆盖安装。
- 下载页多选底栏的出现方式由「裁剪式展开」改为「自下方滑入」，落位与终态完全一致；这是绕开 Compose 1.7.5/1.7.6 该布局缺陷的等价实现。

## 继承 1.6.12

- 仿真 3D 卷页（CURL）渲染重构：静态阅读改由 Compose 原图静态层绘制，GL 只负责背景与翻页动画。
- 漫画长按放大不再瞬跳，改为与松手还原同一条 220ms 渐变曲线。
- 微信等通知触发音频焦点临时降低时不再打断朗读；电话与永久焦点丢失仍会暂停。

## 下载与反馈

- [打开 GitHub Release](https://github.com/roxycon-dev/Ciallo-Reader/releases/tag/v1.6.13) 下载正式 APK 和 SHA-256 校验文件。支持 Android 7.0+ 和 ARM64。
- QQ 反馈群 `1131953681`。欢迎反馈 Bug 或提建议。[查看群二维码](https://github.com/roxycon-dev/Ciallo-Reader#qq-反馈群)
