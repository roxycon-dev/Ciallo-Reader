// Ciallo Reader v16 — Native 640×1138 Super-Sampled Homography & >= 280px Sharpness Floor
// Chrome rasterizes each pane at its REAL native video size (640×1138 / 1136×640)
// and strictly downsamples through a SINGLE matrix3d transform — razor-sharp UI text!

import { smoothstep } from './acts.js';

export function f2v(fx, fy, vw = window.innerWidth, vh = window.innerHeight) {
  const s = Math.max(vw / 1920, vh / 1080);
  return [
    fx * 1920 * s + (vw - 1920 * s) * 0.5,
    fy * 1080 * s + (vh - 1080 * s) * 0.5,
  ];
}

export function quadToMatrix3d(w, h, q) {
  const [[x0, y0], [x1, y1], [x2, y2], [x3, y3]] = q;
  const dx1 = x1 - x2, dx2 = x3 - x2, dy1 = y1 - y2, dy2 = y3 - y2;
  const sx = x0 - x1 + x2 - x3, sy = y0 - y1 + y2 - y3;
  const den = dx1 * dy2 - dx2 * dy1;
  if (Math.abs(den) < 1e-9) return 'none';
  const g = (sx * dy2 - dx2 * sy) / den;
  const k = (dx1 * sy - sx * dy1) / den;
  const a = x1 - x0 + g * x1;
  const b = x3 - x0 + k * x3;
  const d = y1 - y0 + g * y1;
  const e = y3 - y0 + k * y3;
  return `matrix3d(${(a / w).toFixed(6)},${(d / w).toFixed(6)},0,${(g / w).toFixed(8)},${(b / h).toFixed(6)},${(e / h).toFixed(6)},0,${(k / h).toFixed(8)},0,0,1,0,${x0.toFixed(2)},${y0.toFixed(2)},0,1)`;
}

export function placeQuadF(el, quadF, vw = window.innerWidth, vh = window.innerHeight) {
  if (!el) return;
  const w = el.offsetWidth || 640;
  const h = el.offsetHeight || 1138;
  const pts = quadF.map(([fx, fy]) => f2v(fx, fy, vw, vh));
  el.style.transformOrigin = '0 0';
  el.style.transform = quadToMatrix3d(w, h, pts);
}

// Compute a single crisp matrix3d transform for foreground tilted devices (NO stacked rotateX/Y/Z!)
export function placeDevicePx(el, rightMarginPx, topPx, targetW, rotZDeg = 0, mirrorLeft = false, vw = window.innerWidth) {
  if (!el) return;
  const w = el.offsetWidth || 640;
  const h = el.offsetHeight || 1138;
  const dpr = window.devicePixelRatio || 1;
  const s = targetW / w;
  const targetH = h * s;
  const cx = mirrorLeft ? (rightMarginPx + targetW * 0.5) : (vw - rightMarginPx - targetW * 0.5);
  const cy = topPx + targetH * 0.5;
  const rad = (rotZDeg * Math.PI) / 180;
  const cos = Math.cos(rad) * s;
  const sin = Math.sin(rad) * s;
  const x0 = Math.round((cx - (w * 0.5) * cos + (h * 0.5) * sin) * dpr) / dpr;
  const y0 = Math.round((cy - (w * 0.5) * sin - (h * 0.5) * cos) * dpr) / dpr;
  el.style.transformOrigin = '0 0';
  el.style.transform = `matrix3d(${cos.toFixed(6)},${sin.toFixed(6)},0,0,${(-sin).toFixed(6)},${cos.toFixed(6)},0,0,0,0,1,0,${x0},${y0},0,1)`;
}

export function lerpQuad(qA, qB, t) {
  return qA.map((pt, i) => [pt[0] + (qB[i][0] - pt[0]) * t, pt[1] + (qB[i][1] - pt[1]) * t]);
}

export function sampleQuadTrack(track, frame) {
  if (frame <= track[0].f) return track[0].q;
  for (let i = 1; i < track.length; i++) {
    if (frame <= track[i].f) return lerpQuad(track[i - 1].q, track[i].q, smoothstep(track[i - 1].f, track[i].f, frame));
  }
  return track[track.length - 1].q;
}

export const KEEP_CLEAR = {
  f158_column: [0.30, 0.00, 0.47, 1.00],
  f228_monalisa: [0.40, 0.17, 0.62, 0.78],
  f228_sunflowers: [0.80, 0.30, 0.92, 0.70],
  f265_athens: [0.00, 0.18, 0.23, 0.78],
  f265_starry: [0.53, 0.26, 0.77, 0.74],
  f265_wave: [0.89, 0.30, 1.00, 0.70],
};

// Desktop quads enlarged cleanly to satisfy Opus 5.5's >= 280 CSS px sharpness floor!
export const STELE_QUAD_F = [
  { f: 140, q: [[0.556, 0.195], [0.742, 0.195], [0.742, 0.742], [0.556, 0.742]] },
  { f: 158, q: [[0.560, 0.192], [0.746, 0.192], [0.746, 0.740], [0.560, 0.740]] },
  { f: 185, q: [[0.555, 0.188], [0.748, 0.188], [0.748, 0.744], [0.555, 0.744]] },
];

// Act III (f228): Strictly between Mona Lisa (0.40..0.62) & Sunflowers (0.80..0.92), matching wall slope!
export const GALLERY_ACT3_QUAD_F = [
  { f: 186, q: [[0.623, 0.214], [0.793, 0.242], [0.793, 0.706], [0.623, 0.730]] },
  { f: 228, q: [[0.623, 0.210], [0.794, 0.240], [0.794, 0.706], [0.623, 0.732]] },
  { f: 245, q: [[0.622, 0.208], [0.793, 0.238], [0.793, 0.706], [0.622, 0.732]] },
];

// Act IV-A (f265): Strictly inside blank teal wall left of Starry Night!
export const GALLERY_ACT4_QUAD_F = [
  { f: 246, q: [[0.278, 0.090], [0.464, 0.082], [0.464, 0.576], [0.278, 0.584]] },
  { f: 265, q: [[0.278, 0.088], [0.464, 0.080], [0.464, 0.574], [0.278, 0.582]] },
  { f: 310, q: [[0.278, 0.088], [0.464, 0.080], [0.464, 0.574], [0.278, 0.582]] },
];

// Act V (f396): Propped walnut desk phone (~300px wide, crisp frontal!)
export const DESK_DEVICE_QUAD_F = [
  { f: 376, q: [[0.300, 0.300], [0.488, 0.300], [0.492, 0.795], [0.296, 0.795]] },
  { f: 396, q: [[0.302, 0.296], [0.490, 0.296], [0.494, 0.792], [0.298, 0.792]] },
  { f: 415, q: [[0.304, 0.294], [0.492, 0.294], [0.496, 0.790], [0.300, 0.790]] },
];

export function actEnvelope(frame, fadeInStart, fullStart, fullEnd, fadeOutEnd) {
  if (frame <= fadeInStart || frame >= fadeOutEnd) return 0;
  if (frame < fullStart) return smoothstep(fadeInStart, fullStart, frame);
  if (frame > fullEnd) return 1 - smoothstep(fullEnd, fadeOutEnd, frame);
  return 1;
}
