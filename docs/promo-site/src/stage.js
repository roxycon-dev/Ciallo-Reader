// Ciallo Reader v15 — Photoreal Shinkai Rain, Frame-Space Wet-Plaza SDF & Smooth Tidewater Engine
// Implements Claude Opus 5.5 v15-spec.md §4 (Zero fake rings, zero tree reflection, zero wireframe ovals!)

import {
  MAX_FRAME,
  DESKTOP_SCROLL_KNOTS,
  MOBILE_SCROLL_KNOTS,
  TWILIGHT_LIGHT,
  TWILIGHT_DARK,
  MOBILE_FOCAL_X,
  clamp,
  smoothstep,
  samplePiecewise,
  sampleInverse,
  sampleSmoothCurve,
  getBlendedCameraParams,
} from './data/acts.js';
import { ATLAS_W, ATLAS_H, ATLAS_STRIDE, ATLAS_FRAMES, ATLAS_B64 } from './data/atlas.js';

const TAU = Math.PI * 2;
const MAX_TEXT_RECTS = 8;

// Decode base64 RGB atlas once
let atlasBytes = null;
function getAtlasBytes() {
  if (atlasBytes) return atlasBytes;
  const bin = atob(ATLAS_B64);
  const out = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
  atlasBytes = out;
  return out;
}

const FRAME_CELL_COUNT = ATLAS_W * ATLAS_H * 3;
const interpolatedAtlas = new Uint8Array(ATLAS_W * ATLAS_H * 4);

function updateInterpolatedAtlas(framePos) {
  const bytes = getAtlasBytes();
  const idxF = clamp(framePos / ATLAS_STRIDE, 0, ATLAS_FRAMES - 1);
  const i0 = Math.floor(idxF);
  const i1 = Math.min(i0 + 1, ATLAS_FRAMES - 1);
  const t = idxF - i0;
  const base0 = i0 * FRAME_CELL_COUNT;
  const base1 = i1 * FRAME_CELL_COUNT;
  for (let p = 0; p < ATLAS_W * ATLAS_H; p++) {
    const o3 = p * 3;
    const o4 = p * 4;
    interpolatedAtlas[o4] = bytes[base0 + o3] + (bytes[base1 + o3] - bytes[base0 + o3]) * t;
    interpolatedAtlas[o4 + 1] = bytes[base0 + o3 + 1] + (bytes[base1 + o3 + 1] - bytes[base0 + o3 + 1]) * t;
    interpolatedAtlas[o4 + 2] = bytes[base0 + o3 + 2] + (bytes[base1 + o3 + 2] - bytes[base0 + o3 + 2]) * t;
    interpolatedAtlas[o4 + 3] = 255;
  }
}

export function sampleAtlasLuminance(framePos, nx, ny) {
  const bytes = getAtlasBytes();
  const idx = clamp(Math.round(framePos / ATLAS_STRIDE), 0, ATLAS_FRAMES - 1);
  const cx = clamp(Math.round(nx * (ATLAS_W - 1)), 0, ATLAS_W - 1);
  const cy = clamp(Math.round(ny * (ATLAS_H - 1)), 0, ATLAS_H - 1);
  const off = idx * FRAME_CELL_COUNT + (cy * ATLAS_W + cx) * 3;
  return {
    lum: bytes[off] / 255,
    sky: bytes[off + 1] / 255,
    lamp: bytes[off + 2] / 255,
  };
}

function hexToRgbNorm(hex) {
  const m = String(hex || '#7FD3FF').replace('#', '').match(/^([0-9a-f]{2})([0-9a-f]{2})([0-9a-f]{2})$/i);
  if (!m) return [0.5, 0.83, 1.0];
  return [parseInt(m[1], 16) / 255, parseInt(m[2], 16) / 255, parseInt(m[3], 16) / 255];
}

// =========================================================================
// GLSL SHADERS (Opus 5.5 §4 Photoreal Shinkai Rain & Frame-Space Wet Plaza)
// =========================================================================

const QUAD_VS = `#version 300 es
precision highp float;
out vec2 vUv;
void main() {
  vec2 pos = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2);
  vUv = vec2(pos.x, 1.0 - pos.y);
  gl_Position = vec4(pos * 2.0 - 1.0, 0.0, 1.0);
}`;

const COMMON_GLSL = `
float hash12(vec2 p) {
  vec3 p3 = fract(vec3(p.xyx) * 0.1031);
  p3 += dot(p3, p3.yzx + 33.33);
  return fract((p3.x + p3.y) * p3.z);
}
vec3 hash33(vec3 p) {
  p = fract(p * vec3(0.1031, 0.1030, 0.0973));
  p += dot(p, p.yxz + 33.33);
  return fract((p.xxy + p.yxx) * p.zyx);
}
float hash21(vec2 p) {
  p = fract(p * vec2(123.34, 456.21));
  p += dot(p, p + 45.32);
  return fract(p.x * p.y);
}
float vnoise(vec2 p) {
  vec2 i = floor(p);
  vec2 f = fract(p);
  f = f * f * (3.0 - 2.0 * f);
  return mix(
    mix(hash12(i), hash12(i + vec2(1.0, 0.0)), f.x),
    mix(hash12(i + vec2(0.0, 1.0)), hash12(i + vec2(1.0, 1.0)), f.x),
    f.y
  );
}
vec3 sat(vec3 c, float s) {
  float l = dot(c, vec3(0.2126, 0.7152, 0.0722));
  return mix(vec3(l), c, s);
}

// Convert viewport UV [0..1] (top-left origin) -> normalized 1920x1080 frame coords
vec2 screenToFrame(vec2 suv, vec2 view) {
  float s = max(view.x / 1920.0, view.y / 1080.0);
  vec2 size = vec2(1920.0, 1080.0) * s;
  vec2 off = (view - size) * 0.5;
  return (suv * view - off) / size;
}

// 3-layer Makoto Shinkai slanted rain streaks (~12.6 deg)
float rainLayer(vec2 s, vec2 view, float t, float scale, float speed, float len, float seed) {
  float asp = view.x / max(view.y, 1.0);
  vec2 p = mat2(0.976, -0.218, 0.218, 0.976) * (s * vec2(asp, 1.0));
  p *= scale;
  p.y -= t * speed;
  vec2 q = vec2(p.x, p.y / len);
  vec2 c = floor(q);
  vec2 fr = fract(q);
  float h = fract(sin(dot(c + seed, vec2(127.1, 311.7))) * 43758.5453);
  float x = abs(fr.x - (0.20 + 0.60 * fract(h * 13.1)));
  return step(0.87, h) * smoothstep(0.032, 0.0, x) * smoothstep(0.0, 0.25, fr.y) * smoothstep(1.0, 0.55, fr.y);
}
vec3 applyShinkaiRain(vec2 s, vec2 view, float t, vec3 col, float tw, float amt) {
  if (amt < 0.01) return col;
  float r = rainLayer(s, view, t, 19.0, 1.45, 6.2, 1.0) * 0.095
          + rainLayer(s, view, t, 34.0, 2.05, 8.0, 2.0) * 0.065
          + rainLayer(s, view, t, 58.0, 2.75, 10.0, 3.0) * 0.042;
  float luma = dot(col, vec3(0.2126, 0.7152, 0.0722));
  // Subtle in bright clouds, glints gracefully against dark hill/brick/dusk!
  float vis = 1.0 - 0.72 * luma;
  vec3 tint = mix(vec3(0.86, 0.92, 1.0), vec3(1.0, 0.85, 0.68), tw);
  return col + r * vis * tint * amt;
}

// Starfield strictly masked away from dense opaque bright cumulus clouds!
vec3 starField(vec2 uv, float t, float nightAmt) {
  vec3 col = vec3(0.0);
  for (int L = 0; L < 2; L++) {
    float scale = 58.0 + float(L) * 48.0;
    vec2 g = uv * vec2(scale * 1.77, scale) + float(L) * 19.7;
    vec2 id = floor(g);
    vec2 f = fract(g) - 0.5;
    float rnd = hash21(id);
    if (rnd > 0.90 - float(L) * 0.02) {
      vec2 jitter = (vec2(hash12(id + 3.1), hash12(id + 7.7)) - 0.5) * 0.55;
      float d = length(f - jitter);
      float tw = 0.60 + 0.40 * sin(t * (1.8 + rnd * 3.0) + rnd * 62.8);
      float s = smoothstep(0.10, 0.0, d) * tw;
      vec3 tint = mix(vec3(0.75, 0.86, 1.0), vec3(1.0, 0.90, 0.76), fract(rnd * 13.7));
      col += tint * s;
    }
  }
  vec2 mw = uv - vec2(0.5, 0.24);
  float band = exp(-pow((mw.y - mw.x * 0.48) * 5.2, 2.0));
  float neb = vnoise(uv * 6.0 + vec2(0.0, t * 0.008));
  col += mix(vec3(0.09, 0.14, 0.36), vec3(0.42, 0.30, 0.68), neb) * band * 0.62;
  return col * nightAmt;
}

vec3 shootingStars(vec2 uv, float t, float nightAmt, float cometAmt) {
  vec3 outC = vec3(0.0);
  float period = 11.5;
  float slot = floor(t / period);
  float lt = mod(t, period);
  if (lt < 1.35) {
    float p = lt / 1.35;
    vec2 start = vec2(0.15 + hash12(vec2(slot, 1.7)) * 0.65, 0.05 + hash12(vec2(slot, 4.3)) * 0.16);
    vec2 dir = normalize(vec2(0.85, 0.48));
    vec2 head = start + dir * (p * 0.42);
    vec2 d = uv - head;
    float along = dot(d, -dir);
    float perp = abs(dot(d, vec2(-dir.y, dir.x)));
    if (along > 0.0 && along < 0.20) {
      outC += vec3(0.88, 0.95, 1.0) * exp(-along * 22.0) * exp(-perp * 480.0) * sin(p * 3.14159) * 1.6 * nightAmt;
    }
  }
  if (cometAmt > 0.01) {
    float ct = mod(t * 0.075, 1.0);
    vec2 head = mix(vec2(0.28, 0.38), vec2(0.72, 0.56), ct);
    vec2 dir = normalize(vec2(0.44, 0.18));
    vec2 d = uv - head;
    float along = dot(d, -dir);
    float perp = dot(d, vec2(-dir.y, dir.x));
    if (along > -0.015 && along < 0.26) {
      float core = exp(-length(d) * 58.0);
      float tailA = exp(-max(along, 0.0) * 11.0) * exp(-abs(perp - along * 0.09) * 190.0);
      float tailB = exp(-max(along, 0.0) * 13.0) * exp(-abs(perp + along * 0.13) * 170.0);
      float env = smoothstep(0.0, 0.15, ct) * (1.0 - smoothstep(0.85, 1.0, ct));
      outC += (vec3(1.0, 0.96, 0.92) * core * 2.0 + vec3(0.45, 0.85, 1.0) * tailA + vec3(1.0, 0.62, 0.78) * tailB) * cometAmt * env;
    }
  }
  return outC;
}
`;

