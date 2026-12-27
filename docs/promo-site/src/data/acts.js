// Ciallo Reader v16 — Sharp Panes, Exhibition Type, 7:1 Ink
// Adds cleanT timestamps so every pane opens on a razor-sharp non-transition frame!

export const TOTAL_FRAMES = 480;
export const MAX_FRAME = 479;

export const ACTS = [
  { id: 'act-1', index: 0, start: 0,   end: 90,  vp: [0.54, 0.42], k: 0.012, rho: 0.0,   light: [0.76, 0.14], puddleHorizon: 0.58, seal: '雨', labelZh: '雨光', labelEn: 'RAINLIGHT' },
  { id: 'act-2', index: 1, start: 91,  end: 185, vp: [0.50, 0.48], k: 0.014, rho: 0.0,   light: [0.58, 0.22], puddleHorizon: 0.72, seal: '源', labelZh: '书源', labelEn: 'SOURCES' },
  { id: 'act-3', index: 2, start: 186, end: 245, vp: [0.50, 0.49], k: 0.012, rho: 0.0,   light: [0.68, 0.14], puddleHorizon: 0.80, seal: '纸', labelZh: '纸风', labelEn: 'PAPER WIND' },
  { id: 'act-4', index: 3, start: 246, end: 375, vp: [0.50, 0.48], k: 0.012, rho: 0.0,   light: [0.62, 0.08], puddleHorizon: 0.76, seal: '画', labelZh: '画境', labelEn: 'MANGA' },
  { id: 'act-5', index: 4, start: 376, end: 415, vp: [0.48, 0.54], k: 0.011, rho: 0.0,   light: [0.34, 0.24], puddleHorizon: 0.99, seal: '轮', labelZh: '年轮', labelEn: 'CHRONICLE' },
  { id: 'act-6', index: 5, start: 416, end: 479, vp: [0.50, 0.49], k: 0.015, rho: 0.006, light: [0.50, 0.49], puddleHorizon: 0.99, seal: '天', labelZh: '天光', labelEn: 'SKYLIGHT' },
];

export const DESKTOP_SCROLL_KNOTS = [
  [0.000, 0],   [0.060, 22],  [0.146, 90],
  [0.215, 150], [0.275, 158], [0.305, 185],
  [0.365, 228], [0.435, 232], [0.470, 245],
  [0.518, 265], [0.568, 268], [0.612, 322],
  [0.658, 336], [0.695, 345], [0.728, 375],
  [0.785, 396], [0.828, 415], [0.915, 456],
  [0.955, 479], [1.000, 479],
];

export const MOBILE_SCROLL_KNOTS = [
  [0.000, 0],   [0.090, 30],  [0.154, 90],
  [0.240, 152], [0.315, 185], [0.400, 228],
  [0.462, 245], [0.515, 265], [0.590, 330],
  [0.640, 345], [0.692, 375], [0.768, 396],
  [0.838, 415], [0.930, 465], [1.000, 479],
];

export const TWILIGHT_LIGHT = [
  [0, 0.06], [120, 0.00], [240, 0.05], [320, 0.16], [395, 0.34], [479, 0.58],
];
export const TWILIGHT_DARK = [
  [0, 0.84], [140, 0.88], [260, 0.92], [380, 0.96], [479, 1.00],
];

export const MOBILE_FOCAL_X = [
  [0, 0.52], [90, 0.50], [158, 0.56], [185, 0.52],
  [228, 0.44], [245, 0.50], [265, 0.65], [280, 0.52],
  [375, 0.50], [396, 0.28], [415, 0.48], [479, 0.50],
];

