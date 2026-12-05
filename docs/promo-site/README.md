# Ciallo Reader 宣传官网

中文首页为 `index.html`，英文首页为 `en/index.html`。两者共用 `site.css`、`site.js`、子集化显示字体 `fonts/ciallo-display.woff2` 以及 `media/film/` 中的实机录屏与静帧。保留既有 GitHub Pages 域名、SEO 元数据、原有锚点 ID 与 `ciallo-theme` 主题偏好存储。

## 设计与渐进增强

页面以「拍成电影的书」为主轴：
- **导航与目录**：顶栏提供全书目录弹层（原生 Popover API），底部固定阅读状态栏显示当前章节与进度。
- **开场翻页与章节扉页**：首屏采用 170svh 粘性书页，滚动时通过 CSS Scroll-Driven Animations（`animation-timeline: view()`）执行书页翻折（≤720px 切换为向上裁切揭幕）；不支持该特性或开启「减少动态效果」时保持完整静态展示。
- **六大章节与交互实验**：找书三步滚动叙事、书架与离线三屏、小说五种翻页手势标签页、实时排版试读板（字号/行距/纸色/竖排）、漫画阅读模式与横屏双页、气泡翻译与 MangaJaNai 画质增强前后对比滑块、阅读统计、设备互传同步以及本地格式书脊架。
- **无脚本可用性**：关闭 JavaScript 时，目录、FAQ、下载链接、所有模式面板（以网格展开）、对比双图（并排显示）以及带原生 `controls` 的视频均完整可读可用。

## 本地预览与发布检查

在仓库根目录运行以下命令：

```shell
npm ci --prefix tools/promo-site
node tools/promo-site/build.mjs
node tools/promo-site/check.mjs
```

`build.mjs` 使用 `esbuild` 压缩并内容指纹化 `site.css` 与 `site.js` 到 `artifacts/site-performance/preview/after/assets/`，同时将 CSS 中的 `./fonts/` 与 `./media/` 相对路径改写为 `../fonts/` 与 `../media/`，并递归将 `media/` 与 `fonts/` 纳入内容哈希版本。推送到 `main` 分支后由 `.github/workflows/pages.yml` 自动部署到 GitHub Pages。

## 素材管线与字体子集

- **实机视频与静帧**：素材来源于 1.6.4 宣传片采集（`Ciallo-1.6.4-media-paths.txt` 所列原始录屏、静帧与 4K60 成片）。竖屏片段转码为 640px 宽 H.264（30fps、CRF 30、无音轨、`+faststart`）并抽取约 40% 关键帧生成 WebP 封面；横屏片段为 1136px 宽；完整宣传片 `ciallo-reader-film-720.mp4` 为 1280px 宽 720p30（CRF 26、AAC 128k），仅在用户点击播放后由 `<dialog>` 加载。
- **字体子集化**：从 Noto Serif SC 可变字体提取中英文展示标题与 `data-display` 元素所含字符及常用标点，保留 `wght` 可变轴并输出为 WOFF2（许可见 `fonts/OFL.txt`）：

```shell
python tools/promo-site/subset-font.py <path/to/NotoSerifSC[wght].ttf>
```

## 校验约束

为了引入实机演示视频、ARIA 标签页、实时排版试读与对比滑块交互，`check.mjs` 与 `build.mjs` 已做如下刻意调整：
- JavaScript 压缩后体积上限由 4 KiB 放宽至 **12 KiB（12288 字节）**；
- 允许使用 `<video>`（仍严禁 `<canvas>`），但强制每段视频声明 `preload="none"`、`poster`、`playsinline`、`width`/`height`，且环境展示视频必须声明 `muted`；
- 每种语言页面仍严格保留唯一一张 `fetchpriority="high"` 首屏主图，并校验所有 HTML 与 CSS 本地资源引用可达。