// Full HTTP WebGL2 Fragment Shader
const STAGE_FS = `#version 300 es
precision highp float;
in vec2 vUv;
out vec4 fragColor;

uniform sampler2D uFrameA;
uniform sampler2D uFrameB;
uniform sampler2D uAtlas;
uniform vec2 uRes;
uniform vec2 uViewCss;
uniform float uSub;
uniform float uFrame;
uniform float uTwilight;
uniform float uTime;
uniform float uVel;
uniform vec2 uVP;
uniform float uK;
uniform float uRho;
uniform vec2 uLight;
uniform vec3 uBreath;
uniform float uHorizon;
uniform float uDarkroom;
uniform float uLampFlicker;
uniform float uPearlFlare;
uniform float uOculusAmt;
uniform float uRayTaps;
uniform float uReduced;
uniform vec3 uAccent;
uniform vec4 uTextRects[${MAX_TEXT_RECTS}];
uniform float uTextPol[${MAX_TEXT_RECTS}];

${COMMON_GLSL}

// Exact 8-vertex wet stone courtyard polygon in F-coords (x:0.04..0.46, y:0.74..0.99)
float sdPlaza(vec2 p) {
  const int N = 8;
  vec2 PLAZA[8] = vec2[8](
    vec2(0.04, 0.99), vec2(0.04, 0.80), vec2(0.12, 0.765), vec2(0.26, 0.74),
    vec2(0.38, 0.745), vec2(0.46, 0.79), vec2(0.46, 0.99), vec2(0.25, 0.995)
  );
  float d = dot(p - PLAZA[0], p - PLAZA[0]);
  float s = 1.0;
  for (int i = 0, j = 7; i < 8; j = i, i++) {
    vec2 e = PLAZA[j] - PLAZA[i];
    vec2 w = p - PLAZA[i];
    vec2 b = w - e * clamp(dot(w, e) / max(dot(e, e), 1e-6), 0.0, 1.0);
    d = min(d, dot(b, b));
    bvec3 c = bvec3(p.y >= PLAZA[i].y, p.y < PLAZA[j].y, e.x * w.y > e.y * w.x);
    if (all(c) || all(not(c))) s = -s;
  }
  return s * sqrt(d);
}

// Perspective ground-plane micro-ripples (normal perturbation ONLY — zero drawn concentric rings!)
vec2 toGround(vec2 f) {
  float z = 1.0 / max(f.y - uHorizon, 0.03);
  return vec2((f.x - 0.5) * z * 1.78, z);
}
vec2 rippleNormal(vec2 g, float t) {
  const float CELL = 0.30;
  vec2 n = vec2(0.0);
  for (int i = -1; i <= 1; i++) {
    for (int j = -1; j <= 1; j++) {
      vec2 cell = floor(g / CELL) + vec2(float(i), float(j));
      vec3 h = hash33(vec3(cell, 7.0));
      float tt = fract(t / (1.3 + h.z * 0.9) + h.x);
      vec2 d = g - (cell + 0.2 + 0.6 * h.xy) * CELL;
      float r = length(d);
      float x = r - tt * CELL * 0.85;
      float w = sin(x * 52.0) * (1.0 - tt) * (1.0 - tt) * exp(-x * x * 95.0);
      n += (r > 1e-4 ? d / r : vec2(0.0)) * w;
    }
  }
  return n * 0.32;
}

vec2 warpUV(vec2 uv, vec2 vp, float s, float r) {
  vec2 d = uv - vp;
  float cr = cos(r), sr = sin(r);
  d = mat2(cr, -sr, sr, cr) * d;
  return vp + d / s;
}

vec3 coverSample(sampler2D tex, vec2 uv) {
  return texture(tex, clamp(uv, 0.001, 0.999)).rgb;
}

vec3 sampleFramePair(vec2 fUv, float w, float blurAmt) {
  if (blurAmt < 0.0005) {
    return mix(coverSample(uFrameA, fUv), coverSample(uFrameB, fUv), w);
  }
  vec2 dir = (fUv - uVP) * blurAmt;
  vec3 acc = vec3(0.0);
  for (int i = 0; i < 4; i++) {
    float o = float(i) / 3.0 - 0.5;
    acc += mix(coverSample(uFrameA, fUv + dir * o), coverSample(uFrameB, fUv + dir * o), w);
  }
  return acc * 0.25;
}

void main() {
  vec2 suv = vUv;
  vec2 fUv = screenToFrame(suv, uViewCss);

  // Subtle Steadicam breath + velocity speed punch
  float speedPunch = 1.0 + 0.018 * tanh(abs(uVel) / 30.0);
  vec2 pUv = warpUV(fUv, uVP, (1.0 + uBreath.z) * speedPunch, 0.0) + uBreath.xy;

  // Sub-frame vanishing-point zoom-warp blend
  float t = uSub;
  float w = t * t * (3.0 - 2.0 * t);
  float blurAmt = clamp(abs(uVel) * 0.0014, 0.0, 0.022) * (1.0 - uReduced);
  vec3 c = mix(
    sampleFramePair(warpUV(pUv, uVP, 1.0 + uK * t, -uRho * t), w, blurAmt),
    sampleFramePair(warpUV(pUv, uVP, 1.0 / (1.0 + uK * (1.0 - t)), uRho * (1.0 - t)), w, blurAmt),
    0.5
  );

  // Photoreal wet stone courtyard reflection & micro-ripples (Act I ONLY, strictly inside PLAZA!)
  float extAmt = 1.0 - smoothstep(68.0, 96.0, uFrame);
  if (extAmt > 0.01 && fUv.y > 0.72 && fUv.x > 0.02 && fUv.x < 0.49) {
    float m = (1.0 - smoothstep(-0.014, 0.005, sdPlaza(fUv))) * extAmt;
    // Vegetation gate: green lawn/trees NEVER ripple!
    float veg = smoothstep(0.035, 0.13, c.g - max(c.r, c.b));
    m *= (1.0 - veg);
    if (m > 0.004 && uReduced < 0.5) {
      vec2 n = rippleNormal(toGround(fUv), uTime);
      vec2 disp = clamp(n * 2.5 / max(uViewCss, vec2(1.0)), vec2(-0.003), vec2(0.003));
      vec2 rUV = vec2(fUv.x, 2.0 * 0.742 - fUv.y) + disp;
      vec3 refl = coverSample(uFrameA, rUV);
      float fres = mix(0.18, 0.52, smoothstep(0.99, 0.74, fUv.y)) + 0.14 * uTwilight;
      vec3 wet = c * vec3(0.84, 0.87, 0.92);
      vec3 pCol = mix(wet, wet * 0.72 + refl * 0.44, fres);
      vec2 L = normalize(mix(vec2(0.6, -0.8), vec2(-0.3, -0.95), uTwilight));
      pCol += smoothstep(0.24, 0.40, dot(n, L)) * 0.14 * mix(vec3(1.0, 0.97, 0.90), vec3(1.0, 0.82, 0.56), uTwilight);
      c = mix(c, pCol, m);
    }
  }

  vec3 atlas = texture(uAtlas, suv).rgb;
  float skyMask = atlas.g;
  float lampMask = atlas.b;
  float L = dot(c, vec3(0.2126, 0.7152, 0.0722));
  float pxBlue = smoothstep(-0.04, 0.22, c.b - c.r * 0.65);
  float cloudOpaque = smoothstep(0.66, 0.92, L) * (1.0 - pxBlue);
  float clearSky = clamp(skyMask * smoothstep(0.24, 0.66, L) * (1.0 - cloudOpaque * 0.92), 0.0, 1.0);

  // Banker lamp gentle flicker in Act V
  c *= mix(1.0, uLampFlicker, clamp(lampMask * 1.4, 0.0, 1.0));

  // Continuous uTwilight spectral relighting across ALL 480 frames (ZERO frame-0 jump!)
  float T = clamp(uTwilight, 0.0, 1.0);
  vec3 noon = sat(c, 1.12) + vec3(-0.010, 0.010, 0.032) * (1.0 - L);
  vec3 magic = mix(c * vec3(0.74, 0.60, 1.06), c * vec3(1.16, 0.89, 0.62), smoothstep(0.20, 0.80, L));
  magic = sat(magic, 1.22);
  vec3 magicSky = mix(vec3(1.00, 0.54, 0.34), vec3(0.32, 0.28, 0.78), clamp(1.0 - suv.y * 1.45, 0.0, 1.0));
  magic = mix(magic, magicSky * (0.58 + 0.72 * L), skyMask * 0.78);

  vec3 graded;
  if (T < 0.5) {
    graded = mix(noon, magic, smoothstep(0.0, 0.5, T));
  } else {
    vec3 night = c * vec3(0.18, 0.23, 0.44);
    float nightSkyBlend = smoothstep(0.50, 0.95, T);
    if (skyMask > 0.03) {
      vec3 skyVoid = mix(vec3(0.025, 0.042, 0.125), vec3(0.055, 0.075, 0.20), smoothstep(0.0, 0.65, suv.y));
      // Stars strictly masked away from bright dense clouds!
      vec3 stars = (starField(suv, uTime, nightSkyBlend) + shootingStars(suv, uTime, nightSkyBlend, uOculusAmt * nightSkyBlend)) * (1.0 - cloudOpaque * 0.88);
      night = mix(night, skyVoid + stars, skyMask * 0.90);
    }
    float warmBoost = smoothstep(0.42, 0.88, L) * smoothstep(0.02, 0.25, c.r - c.b);
    float practical = clamp(lampMask * 1.25 + warmBoost * 0.85, 0.0, 1.0);
    night += c * vec3(1.32, 0.96, 0.64) * practical * 1.45;
    graded = mix(magic, night, smoothstep(0.5, 1.0, T));
  }

  // Subtle volumetric God Rays toward per-act light origin
  int taps = int(clamp(uRayTaps, 6.0, 10.0));
  vec2 deltaRay = (suv - uLight) * (0.72 / float(taps));
  vec2 rayUv = suv;
  float rayAcc = 0.0, rayWeight = 1.0;
  for (int i = 0; i < 10; i++) {
    if (i >= taps) break;
    rayUv -= deltaRay;
    rayAcc += smoothstep(0.52, 0.95, texture(uAtlas, clamp(rayUv, 0.0, 1.0)).r) * rayWeight;
    rayWeight *= 0.92;
  }
  rayAcc /= float(taps);
  float stencil = 0.72 + 0.28 * vnoise(vec2(atan(suv.y - uLight.y, suv.x - uLight.x) * 6.0 + uTime * 0.09, length(suv - uLight) * 4.0));
  vec3 rayColor = mix(vec3(1.0, 0.93, 0.78), vec3(1.0, 0.68, 0.48), smoothstep(0.15, 0.55, T));
  rayColor = mix(rayColor, vec3(0.52, 0.72, 1.0), smoothstep(0.55, 0.95, T));
  graded += rayColor * rayAcc * stencil * mix(0.32, 0.46, uOculusAmt) * (1.0 - smoothstep(0.65, 1.0, T) * 0.48);

  // Act IV Rotunda Optical Darkroom dim
  if (uDarkroom > 0.01) {
    float shaftDist = abs((suv.x - 0.56) * 0.85 + (suv.y - 0.48) * 0.52);
    float inShaft = 1.0 - smoothstep(0.14, 0.42, shaftDist);
    graded *= mix(1.0, mix(0.52, 1.0, inShaft), uDarkroom);
  }

  // CoMix Wave anamorphic flare (soft, never smears text!)
  float viewAsp = uRes.x / max(uRes.y, 1.0);
  vec2 ld = (suv - uLight) * vec2(viewAsp, 1.0);
  float sunBloom = exp(-length(ld) * 4.2) * (0.12 + 0.22 * uOculusAmt + 0.30 * uPearlFlare);
  float streak = exp(-abs(suv.y - uLight.y) * 52.0) * exp(-abs(suv.x - uLight.x) * 3.2) * (0.10 + 0.24 * uPearlFlare + 0.16 * uOculusAmt);
  vec3 flareCol = mix(vec3(1.0, 0.90, 0.72), mix(uAccent, vec3(0.65, 0.86, 1.0), 0.55), smoothstep(0.45, 0.95, T));
  graded += flareCol * (sunBloom + streak);

  // Delicate Shinkai 12.6° slanted rain streaks in Act I exterior!
  if (extAmt > 0.01 && uReduced < 0.5) {
    graded = applyShinkaiRain(suv, uViewCss, uTime, graded, T, extAmt);
  }

  // Subtle exposure dip behind light text anchors
  for (int i = 0; i < ${MAX_TEXT_RECTS}; i++) {
    float pol = uTextPol[i];
    if (abs(pol) < 0.01) continue;
    vec4 tr = uTextRects[i];
    vec2 td = (suv - tr.xy) / max(tr.zw, vec2(0.01));
    float d2 = dot(td, td);
    if (d2 > 4.0) continue;
    float mask = exp(-d2 * 1.15);
    graded *= exp2((pol > 0.0 ? -0.34 : 0.20) * mask);
  }

  // Gentle clear-sky twinkle sparkles (strictly NOT over clouds!)
  if (clearSky > 0.35 && uReduced < 0.5 && T > 0.45) {
    vec2 gCell = floor(suv * vec2(32.0, 18.0));
    vec2 gF = fract(suv * vec2(32.0, 18.0)) - 0.5;
    float gr = hash21(gCell);
    if (gr > 0.90) {
      float pulse = pow(max(0.0, sin(uTime * 2.4 + gr * 40.0)), 12.0);
      float s4 = exp(-abs(gF.x) * 30.0) * exp(-abs(gF.y) * 5.0) + exp(-abs(gF.y) * 30.0) * exp(-abs(gF.x) * 5.0);
      graded += vec3(0.92, 0.96, 1.0) * s4 * pulse * clearSky * 0.28;
    }
  }

  float vig = 1.0 - smoothstep(0.58, 1.38, length((suv - 0.5) * vec2(1.12, 1.05)));
  graded *= mix(0.86, 1.0, vig);

  fragColor = vec4(clamp(graded, 0.0, 1.0), 1.0);
}`;

