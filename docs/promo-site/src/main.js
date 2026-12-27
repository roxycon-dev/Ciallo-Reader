// Ciallo Reader v16 — Native 640×1138 Super-Sampled Controller + Scrims + CleanT Frames
// Implements Claude Opus 5.5 v16-spec.md

import { CLIP_META, clamp, getActForFrame } from './data/acts.js';
import { THEME_INKS } from './data/atlas.js';
import {
  KEEP_CLEAR,
  STELE_QUAD_F,
  GALLERY_ACT3_QUAD_F,
  GALLERY_ACT4_QUAD_F,
  DESK_DEVICE_QUAD_F,
  f2v,
  sampleQuadTrack,
  placeQuadF,
  placeDevicePx,
  actEnvelope,
} from './data/quads.js';
import { createLumographStage } from './stage.js';

const basePrefix = document.documentElement.lang === 'en' ? '../' : './';
const isEn = document.documentElement.lang === 'en';
const reducedMotion = window.matchMedia?.('(prefers-reduced-motion: reduce)').matches || false;

const actGroups = [...document.querySelectorAll('.act-group')];
const scrims = [...document.querySelectorAll('[data-scrim-for]')];
const quadStele = document.querySelector('[data-quad="stele"]');
const quadGal3 = document.querySelector('[data-quad="gallery3"]');
const quadGal4 = document.querySelector('[data-quad="gallery4"]');
const quadDesk = document.querySelector('[data-quad="desk"]');
const heroPhone = document.querySelector('.pane-phone[data-pane-act="0"]');
const finalPhoneL = document.querySelector('.pane-final-l');
const finalPhoneR = document.querySelector('.pane-final-r');
const act4Gallery = document.querySelector('.act4-gallery');
const act4BladePhase = document.querySelector('.act4-blade-phase');
const act4LoupePhase = document.querySelector('.act4-loupe-phase');
const meridianGlyph = document.querySelector('[data-meridian-glyph]');
const meridianTicks = [...document.querySelectorAll('.rail__tick')];

// A/B crossfade video controller with cleanT seeking (NO mid-curl ghosting or blank frames!)
const paneState = new Map();
function clipUrl(id) { return `${basePrefix}media/film/${id}.mp4`; }
function posterUrl(id) { return `${basePrefix}media/film/${id}.webp`; }

function seekCleanAndPlay(video, clipId) {
  const meta = CLIP_META[clipId];
  const ct = meta?.cleanT || 0;
  const doPlay = () => {
    if (ct > 0 && Math.abs(video.currentTime - ct) > 0.25 && video.readyState >= 1) {
      try { video.currentTime = ct; } catch { /* noop */ }
    }
    if (!reducedMotion) video.play().catch(() => {});
  };
  if (video.readyState >= 1) {
    doPlay();
  } else {
    video.addEventListener('loadedmetadata', doPlay, { once: true });
    video.preload = 'auto';
    try { video.load(); } catch { /* noop */ }
  }
}