// All 28 verified real Android clips with clean non-transition start time (cleanT)
export const CLIP_META = {
  'hero-shelf':       { zh: '书架', en: 'Shelf',       capZh: '继续阅读、分组管理与本地书库导入', capEn: 'Resume reading, organize shelves, import local books', w: 640, h: 1138, cleanT: 0.2 },
  'find-discover':    { zh: '发现', en: 'Discover',    capZh: '小说、漫画与 Pixiv 插画分区浏览原站日榜与更新', capEn: 'Browse novels, manga, and Pixiv feeds independently', w: 640, h: 1138, cleanT: 0.4 },
  'find-search':      { zh: '搜索', en: 'Search',      capZh: '中日英别名跨源聚合检索，一次命中同一作品', capEn: 'Multilingual alias search across remote sources at once', w: 640, h: 1138, cleanT: 0.6 },
  'find-filter':      { zh: '筛选', en: 'Filter',      capZh: '按题材、连载状态与原站多标签精准筛选', capEn: 'Filter by genre, completion status, and source tags', w: 640, h: 1138, cleanT: 0.6 },
  'sources':          { zh: '书源', en: 'Sources',     capZh: '40+ 远端 v6 热更新书源，兼容 Venera .js 与 Legado JSON', capEn: '40+ hot-updated v6 sources, Venera .js & Legado JSON', w: 640, h: 1138, cleanT: 0.5 },
  'novel-sim3d':      { zh: '仿真', en: '3D Curl',     capZh: '3D 仿真卷页，跟手自然弯折零闪帧', capEn: 'Flicker-free 3D page curl that follows your finger', w: 640, h: 1138, cleanT: 0.05 },
  'novel-cover':      { zh: '覆盖', en: 'Cover',       capZh: '新页覆盖旧页，节奏利落干脆', capEn: 'Crisp cover-slide page turn', w: 640, h: 1138, cleanT: 0.1 },
  'novel-slide':      { zh: '平移', en: 'Slide',       capZh: '左右平滑平移翻页', capEn: 'Smooth horizontal slide turn', w: 640, h: 1138, cleanT: 0.1 },
  'novel-scroll':     { zh: '滚动', en: 'Scroll',      capZh: '上下无间断连续滚动阅读', capEn: 'Continuous vertical scroll reading', w: 640, h: 1138, cleanT: 0.2 },
  'novel-fade':       { zh: '淡入', en: 'Fade',        capZh: '柔和淡入淡出，夜间阅读不刺眼', capEn: 'Soft crossfade gentle on night eyes', w: 640, h: 1138, cleanT: 0.1 },
  'novel-touch':      { zh: '点击区', en: 'Tap Zones', capZh: '自定义屏幕点击区域与单手操作逻辑', capEn: 'Customizable tap zones for one-handed reading', w: 640, h: 1138, cleanT: 0.2 },
  'novel-type':       { zh: '排版', en: 'Typography',  capZh: 'EPUB 自定义 CSS、竖排排版与字距段距精调', capEn: 'Custom EPUB CSS, vertical tategaki, and fine spacing', w: 640, h: 1138, cleanT: 0.3 },
  'novel-tts':        { zh: '听书', en: 'Listen',      capZh: 'Edge TTS 自然人声后台持续朗读', capEn: 'Edge TTS narration that keeps playing in background', w: 640, h: 1138, cleanT: 0.4 },
  'novel-bookmark':   { zh: '书签', en: 'Bookmarks',   capZh: '书签、段落高亮与批注即时定位', capEn: 'Instant bookmarks, highlights, and notes', w: 640, h: 1138, cleanT: 0.3 },
  'comic-webtoon':    { zh: '条漫', en: 'Webtoon',     capZh: '竖向无缝条漫滚动与预加载', capEn: 'Seamless vertical webtoon strip reading', w: 640, h: 1138, cleanT: 0.2 },
  'comic-spread':     { zh: '双页', en: 'Spread',      capZh: '跨页大图自动拼接与日漫右向左顺序', capEn: 'Automatic double-page spreads in manga order', w: 1136, h: 640, cleanT: 0.3 },
  'comic-single':     { zh: '单页', en: 'Single',      capZh: '单页专注浏览与高清缓存', capEn: 'Crisp single-page manga viewing', w: 640, h: 1138, cleanT: 0.2 },
  'comic-seamless':   { zh: '无缝', en: 'Seamless',    capZh: '消除跨页白边与章节切换断层', capEn: 'Continuous chapter transitions without white seams', w: 640, h: 1138, cleanT: 0.2 },
  'comic-magnet':     { zh: '磁吸', en: 'Magnetic',    capZh: '自动磁吸对齐分镜与跨页边缘', capEn: 'Magnetic panel and edge snapping', w: 640, h: 1138, cleanT: 0.2 },
  'comic-zoom':       { zh: '缩放', en: 'Zoom',        capZh: '双指无级放大与分镜局部细节检视', capEn: 'Fluid pinch-zoom for fine line-art inspection', w: 1136, h: 640, cleanT: 0.3 },
  'stats':            { zh: '统计', en: 'Stats',       capZh: '阅读日历与每日阅读时长轨迹记录', capEn: 'Reading calendar and daily duration tracking', w: 640, h: 1138, cleanT: 0.5 },
  'god':              { zh: '神回', en: 'Hall of Fame',capZh: '为打动你的章节打分，收录神回排行榜', capEn: 'Rate standout chapters into your Hall of Fame', w: 640, h: 1138, cleanT: 0.4 },
  'theme':            { zh: '主题', en: 'Themes',      capZh: '5 种 PaperCrystal 矿物墨主题一键切换', capEn: '5 PaperCrystal mineral-ink themes', w: 640, h: 1138, cleanT: 0.4 },
  'render-bg':        { zh: '纸张', en: 'Paper',       capZh: '自定义纸张肌理与背景渲染效果', capEn: 'Custom paper texture and background rendering', w: 640, h: 1138, cleanT: 0.4 },
  'offline':          { zh: '离线', en: 'Offline',     capZh: '批量离线缓存队列，无网照样畅读', capEn: 'Batch offline download queue for reading anywhere', w: 640, h: 1138, cleanT: 0.4 },
  'backup':           { zh: '备份', en: 'Backup',      capZh: 'WebDAV 云同步、完整快照与便携 .ciallo 存档', capEn: 'WebDAV cloud sync, snapshots & portable .ciallo archive', w: 640, h: 1138, cleanT: 0.4 },
  'transfer-send':    { zh: '互传', en: 'Transfer',    capZh: '局域网 / Wi-Fi Direct 加密直传，整库秒迁新机', capEn: 'Encrypted LAN / Wi-Fi Direct device-to-device migration', w: 640, h: 1138, cleanT: 0.3 },
  'transfer-receive': { zh: '接收', en: 'Receive',     capZh: '校验合并书架与进度，零隐私外泄', capEn: 'Verified shelf merge with zero cloud exposure', w: 640, h: 1138, cleanT: 1.4 },
};