// Untainted WebGL2 atmospheric overlay for file:/// hybrid mode (NO image uploads!)
const OVERLAY_FS = `#version 300 es
precision highp float;
in vec2 vUv;
out vec4 fragColor;

uniform sampler2D uAtlas;
uniform vec2 uRes;
uniform vec2 uViewCss;
uniform float uFrame;
uniform float uTwilight;
uniform float uTime;
uniform vec2 uLight;
uniform float uPearlFlare;
uniform float uOculusAmt;
uniform float uReduced;
uniform vec3 uAccent;

${COMMON_GLSL}

void main() {
  vec2 suv = vUv;
  vec3 atlas = texture(uAtlas, suv).rgb;
  float sky = atlas.g;
  float T = clamp(uTwilight, 0.0, 1.0);
  vec3 addCol = vec3(0.0);

  float nightAmt = smoothstep(0.48, 0.92, T);
  if (nightAmt > 0.01 && sky > 0.06) {
    addCol += (starField(suv, uTime, nightAmt) + shootingStars(suv, uTime, nightAmt, uOculusAmt * nightAmt)) * sky;
  }

  float extAmt = 1.0 - smoothstep(68.0, 96.0, uFrame);
  if (extAmt > 0.01 && uReduced < 0.5) {
    addCol = applyShinkaiRain(suv, uViewCss, uTime, addCol, T, extAmt * 0.85);
  }

  float viewAsp = uRes.x / max(uRes.y, 1.0);
  float bloom = exp(-length((suv - uLight) * vec2(viewAsp, 1.0)) * 4.5) * (0.10 + 0.18 * uOculusAmt + 0.24 * uPearlFlare);
  addCol += mix(vec3(1.0, 0.90, 0.72), uAccent, 0.35) * bloom;

  fragColor = vec4(clamp(addCol, 0.0, 1.0), clamp(max(addCol.r, max(addCol.g, addCol.b)), 0.0, 0.92));
}`;

