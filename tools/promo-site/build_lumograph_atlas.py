#!/usr/bin/env python3
"""
Build real per-frame luminance / sky / practical-lamp atlas (16x9 RGB, 240 keyframes)
and sample 5 genuine dominant ink colors from media/film/theme.mp4.
Outputs D:/Ciallo-Reader/android/docs/promo-site/src/data/atlas.js
"""
import base64
import json
import os
import subprocess
import tempfile
from pathlib import Path

import numpy as np
from PIL import Image, ImageFilter

ROOT = Path(r"D:\Ciallo-Reader\android\docs\promo-site")
SEQ_DIR = ROOT / "media" / "cycles" / "seq"
THEME_MP4 = ROOT / "media" / "film" / "theme.mp4"
OUT_JS = ROOT / "src" / "data" / "atlas.js"

ATLAS_W = 16
ATLAS_H = 9
STRIDE = 2
FRAMES = list(range(0, 480, STRIDE))  # 240 keyframes: f000, f002, ..., f478


def compute_frame_rgb(idx: int) -> np.ndarray:
    path = SEQ_DIR / f"f{idx:03d}.webp"
    with Image.open(path) as im:
        im = im.convert("RGB").resize((64, 36), Image.Resampling.BILINEAR)
        arr = np.asarray(im, dtype=np.float32) / 255.0

    r, g, b = arr[..., 0], arr[..., 1], arr[..., 2]
    # Perceptual luminance
    lum = 0.2126 * r + 0.7152 * g + 0.0722 * b

    # Sky mask detection adapted per architectural zone
    h, w = lum.shape
    yy = np.linspace(0.0, 1.0, h, dtype=np.float32)[:, None]
    xx = np.linspace(0.0, 1.0, w, dtype=np.float32)[None, :]

    blueness = np.clip((b - r) * 3.0 + (b - g) * 1.4, 0.0, 1.0)
    bright_neutral = np.clip((lum - 0.56) * 2.8, 0.0, 1.0) * np.clip(1.0 - np.abs(r - b) * 4.0, 0.0, 1.0)
    raw_sky = np.clip(blueness * np.clip((lum - 0.28) * 2.4, 0.0, 1.0) + bright_neutral * 0.85, 0.0, 1.0)

    if idx <= 110:
        # Exterior plaza: sky above horizon y~0.58; slight reflection lower excluded
        zone = np.clip((0.64 - yy) / 0.14, 0.0, 1.0)
        sky = raw_sky * zone
    elif idx <= 185:
        # Colonnade: sky visible between column tops & upper open arches
        zone = np.clip((0.56 - yy) / 0.18, 0.0, 1.0)
        sky = raw_sky * zone * 0.85
    elif idx <= 280:
        # Louvre fine art corridor: no exterior sky (keep subtle 0 so paintings stay untouched!)
        sky = np.zeros_like(lum)
    elif idx <= 375:
        # Grand rotunda: clerestory windows near upper band
        zone = np.clip((0.46 - yy) / 0.16, 0.0, 1.0)
        sky = np.clip((lum - 0.62) * 2.6, 0.0, 1.0) * zone
    elif idx <= 415:
        # Hero walnut reading desk macro: no exterior sky
        sky = np.zeros_like(lum)
    else:
        # Spiral ascent -> Pantheon Oculus sky disc centered around (0.5, 0.48)
        t_asc = np.clip((idx - 416) / 63.0, 0.0, 1.0)
        dist = np.sqrt((xx - 0.50) ** 2 + ((yy - 0.48) * 0.5625) ** 2)
        radius = 0.22 + 0.14 * t_asc
        oculus_zone = np.clip((radius - dist) / 0.08, 0.0, 1.0)
        sky = np.clip(raw_sky * 1.15 + np.clip((lum - 0.68) * 2.8, 0.0, 1.0) * 0.7, 0.0, 1.0) * oculus_zone

    # Practical warm lamp / interior amber light mask (for Midnight Library glow!)
    warmth = np.clip((r - b) * 2.5, 0.0, 1.0) * np.clip((r - g * 0.65) * 1.8, 0.0, 1.0)
    practical = warmth * np.clip((lum - 0.34) * 2.4, 0.0, 1.0)
    if idx <= 110:
        # Exterior building windows warmly lit inside glass facade
        win_zone = np.clip((yy - 0.28) / 0.12, 0.0, 1.0) * np.clip((0.68 - yy) / 0.12, 0.0, 1.0)
        practical = np.clip(practical + win_zone * np.clip((lum - 0.42) * 1.8, 0.0, 1.0) * 0.45, 0.0, 1.0)
    elif 376 <= idx <= 415:
        # Desk banker lamps extra luminous warmth
        practical = np.clip(practical * 1.35 + np.clip((lum - 0.75) * 2.0, 0.0, 1.0) * warmth, 0.0, 1.0)

    # Smooth slightly and downsample to 16x9 RGB
    out = np.stack([lum, sky, practical], axis=-1)
    out_img = Image.fromarray(np.clip(out * 255.0, 0, 255).astype(np.uint8), mode="RGB")
    out_img = out_img.filter(ImageFilter.GaussianBlur(radius=0.9))
    out_small = out_img.resize((ATLAS_W, ATLAS_H), Image.Resampling.BILINEAR)
    return np.asarray(out_small, dtype=np.uint8)