document.querySelectorAll('[data-mode-group]').forEach((nav) => {
  const actIdx = Number(nav.dataset.modeGroup);
  const buttons = [...nav.querySelectorAll('button[data-clip]')];
  const capEl = document.querySelector(`[data-cap="${actIdx}"]`);
  const plaqueEl = document.querySelector(`[data-plaque="${actIdx}"]`);
  const hostPane = document.querySelector(`[data-pane-act="${actIdx}"]`);
  const vidA = hostPane?.querySelector('video[data-slot="a"]');
  const vidB = hostPane?.querySelector('video[data-slot="b"]');
  const transferRight = document.querySelector('video[data-slot="r"]');
  if (!vidA) return;

  const st = { actIdx, buttons, capEl, plaqueEl, vidA, vidB, transferRight, front: 'a', curClip: buttons[0]?.dataset.clip, clips: buttons.map((b) => b.dataset.clip) };
  paneState.set(actIdx, st);

  st.selectClip = (clipId) => {
    const meta = CLIP_META[clipId];
    if (!meta) return;
    st.curClip = clipId;
    buttons.forEach((b) => b.setAttribute('aria-selected', b.dataset.clip === clipId ? 'true' : 'false'));
    if (capEl) capEl.textContent = isEn ? meta.capEn : meta.capZh;
    if (plaqueEl) plaqueEl.innerHTML = isEn ? `<b>${meta.en}</b><span>${meta.zh.toUpperCase()}</span>` : `<b>${meta.zh}</b><span>${meta.en.toUpperCase()}</span>`;

    // Swap native layout dimensions cleanly for landscape spreads/zoom!
    if (hostPane) {
      hostPane.classList.toggle('pane--land', meta.w > meta.h);
    }

    const back = st.front === 'a' ? (vidB || vidA) : vidA;
    const front = st.front === 'a' ? vidA : (vidB || vidA);
    if (back !== front) {
      back.poster = posterUrl(clipId);
      back.src = clipUrl(clipId);
      back.addEventListener('playing', () => {
        back.classList.remove('is-hidden', 'pane__v--back');
        back.classList.add('is-shown');
        front.classList.remove('is-shown');
        front.classList.add('is-hidden');
        st.front = st.front === 'a' ? 'b' : 'a';
        setTimeout(() => front.pause(), 260);
      }, { once: true });
      seekCleanAndPlay(back, clipId);
    } else {
      front.poster = posterUrl(clipId);
      front.src = clipUrl(clipId);
      seekCleanAndPlay(front, clipId);
    }

    if (actIdx === 5 && transferRight) {
      const pairClip = clipId === 'transfer-send' ? 'transfer-receive' : 'backup';
      if (!transferRight.src.endsWith(`${pairClip}.mp4`)) {
        transferRight.poster = posterUrl(pairClip);
        transferRight.src = clipUrl(pairClip);
      }
      seekCleanAndPlay(transferRight, pairClip);
    }
  };

  buttons.forEach((btn, i) => {
    btn.addEventListener('click', () => st.selectClip(btn.dataset.clip));
    btn.addEventListener('keydown', (e) => {
      if (e.key === 'ArrowRight') { e.preventDefault(); buttons[(i + 1) % buttons.length].focus(); st.selectClip(buttons[(i + 1) % buttons.length].dataset.clip); }
      if (e.key === 'ArrowLeft') { e.preventDefault(); buttons[(i - 1 + buttons.length) % buttons.length].focus(); st.selectClip(buttons[(i - 1 + buttons.length) % buttons.length].dataset.clip); }
    });
  });
});

let lastActiveAct = -1;
function manageActDecoders(activeActIdx) {
  if (activeActIdx === lastActiveAct) return;
  lastActiveAct = activeActIdx;

  const heroVid = document.querySelector('[data-clip-id="hero-shelf"]');
  if (heroVid) {
    if (activeActIdx === 0) seekCleanAndPlay(heroVid, 'hero-shelf');
    else heroVid.pause();
  }
  paneState.forEach((st, idx) => {
    if (idx === activeActIdx) {
      const fv = st.front === 'a' ? st.vidA : (st.vidB || st.vidA);
      if (!fv.getAttribute('src')) fv.src = clipUrl(st.curClip);
      seekCleanAndPlay(fv, st.curClip);
      if (idx === 5 && st.transferRight) seekCleanAndPlay(st.transferRight, st.curClip === 'transfer-send' ? 'transfer-receive' : 'backup');
    } else {
      st.vidA.pause();
      st.vidB?.pause();
      st.transferRight?.pause();
    }
  });
}

let lastQuadFrame = -1, lastVw = 0, lastVh = 0;