// Subtle GPU instanced floating motes & bougainvillea petals
const PARTICLE_VS = `#version 300 es
precision highp float;
uniform float uTime;
uniform float uFrame;
uniform float uTwilight;
uniform vec2 uRes;
uniform vec2 uPointer;
uniform float uReduced;
out vec2 vQuad;
out float vKind;
out float vSeed;
out float vAlpha;

float h1(float n) { return fract(sin(n * 127.1 + 311.7) * 43758.5453); }

void main() {
  float fi = float(gl_InstanceID);
  float s1 = h1(fi + 1.3), s2 = h1(fi + 7.9), s3 = h1(fi + 19.1), s4 = h1(fi + 41.7);
  vec2 corners[6] = vec2[6](vec2(-1,-1), vec2(1,-1), vec2(-1,1), vec2(-1,1), vec2(1,-1), vec2(1,1));
  vec2 q = corners[gl_VertexID];
  vQuad = q; vSeed = s4;

  float t = uTime * mix(1.0, 0.22, uReduced);
  float isOutdoor = 1.0 - smoothstep(105.0, 145.0, uFrame);
  float isOculus = smoothstep(412.0, 448.0, uFrame);
  float isStarry = smoothstep(248.0, 258.0, uFrame) * (1.0 - smoothstep(274.0, 286.0, uFrame));
  vKind = isOculus > 0.5 ? 2.0 : (isOutdoor > 0.5 ? 0.0 : 1.0);

  vec2 pos;
  if (isOutdoor > 0.5) {
    pos = vec2(fract(s1 + t * (0.015 + s4 * 0.02) + sin(t * 0.9 + s1 * 18.0) * 0.04), fract(s2 + t * (0.04 + s3 * 0.04)));
  } else if (isOculus > 0.5) {
    float ang = s1 * 6.28318 + t * (0.42 + s3 * 0.32) + s2 * 2.5;
    float r = mix(0.46, 0.04, fract(s2 + t * (0.06 + s4 * 0.05)));
    pos = vec2(0.5 + cos(ang) * r / (uRes.x / max(uRes.y, 1.0)), 0.49 + sin(ang) * r);
  } else {
    pos = vec2(fract(s1 + sin(t * 0.16 + s4 * 12.0) * 0.05 + t * 0.004), fract(s2 + cos(t * 0.13 + s1 * 14.0) * 0.04 - t * 0.006));
  }

  if (isStarry > 0.01) {
    vec2 dv = pos - vec2(0.65, 0.46);
    float d = length(dv);
    float ang = exp(-d * 4.8) * isStarry * (t * 0.9 + 1.8 / (d + 0.18));
    pos = vec2(0.65, 0.46) + mat2(cos(ang), -sin(ang), sin(ang), cos(ang)) * dv;
  }

  vec2 dp = pos - uPointer;
  float pd = length(dp);
  if (pd < 0.15 && pd > 0.001) pos += normalize(dp) * (0.15 - pd) * 0.14;

  float rot = t * (0.6 + s3 * 1.2) + s1 * 6.28318;
  vec2 rq = mat2(cos(rot), -sin(rot), sin(rot), cos(rot)) * q;
  float sz = vKind < 0.5 ? (3.8 + s3 * 5.0) : (2.2 + s3 * 3.4);
  if (vKind < 0.5) rq.x *= 0.62;

  gl_Position = vec4(pos.x * 2.0 - 1.0 + rq.x * sz * 2.0 / uRes.x, 1.0 - pos.y * 2.0 + rq.y * sz * 2.0 / uRes.y, 0.0, 1.0);
  vAlpha = (0.50 + 0.50 * sin(t * (1.4 + s3 * 2.2) + s4 * 31.4)) * smoothstep(0.0, 0.08, pos.y) * smoothstep(1.0, 0.92, pos.y) * (vKind < 0.5 ? 0.46 : (vKind > 1.5 ? 0.62 : 0.36));
}`;

