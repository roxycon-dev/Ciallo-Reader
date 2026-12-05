# Ciallo Reader 宣传官网（The Living Codex）

中文首页为 `index.html`，英文首页为 `en/index.html`。两者共用 `site.css`、`site.js`、子集化可变显示字体 `fonts/ciallo-display.woff2` 以及 `media/film/` 中的实机录屏与静帧。保留既有 GitHub Pages 域名、SEO 元数据、原有锚点 ID 与 `ciallo-theme` 主题偏好存储。

## 交互艺术设计与渐进增强

页面以「流动的典籍（The Living Codex）」为核心视觉语言：
- **全局 WebGL2 水墨宣纸着色器（`.stage-gl`）**：基于 GLSL 域扭曲 FBM 分形噪声实时生成水墨流纹、宣纸纤维质感与指针交互涟漪，并随章节切换在深墨、纸色、翡翠与朱砂色盘之间平滑过渡；减弱动态模式下仅渲染单帧静态画面。
- **磁性光标与 View Transition 墨滴切换**：桌面精细指针下启用带上下文动作提示（`PLAY` / `DRAG` / `ZOOM` / `TURN` / `3D`）的磁性光标；支持 `document.startViewTransition` 的浏览器在切换深浅主题时从点击位置扩散墨滴裁切动画。
- **七幕不同表现形式**：
  1. **序幕 `#top`**：前后双层实心/描边交错大字排印 + 指针交互 3D 倾斜手机与浮动分镜碎片 + CSS Scroll-Driven 精装封面翻页转场；
  2. **01 找书 `#experience`**：桌面端由纵向滚动驱动的 255svh 粘性横向胶片长轨（含微斜切动势）；
  3. **02 书架与离线 `#panel-shelf`**：支持点击、拖拽与按钮拨动的三维书架扇面（3D Coverflow）；
  4. **03 小说 `#panel-novel`**：5 种翻页模式 ARIA 标签页、可实时调节字号/行距/可变字重（300–700）/纸色/竖排并可实体 3D 翻页的双页试读台，以及听书波形、离线词典与悬停九宫格触控预览；
  5. **04 漫画 `#panel-comic`**：4 种漫画模式、横屏双页缩放、气泡翻译对比滑块（保留《Pepper&Carrot》CC BY 4.0 署名）与 MangaJaNai 增强 2.4× 光学放大镜检视；
  6. **05 记录与 06 随身 `#features` / `#carry`**：双轨反向编年史字幕墙、3D 倾角三联屏与带光束粒子的双机同步互传；
  7. **书源 / 本地格式 / 问答 `#sources` / `#formats` / `#faq`**：斜切反向跑马灯、可抽出检视的三维书脊格式架与编号手风琴问答。
- **无脚本可用性**：关闭 JavaScript 时，标题与章节完全可见，横向长轨与扇面均退化为清晰网格/多列布局，模式面板全部展开，对比双图并排显示，视频保留原生 `controls`。

## 本地预览与发布检查

```shell
npm ci --prefix tools/promo-site
node tools/promo-site/build.mjs
node tools/promo-site/check.mjs
```

`build.mjs` 使用 `esbuild` 压缩并内容指纹化 `site.css` 与 `site.js` 到 `artifacts/site-performance/preview/after/assets/`，并将 CSS 中的 `./fonts/` 与 `./media/` 重写为 `../fonts/` 与 `../media/`。推送至 `main` 分支后由 `.github/workflows/pages.yml` 自动部署。

## 字体子集与校验约束

- 使用 `python tools/promo-site/subset-font.py <path/to/NotoSerifSC[wght].ttf>` 生成可变字体子集 `fonts/ciallo-display.woff2`（许可见 `fonts/OFL.txt`）。
- 校验规则（`build.mjs` / `check.mjs`）：JS 压缩后预算上限为 **36 KiB（36864 字节）**；允许声明 `aria-hidden="true"` 的装饰性 WebGL `<canvas>`；严禁 `data-flow-worker`；强制所有 `<video>` 声明 `preload="none"`、`poster`、`playsinline`、`width`/`height`，环境视频必须声明 `muted`；每页严格保留唯一一张 `fetchpriority="high"` 主图并校验全部 HTML 与 CSS 本地资源引用。