function updateLayout(info) {
  const { frame, twilight, progress, isMobile } = info;
  const vw = window.innerWidth;
  const vh = window.innerHeight;
  const act = getActForFrame(frame);

  // Header & rail tone polarity (light in Act I & V daylight, dark elsewhere!)
  const topLight = (act.index === 0 || act.index === 4) && twilight < 0.45;
  document.body.dataset.top = topLight ? 'light' : 'dark';

  if (meridianGlyph) meridianGlyph.style.top = `${(progress * 100).toFixed(2)}%`;
  meridianTicks.forEach((btn, i) => btn.classList.toggle('is-active', i === act.index));

  const envs = [
    actEnvelope(frame, -1, 0, 82, 98),
    actEnvelope(frame, 88, 102, 178, 192),
    actEnvelope(frame, 182, 196, 239, 250),
    actEnvelope(frame, 244, 256, 368, 382),
    actEnvelope(frame, 372, 384, 408, 420),
    actEnvelope(frame, 412, 424, 479, 500),
  ];
  actGroups.forEach((el, i) => {
    el.style.opacity = envs[i].toFixed(3);
    el.classList.toggle('is-visible', envs[i] > 0.01);
  });

  // Crossfade chiaroscuro scrims strictly under panes & copy!
  scrims.forEach((s) => {
    const tag = s.dataset.scrimFor;
    const on =
      (tag === '0-top' && envs[0] > 0.2 && twilight < 0.45) ||
      (tag === '0' && envs[0] > 0.2) ||
      (tag === '1' && envs[1] > 0.2) ||
      (tag === '2' && envs[2] > 0.2) ||
      (tag === '3' && envs[3] > 0.2 && frame < 312) ||
      (tag === '3-v' && envs[3] > 0.2 && frame < 312) ||
      (tag === '4-top' && envs[4] > 0.2 && twilight < 0.45) ||
      (tag === '4' && envs[4] > 0.2) ||
      (tag === '5' && envs[5] > 0.2);
    s.classList.toggle('is-on', on);
  });

  // Act IV sub-phases
  if (act4Gallery && act4BladePhase && act4LoupePhase) {
    const eGal = actEnvelope(frame, 244, 256, 304, 314);
    const eBl = actEnvelope(frame, 310, 318, 336, 342);
    const eLp = actEnvelope(frame, 338, 343, 362, 374);
    act4Gallery.style.opacity = eGal.toFixed(3);
    act4Gallery.classList.toggle('is-interactive', eGal > 0.45);
    act4BladePhase.style.opacity = eBl.toFixed(3);
    act4BladePhase.classList.toggle('is-interactive', eBl > 0.45);
    act4LoupePhase.style.opacity = eLp.toFixed(3);
    act4LoupePhase.classList.toggle('is-interactive', eLp > 0.45);
    if (eLp > 0.45 && !loupeReady) { loupeReady = true; updateLoupe(56, 46); }
  }

  manageActDecoders(act.index);

  // Single-matrix3d native 640×1138 super-sampled placement (NO upscaling, NO rotateX/Y/Z chain!)
  if (Math.abs(frame - lastQuadFrame) > 0.08 || vw !== lastVw || vh !== lastVh) {
    lastQuadFrame = frame; lastVw = vw; lastVh = vh;
    if (!isMobile) {
      if (heroPhone) placeDevicePx(heroPhone, 102, Math.round(vh * 0.20), Math.min(312, Math.round(vw * 0.216)), -2.2, false, vw);
      if (quadStele && envs[1] > 0.01) placeQuadF(quadStele, sampleQuadTrack(STELE_QUAD_F, frame), vw, vh);
      if (quadGal3 && envs[2] > 0.01) placeQuadF(quadGal3, sampleQuadTrack(GALLERY_ACT3_QUAD_F, frame), vw, vh);
      if (quadGal4 && envs[3] > 0.01) placeQuadF(quadGal4, sampleQuadTrack(GALLERY_ACT4_QUAD_F, frame), vw, vh);
      if (quadDesk && envs[4] > 0.01) placeQuadF(quadDesk, sampleQuadTrack(DESK_DEVICE_QUAD_F, frame), vw, vh);
      if (finalPhoneL && envs[5] > 0.01) placeDevicePx(finalPhoneL, 84, Math.round(vh * 0.24), Math.min(256, Math.round(vw * 0.178)), -3.0, true, vw);
      if (finalPhoneR && envs[5] > 0.01) placeDevicePx(finalPhoneR, 84, Math.round(vh * 0.24), Math.min(256, Math.round(vw * 0.178)), 3.0, false, vw);
    } else {
      // Mobile 390×844: native 640×1138 shrunk cleanly to 176px wide in upper 46% (super-sharp!)
      const mW = 176;
      if (heroPhone) placeDevicePx(heroPhone, Math.round((vw - mW) * 0.5), 146, mW, 0, true, vw);
      if (quadStele) placeDevicePx(quadStele, Math.round((vw - mW) * 0.5), 116, mW, 0, true, vw);
      if (quadGal3) placeDevicePx(quadGal3, Math.round((vw - mW) * 0.5), 116, mW, 0, true, vw);
      if (quadGal4) placeDevicePx(quadGal4, Math.round((vw - mW) * 0.5), 116, mW, 0, true, vw);
      if (quadDesk) placeDevicePx(quadDesk, Math.round((vw - mW) * 0.5), 108, mW, 0, true, vw);
      if (finalPhoneL) placeDevicePx(finalPhoneL, Math.round((vw - 138) * 0.5), 110, 138, 0, true, vw);
    }
  }
}