const PARTICLE_FS = `#version 300 es
precision highp float;
in vec2 vQuad;
in float vKind;
in float vSeed;
in float vAlpha;
out vec4 fragColor;
uniform float uTwilight;
uniform vec3 uAccent;
void main() {
  float d = length(vQuad);
  if (d > 1.0) discard;
  float soft = pow(1.0 - d, 1.9);
  vec3 col = vKind < 0.5
    ? mix(vec3(0.98, 0.56, 0.74), vec3(0.72, 0.40, 0.80), smoothstep(0.35, 0.90, uTwilight))
    : (vKind > 1.5 ? mix(vec3(0.92, 0.96, 1.0), uAccent, 0.38) : vec3(1.0, 0.92, 0.76));
  fragColor = vec4(col * soft * vAlpha, soft * vAlpha);
}`;

function compileShader(gl, type, src) {
  const s = gl.createShader(type);
  gl.shaderSource(s, src);
  gl.compileShader(s);
  if (!gl.getShaderParameter(s, gl.COMPILE_STATUS)) throw new Error(gl.getShaderInfoLog(s) || 'Shader error');
  return s;
}
function linkProgram(gl, vsSrc, fsSrc) {
  const p = gl.createProgram();
  gl.attachShader(p, compileShader(gl, gl.VERTEX_SHADER, vsSrc));
  gl.attachShader(p, compileShader(gl, gl.FRAGMENT_SHADER, fsSrc));
  gl.linkProgram(p);
  if (!gl.getProgramParameter(p, gl.LINK_STATUS)) throw new Error(gl.getProgramInfoLog(p) || 'Link error');
  return p;
}

// =========================================================================
// STAGE CONTROLLER
// =========================================================================