export function clamp(v, lo, hi) { return v < lo ? lo : v > hi ? hi : v; }
export function smoothstep(e0, e1, x) { const t = clamp((x - e0) / (e1 - e0 || 1e-6), 0, 1); return t * t * (3 - 2 * t); }
export function samplePiecewise(knots, x) {
  if (x <= knots[0][0]) return knots[0][1];
  for (let i = 1; i < knots.length; i++) {
    const [x0, y0] = knots[i - 1], [x1, y1] = knots[i];
    if (x <= x1) return y0 + (y1 - y0) * ((x - x0) / (x1 - x0 || 1e-6));
  }
  return knots[knots.length - 1][1];
}
export function sampleInverse(knots, yTarget) {
  if (yTarget <= knots[0][1]) return knots[0][0];
  for (let i = 1; i < knots.length; i++) {
    const [x0, y0] = knots[i - 1], [x1, y1] = knots[i];
    if (yTarget <= y1) return x0 + (x1 - x0) * ((yTarget - y0) / (y1 - y0 || 1e-6));
  }
  return knots[knots.length - 1][0];
}
export function sampleSmoothCurve(knots, x) {
  if (x <= knots[0][0]) return knots[0][1];
  for (let i = 1; i < knots.length; i++) {
    const [x0, y0] = knots[i - 1], [x1, y1] = knots[i];
    if (x <= x1) return y0 + (y1 - y0) * smoothstep(x0, x1, x);
  }
  return knots[knots.length - 1][1];
}
export function getActForFrame(f) {
  for (let i = 0; i < ACTS.length; i++) if (f <= ACTS[i].end) return ACTS[i];
  return ACTS[ACTS.length - 1];
}
export function getBlendedCameraParams(f) {
  const act = getActForFrame(f);
  const idx = act.index;
  const next = ACTS[Math.min(idx + 1, ACTS.length - 1)];
  const blend = idx < ACTS.length - 1 ? smoothstep(act.end - 12, act.end, f) : 0;
  return {
    act,
    vp: [act.vp[0] + (next.vp[0] - act.vp[0]) * blend, act.vp[1] + (next.vp[1] - act.vp[1]) * blend],
    k: act.k + (next.k - act.k) * blend,
    rho: act.rho + (next.rho - act.rho) * blend,
    light: [act.light[0] + (next.light[0] - act.light[0]) * blend, act.light[1] + (next.light[1] - act.light[1]) * blend],
    puddleHorizon: act.puddleHorizon + (next.puddleHorizon - act.puddleHorizon) * blend,
  };
}