const stage = createLumographStage({ onFrameUpdate: updateLayout });

// ?calib=1 keep-clear debug overlay
if (new URLSearchParams(window.location.search).has('calib')) {
  const renderCalib = () => {
    document.querySelectorAll('.calib-box').forEach((n) => n.remove());
    Object.entries(KEEP_CLEAR).forEach(([k, [x0, y0, x1, y1]]) => {
      const [vx0, vy0] = f2v(x0, y0);
      const [vx1, vy1] = f2v(x1, y1);
      const box = document.createElement('div');
      box.style.cssText = `position:fixed;z-index:95;border:1.5px solid #FF2EA6;background:rgba(255,46,166,.08);pointer-events:none;font:10px monospace;color:#FF2EA6;left:${vx0}px;top:${vy0}px;width:${vx1 - vx0}px;height:${vy1 - vy0}px;`;
      box.textContent = k;
      document.body.appendChild(box);
    });
  };
  renderCalib();
  window.addEventListener('resize', renderCalib);
}

// Twilight Dial
const dialBtn = document.querySelector('[data-twilight-dial]');
let dDrag = false, dStart = 0, dMoved = false;
function persistTheme(mode) {
  const meta = document.querySelector('meta[name="color-scheme"]');
  if (meta) meta.content = mode;
  document.documentElement.dataset.theme = mode;
  try { localStorage.setItem('ciallo-theme', mode); } catch { /* noop */ }
  stage.setMode(mode === 'dark');
}
if (dialBtn) {
  dialBtn.addEventListener('pointerdown', (e) => { dDrag = true; dMoved = false; dStart = e.clientX; dialBtn.setPointerCapture(e.pointerId); });
  dialBtn.addEventListener('pointermove', (e) => {
    if (!dDrag) return;
    if (Math.abs(e.clientX - dStart) > 5) dMoved = true;
    if (dMoved) stage.setDial(clamp((e.clientX - dStart) / 120, -0.75, 0.75));
  });
  dialBtn.addEventListener('pointerup', () => {
    if (!dDrag) return; dDrag = false;
    if (!dMoved) persistTheme(document.documentElement.dataset.theme === 'dark' ? 'light' : 'dark');
  });
}

meridianTicks.forEach((btn) => btn.addEventListener('click', () => stage.scrollToFrame(Number(btn.dataset.jumpFrame || 0))));

// OCR Blade
const ocrStage = document.querySelector('[data-ocr-stage]');
const ocrBlade = document.querySelector('[data-ocr-blade]');
let bladePct = 52;
function setBlade(pct) {
  bladePct = clamp(pct, 5, 95);
  ocrStage?.style.setProperty('--blade-x', `${bladePct.toFixed(1)}%`);
  ocrBlade?.setAttribute('aria-valuenow', String(Math.round(bladePct)));
}
setBlade(52);
if (ocrStage && ocrBlade) {
  let dragging = false;
  const move = (e) => { const r = ocrStage.getBoundingClientRect(); setBlade(((e.clientX - r.left) / Math.max(1, r.width)) * 100); };
  ocrBlade.addEventListener('pointerdown', (e) => { dragging = true; ocrBlade.setPointerCapture(e.pointerId); move(e); });
  ocrStage.addEventListener('pointerdown', move);
  window.addEventListener('pointermove', (e) => { if (dragging) move(e); }, { passive: true });
  window.addEventListener('pointerup', () => { dragging = false; }, { passive: true });
  ocrBlade.addEventListener('keydown', (e) => {
    if (e.key === 'ArrowLeft') { e.preventDefault(); setBlade(bladePct - 4); }
    if (e.key === 'ArrowRight') { e.preventDefault(); setBlade(bladePct + 4); }
  });
}