export function createLumographStage({ onFrameUpdate, onReady }) {
  const canvasGL = document.querySelector('.stage-gl');
  const canvas2D = document.querySelector('.stage-2d');
  const posterImg = document.querySelector('.stage-poster');
  const tintMagic = document.querySelector('.stage-tint-magic');
  const tintNight = document.querySelector('.stage-tint-night');
  const waterlineEl = document.querySelector('.tide-waterline');

  const basePrefix = document.documentElement.lang === 'en' ? '../' : './';
  const reducedMotion = window.matchMedia?.('(prefers-reduced-motion: reduce)').matches || false;
  let isMobile = window.innerWidth <= 820 && window.innerHeight > window.innerWidth;
  let isFileMode = window.location.protocol === 'file:';

  const initialTheme = document.documentElement.dataset.theme;
  const prefersDark = window.matchMedia?.('(prefers-color-scheme: dark)').matches || false;
  const initDark = initialTheme ? (initialTheme === 'dark' ? 1 : 0) : (prefersDark ? 1 : 0);

  const state = {
    target: 0, p: 0, v: 0, pDisp: 0, restFactor: 1,
    darkTarget: initDark, darkCur: initDark, dialOffset: 0,
    twilight: initDark ? 0.84 : 0.06,
    pointerX: 0.5, pointerY: 0.5, pointerSmoothX: 0.5, pointerSmoothY: 0.5,
    accent: hexToRgbNorm('#7FD3FF'),
    rayTaps: isMobile ? 6 : 8,
    particleCount: reducedMotion ? 120 : (isMobile ? 160 : 420),
    dprCap: 1.5,
    darkroom: 0,
    firstFrameDrawn: false,
    usingHybrid: isFileMode || isMobile,
  };

  const startTime = performance.now() * 0.001;
  const textRects = new Float32Array(MAX_TEXT_RECTS * 4);
  const textPol = new Float32Array(MAX_TEXT_RECTS);

  // Strict MAX_CONCURRENT = 2 throttled progressive ring cache
  const frameCache = new Map();
  const loadingSet = new Set();
  const desiredUrgent = [];
  const MAX_CACHE = isMobile ? 28 : 36;
  const MAX_CONCURRENT = 2;
  let activeLoads = 0;
  let loadClock = 0;

  function frameUrl(idx) {
    return `${basePrefix}media/cycles/seq/f${String(clamp(idx, 0, MAX_FRAME)).padStart(3, '0')}.webp`;
  }
  function evictCache() {
    if (frameCache.size <= MAX_CACHE) return;
    const sorted = [...frameCache.entries()].sort((a, b) => a[1].lastUsed - b[1].lastUsed);
    for (const [k, entry] of sorted) {
      if (frameCache.size <= MAX_CACHE) break;
      if (Math.abs(k - state.p) < 6 || k === 0 || k === 479) continue;
      if (entry.img && typeof entry.img.close === 'function') { try { entry.img.close(); } catch { /* noop */ } }
      frameCache.delete(k);
    }
  }
  async function loadFrame(idx) {
    idx = clamp(Math.round(idx), 0, MAX_FRAME);
    if (frameCache.has(idx) || loadingSet.has(idx)) return;
    if (activeLoads >= MAX_CONCURRENT) {
      if (!desiredUrgent.includes(idx)) desiredUrgent.unshift(idx);
      if (desiredUrgent.length > 24) desiredUrgent.length = 24;
      return;
    }
    loadingSet.add(idx);
    activeLoads++;
    try {
      const img = new Image();
      img.decoding = 'async';
      img.src = frameUrl(idx);
      await img.decode();
      let asset = img;
      if (!isFileMode && typeof createImageBitmap === 'function') {
        try {
          asset = await createImageBitmap(img, {
            resizeWidth: Math.min(img.naturalWidth || 1920, isMobile ? 640 : 1152),
            resizeQuality: 'medium',
          });
        } catch { asset = img; }
      }
      frameCache.set(idx, { img: asset, lastUsed: ++loadClock });
      evictCache();
    } catch { /* noop */ } finally {
      loadingSet.delete(idx);
      activeLoads--;
    }
  }
  function pumpFrameQueue() {
    if (activeLoads >= MAX_CONCURRENT) return;
    while (desiredUrgent.length > 0 && activeLoads < MAX_CONCURRENT) {
      const next = desiredUrgent.shift();
      if (!frameCache.has(next) && !loadingSet.has(next)) loadFrame(next);
    }
    if (activeLoads >= MAX_CONCURRENT) return;
    const cur = Math.round(state.p);
    const dir = state.v >= 0 ? 1 : -1;
    const priority = [];
    for (let d = 0; d <= 6; d++) priority.push(cur + d * dir, cur - d * dir);
    priority.push(0, 158, 228, 265, 330, 345, 396, 479);
    for (const idx of priority) {
      if (activeLoads >= MAX_CONCURRENT) break;
      if (idx >= 0 && idx <= MAX_FRAME && !frameCache.has(idx) && !loadingSet.has(idx)) loadFrame(idx);
    }
  }
  function getNearestFrame(idx) {
    const cIdx = clamp(idx, 0, MAX_FRAME);
    if (frameCache.has(cIdx)) {
      const e = frameCache.get(cIdx); e.lastUsed = ++loadClock; return { idx: cIdx, img: e.img };
    }
    let bestKey = -1, bestDist = Infinity;
    for (const k of frameCache.keys()) {
      const d = Math.abs(k - cIdx);
      if (d < bestDist) { bestDist = d; bestKey = k; }
    }
    if (bestKey >= 0) {
      const e = frameCache.get(bestKey); e.lastUsed = ++loadClock; return { idx: bestKey, img: e.img };
    }
    return posterImg?.complete && posterImg.naturalWidth > 0 ? { idx: 0, img: posterImg } : null;
  }

  [0, 158, 228, 265, 330, 345, 396, 479].forEach((f) => loadFrame(f));

  // WebGL2 init
  let gl = null, stageProg = null, overlayProg = null, particleProg = null;
  let texA = null, texB = null, texAtlas = null, emptyVao = null;
  let lastTexAIdx = -1, lastTexBIdx = -1, lastAtlasFrame = -999;

  function initWebGL() {
    if (!canvasGL) return false;
    try {
      gl = canvasGL.getContext('webgl2', { alpha: state.usingHybrid, antialias: false, depth: false, stencil: false, powerPreference: 'high-performance', preserveDrawingBuffer: false });
      if (!gl) return false;
      emptyVao = gl.createVertexArray();
      particleProg = linkProgram(gl, PARTICLE_VS, PARTICLE_FS);
      texAtlas = gl.createTexture();
      gl.bindTexture(gl.TEXTURE_2D, texAtlas);
      gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, gl.LINEAR);
      gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAG_FILTER, gl.LINEAR);
      gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE);
      gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE);
      updateInterpolatedAtlas(0);
      gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA, ATLAS_W, ATLAS_H, 0, gl.RGBA, gl.UNSIGNED_BYTE, interpolatedAtlas);
      if (state.usingHybrid) {
        overlayProg = linkProgram(gl, QUAD_VS, OVERLAY_FS);
      } else {
        stageProg = linkProgram(gl, QUAD_VS, STAGE_FS);
        const mk = () => {
          const t = gl.createTexture();
          gl.bindTexture(gl.TEXTURE_2D, t);
          gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, gl.LINEAR);
          gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAG_FILTER, gl.LINEAR);
          gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE);
          gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE);
          return t;
        };
        texA = mk(); texB = mk();
      }
      return true;
    } catch { gl = null; return false; }
  }

  let hasGL = initWebGL();
  const ctx2d = canvas2D ? canvas2D.getContext('2d', { alpha: false }) : null;

  function resize() {
    isMobile = window.innerWidth <= 820 && window.innerHeight > window.innerWidth;
    const dpr = Math.min(window.devicePixelRatio || 1, state.dprCap);
    const w = Math.max(1, Math.round(window.innerWidth * dpr));
    const h = Math.max(1, Math.round(window.innerHeight * dpr));
    if (canvasGL && (canvasGL.width !== w || canvasGL.height !== h)) { canvasGL.width = w; canvasGL.height = h; }
    if (canvas2D && (canvas2D.width !== w || canvas2D.height !== h)) { canvas2D.width = w; canvas2D.height = h; }
    if (gl) gl.viewport(0, 0, w, h);
    document.documentElement.dataset.mode = state.usingHybrid ? (isMobile ? 'tidewater' : 'hybrid') : 'webgl2';
  }
  resize();
  window.addEventListener('resize', resize, { passive: true });

  const uniCache = new WeakMap();
  function uni(prog, name) {
    let m = uniCache.get(prog);
    if (!m) { m = new Map(); uniCache.set(prog, m); }
    if (!m.has(name)) m.set(name, gl.getUniformLocation(prog, name));
    return m.get(name);
  }
  function safeUploadTexture(tex, img) {
    gl.bindTexture(gl.TEXTURE_2D, tex);
    try { gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA, gl.RGBA, gl.UNSIGNED_BYTE, img); return true; }
    catch { state.usingHybrid = true; isFileMode = true; document.documentElement.dataset.mode = isMobile ? 'tidewater' : 'hybrid'; hasGL = initWebGL(); return false; }
  }

  // Smooth blurred Mobile Tidewater reflection (NO wireframe ovals, NO VHS scanline tearing!)
  function renderMobileTidewater(aEntry, bEntry, subW, tNow) {
    if (!ctx2d || !canvas2D || !aEntry) return;
    const w = canvas2D.width;
    const h = canvas2D.height;
    const waterY = Math.round(h * 0.60);
    const reflH = h - waterY;
    const focalX = sampleSmoothCurve(MOBILE_FOCAL_X, state.pDisp);

    const drawTop = (img, alpha) => {
      const iw = img.width || img.naturalWidth || 1920;
      const ih = img.height || img.naturalHeight || 1080;
      const targetAsp = w / waterY;
      let sw = ih * targetAsp, sh = ih;
      if (sw > iw) { sw = iw; sh = iw / targetAsp; }
      const sx = clamp((iw - sw) * focalX, 0, Math.max(0, iw - sw));
      const sy = clamp((ih - sh) * 0.44, 0, Math.max(0, ih - sh));
      ctx2d.save();
      ctx2d.globalAlpha = alpha;
      ctx2d.drawImage(img, sx, sy, sw, sh, 0, 0, w, waterY);
      ctx2d.restore();
    };

    ctx2d.setTransform(1, 0, 0, 1, 0, 0);
    ctx2d.fillStyle = '#091224';
    ctx2d.fillRect(0, 0, w, h);
    drawTop(aEntry.img, 1.0);
    if (bEntry && subW > 0.02) drawTop(bEntry.img, subW);

    // Smooth vertically compressed flipped mirror with subtle blur & deep water tint
    ctx2d.save();
    ctx2d.beginPath();
    ctx2d.rect(0, waterY, w, reflH);
    ctx2d.clip();
    const swayX = reducedMotion ? 0 : Math.sin(tNow * 1.15) * (w * 0.004);
    ctx2d.translate(swayX, waterY * 2);
    ctx2d.scale(1.02, -0.82);
    ctx2d.globalAlpha = 0.56;
    if ('filter' in ctx2d) ctx2d.filter = 'blur(3.2px)';
    ctx2d.drawImage(canvas2D, 0, 0, w, waterY, -w * 0.01, 0, w * 1.02, waterY);
    if ('filter' in ctx2d) ctx2d.filter = 'none';
    ctx2d.restore();

    // Clean deep water Fresnel gradient (crisp dark bed for white screen-blend copy!)
    const grad = ctx2d.createLinearGradient(0, waterY, 0, h);
    grad.addColorStop(0.00, 'rgba(10, 22, 38, 0.28)');
    grad.addColorStop(0.28, 'rgba(8, 16, 30, 0.62)');
    grad.addColorStop(1.00, 'rgba(5, 10, 20, 0.90)');
    ctx2d.fillStyle = grad;
    ctx2d.fillRect(0, waterY, w, reflH);

    // Soft 1px horizontal waterline highlight
    ctx2d.fillStyle = 'rgba(236, 224, 200, 0.42)';
    ctx2d.fillRect(0, waterY, w, Math.max(1.5, h * 0.0018));
  }

  function drawDesktop2D(aEntry, bEntry, subW, cam, tNow) {
    if (!ctx2d || !canvas2D || !aEntry) return;
    const w = canvas2D.width, h = canvas2D.height;
    const breathScale = reducedMotion ? 1.0 : (1.0 + 0.004 * Math.sin(TAU * tNow / 7.5));
    const drawCover = (img, sc, al) => {
      const iw = img.width || img.naturalWidth || 1920;
      const ih = img.height || img.naturalHeight || 1080;
      const va = w / h, ia = iw / ih;
      let sw = iw, sh = ih, sx = 0, sy = 0;
      if (va > ia) { sh = iw / va; sy = (ih - sh) * 0.5; }
      else { sw = ih * va; sx = (iw - sw) * 0.5; }
      ctx2d.save();
      ctx2d.globalAlpha = al;
      ctx2d.setTransform(sc, 0, 0, sc, cam.vp[0] * w * (1 - sc), cam.vp[1] * h * (1 - sc));
      ctx2d.drawImage(img, sx, sy, sw, sh, 0, 0, w, h);
      ctx2d.restore();
    };
    ctx2d.setTransform(1, 0, 0, 1, 0, 0);
    drawCover(aEntry.img, (1 + cam.k * subW) * breathScale, 1.0);
    if (bEntry && subW > 0.02) drawCover(bEntry.img, (1 / (1 + cam.k * (1 - subW))) * breathScale, subW);
  }

  function updateCssTwilightOverlays(T) {
    if (!state.usingHybrid && !isMobile) {
      if (canvas2D) canvas2D.style.filter = 'none';
      if (tintMagic) tintMagic.style.opacity = '0';
      if (tintNight) tintNight.style.opacity = '0';
      return;
    }
    const bright = T < 0.5 ? (1.02 - T * 0.14) : (0.95 - (T - 0.5) * 0.80);
    const satVal = T < 0.5 ? (1.10 + T * 0.24) : (1.22 - (T - 0.5) * 0.36);
    if (canvas2D) canvas2D.style.filter = `brightness(${bright.toFixed(3)}) saturate(${satVal.toFixed(3)})`;
    if (tintMagic) tintMagic.style.opacity = (Math.sin(Math.min(1, T * 2.0) * Math.PI * 0.5) * (1 - smoothstep(0.50, 0.92, T)) * 0.62).toFixed(3);
    if (tintNight) tintNight.style.opacity = (smoothstep(0.45, 1.0, T) * 0.78).toFixed(3);
  }

  function getScrollProgress() {
    const docH = Math.max(1, document.documentElement.scrollHeight - window.innerHeight);
    return clamp(window.scrollY / docH, 0, 1);
  }
  function scrollToFrame(frame) {
    const knots = isMobile ? MOBILE_SCROLL_KNOTS : DESKTOP_SCROLL_KNOTS;
    const prog = sampleInverse(knots, clamp(frame, 0, MAX_FRAME));
    const docH = Math.max(1, document.documentElement.scrollHeight - window.innerHeight);
    window.scrollTo({ top: Math.round(prog * docH), behavior: 'smooth' });
  }
  function jumpToFrameInstant(frame) {
    const knots = isMobile ? MOBILE_SCROLL_KNOTS : DESKTOP_SCROLL_KNOTS;
    const f = clamp(frame, 0, MAX_FRAME);
    const prog = sampleInverse(knots, f);
    const docH = Math.max(1, document.documentElement.scrollHeight - window.innerHeight);
    window.scrollTo(0, Math.round(prog * docH));
    state.target = f; state.p = f; state.pDisp = f; state.v = 0;
    loadFrame(Math.floor(f));
    loadFrame(Math.min(MAX_FRAME, Math.floor(f) + 1));
  }

  let lastTs = performance.now();
  function tick(now) {
    requestAnimationFrame(tick);
    if (document.hidden) return;
    const dt = clamp((now - lastTs) * 0.001, 0.001, 1 / 30);
    lastTs = now;
    const tNow = now * 0.001 - startTime;

    const knots = isMobile ? MOBILE_SCROLL_KNOTS : DESKTOP_SCROLL_KNOTS;
    const scrollProg = getScrollProgress();
    state.target = samplePiecewise(knots, scrollProg);

    if (reducedMotion) {
      state.p = state.target; state.v = 0; state.pDisp = state.p;
    } else {
      const w = isMobile ? 10 : 8;
      state.v += (w * w * (state.target - state.p) - 2 * w * state.v) * dt;
      state.p = clamp(state.p + state.v * dt, 0, MAX_FRAME);
      state.restFactor += ((Math.abs(state.v) < 0.45 ? 1 : 0) - state.restFactor) * (1 - Math.exp(-dt / 0.8));
      state.pDisp = clamp(state.p + state.restFactor * 0.25 * Math.sin(TAU * tNow / 9.0), 0, MAX_FRAME);
    }

    state.darkCur += (state.darkTarget - state.darkCur) * (1 - Math.exp(-dt / 0.40));
    const jLight = sampleSmoothCurve(TWILIGHT_LIGHT, state.pDisp);
    const jDark = sampleSmoothCurve(TWILIGHT_DARK, state.pDisp);
    state.twilight = clamp(jLight + (jDark - jLight) * state.darkCur + state.dialOffset, 0, 1);

    state.pointerSmoothX += (state.pointerX - state.pointerSmoothX) * (1 - Math.exp(-dt / 0.16));
    state.pointerSmoothY += (state.pointerY - state.pointerSmoothY) * (1 - Math.exp(-dt / 0.16));

    const targetDarkroom = smoothstep(316, 324, state.pDisp) * (1 - smoothstep(352, 362, state.pDisp));
    state.darkroom += (targetDarkroom - state.darkroom) * (1 - Math.exp(-dt / 0.25));

    if (waterlineEl) waterlineEl.style.setProperty('--tide-prog', `${(scrollProg * 100).toFixed(2)}%`);

    pumpFrameQueue();

    const baseIdx = Math.floor(state.pDisp);
    const sub = state.pDisp - baseIdx;
    const aEntry = getNearestFrame(baseIdx);
    const bEntry = getNearestFrame(Math.min(baseIdx + 1, MAX_FRAME));
    if (!aEntry || Math.abs(aEntry.idx - baseIdx) > 1) {
      if (!desiredUrgent.includes(baseIdx)) desiredUrgent.unshift(baseIdx);
      if (desiredUrgent.length > 24) desiredUrgent.length = 24;
    }
    const cam = getBlendedCameraParams(state.pDisp);

    if (hasGL && gl && texAtlas && Math.abs(state.pDisp - lastAtlasFrame) > 0.25) {
      lastAtlasFrame = state.pDisp;
      updateInterpolatedAtlas(state.pDisp);
      gl.bindTexture(gl.TEXTURE_2D, texAtlas);
      gl.texSubImage2D(gl.TEXTURE_2D, 0, 0, 0, ATLAS_W, ATLAS_H, gl.RGBA, gl.UNSIGNED_BYTE, interpolatedAtlas);
    }

    const oculusAmt = smoothstep(436, 476, state.pDisp);
    const pearlFlare = Math.sin(clamp((state.pDisp - 172) / 16, 0, 1) * Math.PI);
    const lampFlicker = state.pDisp > 372 && state.pDisp < 420 ? 1.0 + 0.024 * Math.sin(tNow * 6.3) * Math.cos(tNow * 11.7) : 1.0;

    if (!state.usingHybrid && !isMobile && hasGL && gl && stageProg && aEntry && bEntry) {
      if (lastTexAIdx !== aEntry.idx && safeUploadTexture(texA, aEntry.img)) lastTexAIdx = aEntry.idx;
      if (lastTexBIdx !== bEntry.idx && gl && stageProg && safeUploadTexture(texB, bEntry.img)) lastTexBIdx = bEntry.idx;

      if (!state.usingHybrid && gl && stageProg) {
        gl.disable(gl.BLEND);
        gl.useProgram(stageProg);
        gl.bindVertexArray(emptyVao);
        gl.activeTexture(gl.TEXTURE0); gl.bindTexture(gl.TEXTURE_2D, texA); gl.uniform1i(uni(stageProg, 'uFrameA'), 0);
        gl.activeTexture(gl.TEXTURE1); gl.bindTexture(gl.TEXTURE_2D, texB); gl.uniform1i(uni(stageProg, 'uFrameB'), 1);
        gl.activeTexture(gl.TEXTURE2); gl.bindTexture(gl.TEXTURE_2D, texAtlas); gl.uniform1i(uni(stageProg, 'uAtlas'), 2);
        gl.uniform2f(uni(stageProg, 'uRes'), canvasGL.width, canvasGL.height);
        gl.uniform2f(uni(stageProg, 'uViewCss'), window.innerWidth, window.innerHeight);
        const effSub = aEntry.idx === bEntry.idx ? 0 : clamp((state.pDisp - aEntry.idx) / Math.max(1, bEntry.idx - aEntry.idx), 0, 1);
        gl.uniform1f(uni(stageProg, 'uSub'), effSub);
        gl.uniform1f(uni(stageProg, 'uFrame'), state.pDisp);
        gl.uniform1f(uni(stageProg, 'uTwilight'), state.twilight);
        gl.uniform1f(uni(stageProg, 'uTime'), tNow);
        gl.uniform1f(uni(stageProg, 'uVel'), state.v);
        gl.uniform2f(uni(stageProg, 'uVP'), cam.vp[0], cam.vp[1]);
        gl.uniform1f(uni(stageProg, 'uK'), cam.k);
        gl.uniform1f(uni(stageProg, 'uRho'), cam.rho);
        gl.uniform2f(uni(stageProg, 'uLight'), cam.light[0], cam.light[1]);
        const bS = reducedMotion ? 0 : 0.004 * Math.sin(TAU * tNow / 7.5);
        const bX = reducedMotion ? 0 : 0.002 * Math.sin(TAU * tNow / 11.3) + (state.pointerSmoothX - 0.5) * 0.006;
        const bY = reducedMotion ? 0 : 0.0018 * Math.cos(TAU * tNow / 9.7) + (state.pointerSmoothY - 0.5) * 0.005;
        gl.uniform3f(uni(stageProg, 'uBreath'), bX, bY, bS);
        gl.uniform1f(uni(stageProg, 'uHorizon'), cam.puddleHorizon);
        gl.uniform1f(uni(stageProg, 'uDarkroom'), state.darkroom);
        gl.uniform1f(uni(stageProg, 'uLampFlicker'), lampFlicker);
        gl.uniform1f(uni(stageProg, 'uPearlFlare'), pearlFlare);
        gl.uniform1f(uni(stageProg, 'uOculusAmt'), oculusAmt);
        gl.uniform1f(uni(stageProg, 'uRayTaps'), state.rayTaps);
        gl.uniform1f(uni(stageProg, 'uReduced'), reducedMotion ? 1.0 : 0.0);
        gl.uniform3f(uni(stageProg, 'uAccent'), state.accent[0], state.accent[1], state.accent[2]);
        gl.uniform4fv(uni(stageProg, 'uTextRects'), textRects);
        gl.uniform1fv(uni(stageProg, 'uTextPol'), textPol);
        gl.drawArrays(gl.TRIANGLES, 0, 3);

        if (particleProg && state.particleCount > 0) {
          gl.enable(gl.BLEND);
          gl.blendFunc(gl.SRC_ALPHA, gl.ONE);
          gl.useProgram(particleProg);
          gl.uniform1f(uni(particleProg, 'uTime'), tNow);
          gl.uniform1f(uni(particleProg, 'uFrame'), state.pDisp);
          gl.uniform1f(uni(particleProg, 'uTwilight'), state.twilight);
          gl.uniform2f(uni(particleProg, 'uRes'), canvasGL.width, canvasGL.height);
          gl.uniform2f(uni(particleProg, 'uPointer'), state.pointerSmoothX, state.pointerSmoothY);
          gl.uniform1f(uni(particleProg, 'uReduced'), reducedMotion ? 1.0 : 0.0);
          gl.uniform3f(uni(particleProg, 'uAccent'), state.accent[0], state.accent[1], state.accent[2]);
          gl.drawArraysInstanced(gl.TRIANGLES, 0, 6, state.particleCount);
        }
        updateCssTwilightOverlays(state.twilight);
      }
    } else {
      if (isMobile) renderMobileTidewater(aEntry, bEntry, sub, tNow);
      else drawDesktop2D(aEntry, bEntry, sub, cam, tNow);
      updateCssTwilightOverlays(state.twilight);

      if (hasGL && gl && overlayProg) {
        gl.clearColor(0, 0, 0, 0);
        gl.clear(gl.COLOR_BUFFER_BIT);
        gl.enable(gl.BLEND);
        gl.blendFunc(gl.ONE, gl.ONE);
        gl.useProgram(overlayProg);
        gl.bindVertexArray(emptyVao);
        gl.activeTexture(gl.TEXTURE0); gl.bindTexture(gl.TEXTURE_2D, texAtlas); gl.uniform1i(uni(overlayProg, 'uAtlas'), 0);
        gl.uniform2f(uni(overlayProg, 'uRes'), canvasGL.width, canvasGL.height);
        gl.uniform2f(uni(overlayProg, 'uViewCss'), window.innerWidth, window.innerHeight);
        gl.uniform1f(uni(overlayProg, 'uFrame'), state.pDisp);
        gl.uniform1f(uni(overlayProg, 'uTwilight'), state.twilight);
        gl.uniform1f(uni(overlayProg, 'uTime'), tNow);
        gl.uniform2f(uni(overlayProg, 'uLight'), cam.light[0], cam.light[1]);
        gl.uniform1f(uni(overlayProg, 'uPearlFlare'), pearlFlare);
        gl.uniform1f(uni(overlayProg, 'uOculusAmt'), oculusAmt);
        gl.uniform1f(uni(overlayProg, 'uReduced'), reducedMotion ? 1.0 : 0.0);
        gl.uniform3f(uni(overlayProg, 'uAccent'), state.accent[0], state.accent[1], state.accent[2]);
        gl.drawArrays(gl.TRIANGLES, 0, 3);
      }
    }

    if (!state.firstFrameDrawn && aEntry) {
      state.firstFrameDrawn = true;
      document.documentElement.classList.add('stage-ready');
      onReady?.();
    }

    onFrameUpdate?.({
      frame: state.pDisp,
      twilight: state.twilight,
      progress: scrollProg,
      isMobile,
      time: tNow,
    });
  }

  window.addEventListener('pointermove', (e) => {
    state.pointerX = clamp(e.clientX / Math.max(1, window.innerWidth), 0, 1);
    state.pointerY = clamp(e.clientY / Math.max(1, window.innerHeight), 0, 1);
  }, { passive: true });

  requestAnimationFrame(tick);

  const api = {
    getState: () => ({
      frame: Number(state.pDisp.toFixed(3)),
      twilight: Number(state.twilight.toFixed(3)),
      darkMode: state.darkTarget > 0.5,
      mode: document.documentElement.dataset.mode,
      cachedFrames: frameCache.size,
      isMobile,
    }),
    setMode: (dark) => { state.darkTarget = dark ? 1 : 0; state.dialOffset = 0; },
    setDial: (offset) => { state.dialOffset = clamp(offset, -0.85, 0.85); },
    setInkColor: (hex) => { state.accent = hexToRgbNorm(hex); },
    setTextAnchors: (anchors) => {
      textPol.fill(0);
      for (let i = 0; i < Math.min(anchors.length, MAX_TEXT_RECTS); i++) {
        const a = anchors[i];
        textRects[i * 4] = a.cx; textRects[i * 4 + 1] = a.cy;
        textRects[i * 4 + 2] = a.hw; textRects[i * 4 + 3] = a.hh;
        textPol[i] = a.pol;
      }
    },
    scrollToFrame,
    jumpToFrameInstant,
    sampleLuminance: sampleAtlasLuminance,
  };
  window.__CIALLO_STAGE = api;
  return api;
}
