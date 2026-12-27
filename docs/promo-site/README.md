# Ciallo Reader 官方网站 · `v16`（Claude Opus 5.5 锐利画屏 · 展陈排版 · 7:1 AAA 高对比重构版）

> 双语（简体中文 + English）官方宣传站，托管于 GitHub Pages，同时支持本地直接双击 `index.html` 打开（`file:///` 自动切换 Canvas2D + 无污染 WebGL2 特效混合管线）。

## `v16` 核心升级

1. **原生 `640×1138` 超采样锐利画屏（彻底告别模糊）**：
   - 所有竖屏 `.pane` 均按真实视频分辨率 `640×1138`（横屏 `1136×640`）进行原生光栅化，再通过单一 `matrix3d` 矩阵**严格降采样**投射至桌面端与移动端，移除所有 `filter` 柔化、视频上方 multiply 染色与叠加 `rotateX/Y/Z` 变换。
   - 新增 `cleanT` 精确起播时间戳与 `preload="auto"` / `load()` 触发逻辑，确保六幕真实 Android `.mp4` 均以清晰非转场帧即时起播，全局并发解码器严格限制在 `<= 2`。

2. **博物馆展签排版与竖排标点修复**：
   - 统一采用 **纵排书脊（`縦書き`）+ 朱红方印（`雨 源 纸 画 轮 天`）+ 尺寸标尺 `.index` + 卡片目录抽屉网格 `.modes` + 扁平朱红主按钮 `.cta`** 的展陈视觉语言。
   - 通过 `@font-face` `unicode-range` 排除 CJK 标点区段（`U+3000-303F, U+FF00-FFEF`），彻底修复第四幕竖排「一格一格，都清楚。」的 `，` `。` 居中问题。
   - 零 `backdrop-filter` 毛玻璃卡片、零文字 `opacity < 1` 虚化、最小字号 `>= 12px`。

3. **7:1 AAA 墨色与羽化明暗遮罩（`.scrim-layer`）**：
   - 羽化遮罩严格位于画屏下方（`z-index: 1` < 画屏 `z-index: 2` < 展签 `z-index: 3` < 顶栏/右标尺 `z-index: 4`）。
   - 强化第五幕暖纸暗角 `.scrim--paper-br` 与左移展签，确保 `轮 05 CHRONICLE / 每一章，都被记得。` 与亮背景及桌沿清晰分离；第六幕采用日食暗晕 `.scrim--eclipse` 衬托高窗下的白字文案。
   - 顶栏与右侧子午标尺随 `body[data-top]` 自动在亮/暗墨色间切换。

4. **全 6 幕空间构图与移动端 `390×844` Tidewater 打磨**：
   - 第四幕画廊画框抬高至《雅典学院》与《星空》之间的空白青灰墙面，与 `条漫 WEBTOON` 铭牌及下方展签零重叠。
   - 第一幕与第六幕桌面手机向右标尺留足间距；第六幕移动端隐藏会遮挡手机的中心播放环（底部保留 `观看影片 1:24` 入口）。
   - 移动端顶部标头单行排布、第三幕全部 9 种阅读模式以 5+4 网格无裁切呈现。

5. **28 段真实 Android `.mp4` 动态视频与写实雨夜世界**：
   - **Act I**：`hero-shelf`
   - **Act II**：`find-discover`、`find-search`、`find-filter`、`sources`
   - **Act III**：`novel-sim3d`、`novel-cover`、`novel-slide`、`novel-scroll`、`novel-fade`、`novel-touch`、`novel-type`、`novel-tts`、`novel-bookmark`
   - **Act IV**：`comic-webtoon`、`comic-spread`、`comic-single`、`comic-seamless`、`comic-magnet`、`comic-zoom` + **OCR 翻译光刃** 与 **3.0× 光学放大镜**
   - **Act V**：`stats`、`god`、`theme`、`render-bg` + 5 颗 `PaperCrystal` 矿物墨石
   - **Act VI**：`offline`、`backup`、`transfer-send` / `transfer-receive`（双机配对）+ 14 种本地格式 + 万神殿穹顶 `▶ 1:24` 影片剧院
   - 保留 8 顶点 `PLAZA` 多边形 SDF 湿润广场微涟漪、3 层 12.6° 新海诚斜雨丝与移动端柔和潮镜反射。

## 构建与校验

```bash
node tools/promo-site/build.mjs
node tools/promo-site/check.mjs
```

- 校准叠加调试：打开页面后在 URL 后追加 `?calib=1` 可实时查看 `KEEP_CLEAR` 禁区框。
- 网页交互遵循 **Modern Web Guidance**（`<dialog closedby="any">` 轻关闭、无闪白 `dark-mode-toggle` 与响应式语义排版规范）。

## 致谢与许可

- 三维图书馆场景源自 [`LightbringerLucas-ultra/SYSU-Shenzhen-After-Rain`](https://github.com/LightbringerLucas-ultra/SYSU-Shenzhen-After-Rain)（Poly Haven CC0）。
- 漫画翻译样例取自 David Revoy 的《Pepper&Carrot》第 1 话（CC BY 4.0）。
- 画廊 10 幅世界名画均来自 Wikimedia Commons 公有领域。