// 3.0× Optical Loupe
const loupeStage = document.querySelector('[data-loupe-stage]');
const loupeLens = document.querySelector('[data-loupe-lens]');
const loupeImg = document.querySelector('[data-loupe-img]');
let loupeX = 56, loupeY = 46, loupeReady = false;
function updateLoupe(px, py) {
  if (!loupeStage || !loupeLens || !loupeImg) return;
  loupeX = clamp(px, 10, 90); loupeY = clamp(py, 10, 90);
  loupeLens.style.setProperty('--loupe-x', `${loupeX.toFixed(2)}%`);
  loupeLens.style.setProperty('--loupe-y', `${loupeY.toFixed(2)}%`);
  loupeLens.setAttribute('aria-valuenow', String(Math.round(loupeX)));
  const sw = loupeStage.offsetWidth || 800, sh = loupeStage.offsetHeight || 500;
  const r = (loupeLens.offsetWidth || 210) * 0.5, z = 3.0;
  loupeImg.style.width = `${Math.round(sw * z)}px`;
  loupeImg.style.height = `${Math.round(sh * z)}px`;
  loupeImg.style.transform = `translate3d(${(r - (loupeX / 100) * sw * z).toFixed(1)}px, ${(r - (loupeY / 100) * sh * z).toFixed(1)}px, 0)`;
}
if (loupeStage && loupeLens) {
  const track = (e) => { const r = loupeStage.getBoundingClientRect(); if (r.width > 10) updateLoupe(((e.clientX - r.left) / r.width) * 100, ((e.clientY - r.top) / r.height) * 100); };
  loupeStage.addEventListener('pointermove', track, { passive: true });
  loupeStage.addEventListener('pointerdown', track, { passive: true });
  setTimeout(() => updateLoupe(56, 46), 80);
}

// 5 PaperCrystal Mineral Ink Stones
const inkStones = [...document.querySelectorAll('[data-ink-idx]')];
inkStones.forEach((btn, i) => {
  const ink = THEME_INKS[i] || THEME_INKS[0];
  if (!ink) return;
  btn.style.setProperty('--drop-col', ink.hex);
  btn.addEventListener('click', () => {
    inkStones.forEach((b) => b.classList.remove('is-active'));
    btn.classList.add('is-active');
    stage.setInkColor(ink.glow || ink.hex);
    paneState.get(4)?.selectClip('theme');
  });
});

// QQ Copy
const qqBtn = document.querySelector('[data-copy-qq]');
if (qqBtn) {
  const orig = qqBtn.textContent;
  qqBtn.addEventListener('click', () => {
    qqBtn.textContent = 'COPIED ✓';
    qqBtn.classList.add('is-copied');
    navigator.clipboard?.writeText(qqBtn.dataset.copyQq || '1131953681').catch(() => {});
    setTimeout(() => { qqBtn.textContent = orig; qqBtn.classList.remove('is-copied'); }, 1800);
  });
}

// Oculus Iris 1:24 Film <dialog closedby="any">
const filmDialog = document.getElementById('film-dialog');
const filmVideo = filmDialog?.querySelector('video');
const openFilm = (e) => {
  e?.preventDefault();
  if (filmDialog && typeof filmDialog.showModal === 'function') {
    filmDialog.showModal();
    filmVideo?.play().catch(() => {});
  }
};
document.querySelector('[data-film]')?.addEventListener('click', openFilm);
document.querySelector('[data-film-open]')?.addEventListener('click', openFilm);
document.querySelector('[data-film-close]')?.addEventListener('click', () => filmDialog?.close());
filmDialog?.addEventListener('close', () => filmVideo?.pause());
if (filmDialog && !('closedBy' in HTMLDialogElement.prototype)) {
  filmDialog.addEventListener('click', (e) => {
    if (e.target !== filmDialog) return;
    const r = filmDialog.getBoundingClientRect();
    if (!(r.top <= e.clientY && e.clientY <= r.bottom && r.left <= e.clientX && e.clientX <= r.right)) filmDialog.close();
  });
}
