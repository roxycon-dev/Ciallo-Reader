# Ciallo Reader 1.6.19

版本 **1.6.19 / 282**（2026-12-08），支持 Android 7.0+ 的 ARM64 设备。

## 本次更新

- **滑动条水滴方向跟随 UI 优化**：重构 `LiquidSlider`（覆盖应用内所有进度条与设置滑条）的物理弯曲与渲染逻辑。滑动水滴与轨道不再固定向下弯曲，而是根据手指相对轨道中心线的实际方向实时向上拱起、向下弯曲或保持水平（支持双曲正切阻尼拉伸）；同时结合水平与纵向运动做二维方向拉伸与倾斜，保持水滴内部放大折射与光影正向对齐，松手后弹性回弹归零。悬浮数值气泡同步增加顶部安全边界约束，避免上拉时裁切，并保持父容器纵向滚动仲裁不受影响。

## 升级说明

- 覆盖安装即可，书架、阅读进度、书签、下载记录和设置会保留。

## 验证

- `PaperAndSliderTest` 22 项（含新增 `dropletFollowsFingerVerticalDirectionAndReboundsOnRelease`）与 `LiquidSliderLifecycleTest` 1 项全部通过。
- 正式包 `Ciallo-Reader-v1.6.19.apk`，31,597,102 字节，SHA-256 `fa0d4cbd9efdbb1e08b6a92049473d4ccc65cd5fbaaf75cec76d016b0e44262e`，`verifyReleaseSigning` 通过。

## English

- **Directional droplet slider UI polish**: Reworked `LiquidSlider` (used across all progress and settings sliders) so the liquid droplet and track dynamically bend upward, downward, or stay level following the user's vertical finger direction relative to the track centerline with smooth `tanh` damping. Combined horizontal and vertical motion drives 2D directional stretch and tilt while keeping inner lens magnification, gradients, and highlights world-upright, rebounding cleanly on release. The floating value bubble is vertically clamped to prevent top-edge clipping when pulling upward, while parent vertical scroll arbitration remains intact.

## Upgrade notes

- Install over the previous version; shelves, progress, bookmarks, downloads, and settings are kept.

## 下载

- [Ciallo-Reader-v1.6.19.apk](https://github.com/roxycon-dev/Ciallo-Reader/releases/download/v1.6.19/Ciallo-Reader-v1.6.19.apk) · 31,597,102 字节
- SHA-256 `fa0d4cbd9efdbb1e08b6a92049473d4ccc65cd5fbaaf75cec76d016b0e44262e`
- [SHA256SUMS.txt](https://github.com/roxycon-dev/Ciallo-Reader/releases/download/v1.6.19/SHA256SUMS.txt)

[GitHub Release and checksums](https://github.com/roxycon-dev/Ciallo-Reader/releases/tag/v1.6.19)