def sample_theme_inks() -> list[dict]:
    """Extract frames across theme.mp4 and pick 5 visually distinct real accent inks."""
    with tempfile.TemporaryDirectory() as tmp:
        times = [0.20, 0.70, 1.20, 1.70, 2.20, 2.70, 3.20, 3.70, 4.20, 4.60]
        candidates_per_t = []
        for idx, t in enumerate(times):
            png = Path(tmp) / f"t{idx}.png"
            subprocess.check_call(
                [
                    "ffmpeg", "-y", "-loglevel", "error",
                    "-ss", f"{t:.2f}", "-i", str(THEME_MP4),
                    "-frames:v", "1", str(png),
                ]
            )
            with Image.open(png) as im:
                im = im.convert("RGB").resize((96, 170), Image.Resampling.BILINEAR)
                arr = np.asarray(im, dtype=np.float32) / 255.0
            flat = arr.reshape(-1, 3)
            maxc = flat.max(axis=1)
            minc = flat.min(axis=1)
            sat = np.where(maxc > 0.08, (maxc - minc) / np.maximum(maxc, 1e-5), 0.0)
            lum = 0.2126 * flat[:, 0] + 0.7152 * flat[:, 1] + 0.0722 * flat[:, 2]
            mask = (sat > 0.22) & (lum > 0.16) & (lum < 0.80)
            if mask.sum() > 25:
                c = flat[mask]
                # 12-bin hue histogram
                cr, cg, cb = c[:, 0], c[:, 1], c[:, 2]
                cm = c.max(axis=1)
                cn = c.min(axis=1)
                dl = np.maximum(cm - cn, 1e-5)
                hue = np.zeros_like(cm)
                mr, mg, mb = cm == cr, cm == cg, cm == cb
                hue[mr] = ((cg[mr] - cb[mr]) / dl[mr]) % 6.0
                hue[mg] = ((cb[mg] - cr[mg]) / dl[mg]) + 2.0
                hue[mb] = ((cr[mb] - cg[mb]) / dl[mb]) + 4.0
                bins = np.floor(hue * 2.0).astype(int) % 12
                counts = np.bincount(bins, minlength=12)
                for b in np.argsort(counts)[::-1][:4]:
                    if counts[b] < 15:
                        continue
                    med = np.median(c[bins == b], axis=0)
                    candidates_per_t.append((int(counts[b]), float(t), med))

        # Greedily select 5 maximally distinct real sampled colors from theme.mp4
        candidates_per_t.sort(key=lambda x: x[0], reverse=True)
        chosen = []
        for _, t, rgb in candidates_per_t:
            if not chosen or min(float(np.linalg.norm(rgb - prev_rgb)) for _, prev_rgb in chosen) >= 0.26:
                chosen.append((t, rgb))
                if len(chosen) == 5:
                    break
        # Relax threshold slightly if video has fewer than 5 high-distance hues
        if len(chosen) < 5:
            for _, t, rgb in candidates_per_t:
                if min(float(np.linalg.norm(rgb - prev_rgb)) for _, prev_rgb in chosen) >= 0.14:
                    chosen.append((t, rgb))
                    if len(chosen) == 5:
                        break
        chosen.sort(key=lambda x: x[0])

        inks = []
        for idx, (t, rgb) in enumerate(chosen[:5]):
            hx = "#{:02X}{:02X}{:02X}".format(
                int(np.clip(rgb[0] * 255, 0, 255)),
                int(np.clip(rgb[1] * 255, 0, 255)),
                int(np.clip(rgb[2] * 255, 0, 255)),
            )
            lum_v = 0.2126 * rgb[0] + 0.7152 * rgb[1] + 0.0722 * rgb[2]
            bright = np.clip(rgb * 0.58 + 0.42, 0.0, 1.0) if lum_v < 0.50 else rgb
            hx_glow = "#{:02X}{:02X}{:02X}".format(
                int(np.clip(bright[0] * 255, 0, 255)),
                int(np.clip(bright[1] * 255, 0, 255)),
                int(np.clip(bright[2] * 255, 0, 255)),
            )
            inks.append({"id": f"ink-{idx + 1}", "hex": hx, "glow": hx_glow, "seekSec": round(t, 2)})
        return inks


def main() -> None:
    chunks = []
    stats = {}
    for idx in FRAMES:
        arr = compute_frame_rgb(idx)
        chunks.append(arr.tobytes())
        if idx in (0, 90, 180, 228, 264, 330, 396, 478):
            stats[f"f{idx:03d}"] = {
                "lum": round(float(arr[..., 0].mean() / 255.0), 3),
                "sky": round(float(arr[..., 1].mean() / 255.0), 3),
                "lamp": round(float(arr[..., 2].mean() / 255.0), 3),
            }

    raw = b"".join(chunks)
    b64 = base64.b64encode(raw).decode("ascii")
    inks = sample_theme_inks()

    OUT_JS.parent.mkdir(parents=True, exist_ok=True)
    js = (
        "// Auto-generated by tools/promo-site/build_lumograph_atlas.py\n"
        "// Real per-frame luminance(R), sky mask(G), practical warm lamp mask(B)\n"
        f"export const ATLAS_W = {ATLAS_W};\n"
        f"export const ATLAS_H = {ATLAS_H};\n"
        f"export const ATLAS_STRIDE = {STRIDE};\n"
        f"export const ATLAS_FRAMES = {len(FRAMES)};\n"
        f"export const THEME_INKS = {json.dumps(inks, indent=2)};\n"
        f"export const ATLAS_B64 = '{b64}';\n"
    )
    OUT_JS.write_text(js, encoding="utf-8")
    print(json.dumps({
        "rawBytes": len(raw),
        "b64Bytes": len(b64),
        "jsBytes": OUT_JS.stat().st_size,
        "inks": inks,
        "keyframeStats": stats,
    }, indent=2))


if __name__ == "__main__":
    main()
