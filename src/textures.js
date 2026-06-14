/* ============================================================================
 * textures.js — all wall surfaces are generated procedurally into Uint32
 * arrays (0xAABBGGRR) so the raycaster can sample them fast and we ship zero
 * image files. Low-res + grimy on purpose: it reads as decayed and wrong.
 * ==========================================================================*/
'use strict';

const TEX = 64; // texture size (square)

function newTex() { return new Uint32Array(TEX * TEX); }
const px = (t, x, y, c) => { t[(y & 63) * TEX + (x & 63)] = c; };

/* value-noise-ish helper using the shared RNG */
function fill(rng, fn) {
  const t = newTex();
  for (let y = 0; y < TEX; y++)
    for (let x = 0; x < TEX; x++)
      t[y * TEX + x] = fn(x, y, rng);
  return t;
}

/* --- concrete: cold grey with grime, cracks and damp blotches ------------- */
function texConcrete(rng) {
  const base = fill(rng, (x, y, r) => {
    const n = 96 + (r() * 34 - 17) | 0;
    const v = U.clamp(n + (((x ^ y) & 7) - 3), 30, 170);
    return U.rgba(v, v, v + 4);
  });
  // damp dark blotches
  for (let i = 0; i < 6; i++) {
    const cx = (rng() * TEX) | 0, cy = (rng() * TEX) | 0, rad = 5 + rng() * 12;
    for (let y = -rad; y <= rad; y++) for (let x = -rad; x <= rad; x++) {
      if (x * x + y * y > rad * rad) continue;
      const idx = ((cy + y) & 63) * TEX + ((cx + x) & 63);
      const c = base[idx];
      base[idx] = U.shade(c, 0.6, 0.62, 0.66);
    }
  }
  // hairline cracks
  for (let i = 0; i < 4; i++) {
    let x = (rng() * TEX) | 0, y = (rng() * TEX) | 0;
    for (let s = 0; s < 40; s++) {
      px(base, x, y, U.rgba(22, 22, 26));
      x += (rng() * 3 - 1) | 0; y += (rng() < 0.6 ? 1 : (rng() * 3 - 1)) | 0;
    }
  }
  return base;
}

/* --- wallpaper: faded vertical stripes, peeling to reveal dark plaster ---- */
function texWallpaper(rng) {
  const hueA = [118, 96, 70], hueB = [92, 74, 58];
  const t = fill(rng, (x, y, r) => {
    const stripe = (Math.floor(x / 6) % 2) === 0;
    const h = stripe ? hueA : hueB;
    const grime = (y / TEX) * 30;
    const n = r() * 14 - 7;
    return U.rgba(
      U.clamp(h[0] - grime + n, 0, 255),
      U.clamp(h[1] - grime + n, 0, 255),
      U.clamp(h[2] - grime + n, 0, 255));
  });
  // peeling patches: dark torn plaster underneath
  for (let i = 0; i < 3; i++) {
    const cx = (rng() * TEX) | 0, cy = (rng() * TEX) | 0;
    const w = 6 + rng() * 14, h = 8 + rng() * 18;
    for (let y = 0; y < h; y++) for (let x = 0; x < w; x++) {
      if (rng() < 0.25) continue; // ragged edge
      const v = 30 + (rng() * 20) | 0;
      px(t, cx + x, cy + y, U.rgba(v, v - 4, v - 8));
    }
  }
  return t;
}

/* --- flesh: the wrong walls. warm, veined, pored. used sparingly --------- */
function texFlesh(rng) {
  const t = fill(rng, (x, y, r) => {
    const pulse = Math.sin(x * 0.2) * 8 + Math.sin(y * 0.17) * 8;
    const rr = U.clamp(120 + pulse + r() * 26 - 13, 40, 200);
    return U.rgba(rr, U.clamp(rr * 0.42, 0, 255), U.clamp(rr * 0.4, 0, 255));
  });
  // dark veins
  for (let i = 0; i < 7; i++) {
    let x = (rng() * TEX) | 0, y = (rng() * TEX) | 0;
    const len = 20 + rng() * 30;
    let ang = rng() * U.TAU;
    for (let s = 0; s < len; s++) {
      px(t, x, y, U.rgba(70, 18, 24));
      px(t, x + 1, y, U.rgba(96, 30, 34));
      ang += rng() * 0.6 - 0.3;
      x += Math.cos(ang) * 1.4 | 0; y += Math.sin(ang) * 1.4 | 0;
    }
  }
  // pores
  for (let i = 0; i < 50; i++)
    px(t, (rng() * TEX) | 0, (rng() * TEX) | 0, U.rgba(60, 20, 22));
  return t;
}

/* --- rusted metal: streaked, industrial, oppressive ---------------------- */
function texMetal(rng) {
  const t = fill(rng, (x, y, r) => {
    const v = 70 + Math.sin(x * 0.4) * 10 + r() * 16 - 8;
    return U.rgba(U.clamp(v, 0, 255), U.clamp(v - 4, 0, 255), U.clamp(v - 10, 0, 255));
  });
  for (let i = 0; i < 10; i++) {
    const x = (rng() * TEX) | 0;
    for (let y = (rng() * TEX) | 0; y < TEX; y++) {
      if (rng() < 0.3) break;
      px(t, x, y, U.rgba(110 + (rng() * 40) | 0, 50, 22));
    }
  }
  // bolt heads
  for (let i = 0; i < 4; i++) {
    const cx = 8 + (rng() * 48) | 0, cy = 8 + (rng() * 48) | 0;
    px(t, cx, cy, U.rgba(40, 38, 36));
    px(t, cx + 1, cy, U.rgba(120, 118, 112));
  }
  return t;
}

/* --- message wall: dark surface with text scrawled in something dark red.
 * generated via a real 2D canvas, then read back into our Uint32 format. ---*/
function texMessage(text) {
  const cv = document.createElement('canvas');
  cv.width = TEX; cv.height = TEX;
  const g = cv.getContext('2d');
  g.fillStyle = '#191417'; g.fillRect(0, 0, TEX, TEX);
  // grime
  for (let i = 0; i < 400; i++) {
    g.fillStyle = `rgba(0,0,0,${Math.random() * 0.4})`;
    g.fillRect(Math.random() * TEX, Math.random() * TEX, 1, 1);
  }
  g.save();
  g.translate(TEX / 2, TEX / 2);
  g.rotate((Math.random() * 0.3 - 0.15));
  g.fillStyle = '#7a1518';
  g.font = 'bold 11px monospace';
  g.textAlign = 'center';
  const words = text.split(' ');
  let line = '', lines = [];
  for (const w of words) {
    if ((line + w).length > 9) { lines.push(line.trim()); line = ''; }
    line += w + ' ';
  }
  lines.push(line.trim());
  lines.forEach((ln, i) =>
    g.fillText(ln, (Math.random() * 4 - 2), (i - (lines.length - 1) / 2) * 13));
  g.restore();
  // drip
  g.fillStyle = 'rgba(122,21,24,0.7)';
  for (let i = 0; i < 5; i++) {
    const x = 10 + Math.random() * (TEX - 20);
    g.fillRect(x, TEX / 2, 1, Math.random() * 20);
  }
  const img = g.getImageData(0, 0, TEX, TEX);
  const out = newTex();
  const d = img.data;
  for (let i = 0; i < TEX * TEX; i++)
    out[i] = U.rgba(d[i * 4], d[i * 4 + 1], d[i * 4 + 2]);
  return out;
}

/* a wooden door surface, for the exit */
function texDoor(rng) {
  const t = fill(rng, (x, y, r) => {
    const plank = Math.floor(x / 16);
    const v = 54 + plank * 6 + Math.sin(y * 0.3 + plank) * 6 + r() * 8 - 4;
    return U.rgba(U.clamp(v, 0, 255), U.clamp(v * 0.6, 0, 255), U.clamp(v * 0.32, 0, 255));
  });
  for (let x = 0; x < TEX; x += 16) for (let y = 0; y < TEX; y++) px(t, x, y, U.rgba(20, 12, 6));
  // iron handle
  for (let y = 28; y < 36; y++) px(t, 50, y, U.rgba(150, 150, 160));
  return t;
}

function buildTextures(rng) {
  return {
    TEX,
    concrete: texConcrete(rng),
    wallpaper: texWallpaper(rng),
    flesh: texFlesh(rng),
    metal: texMetal(rng),
    door: texDoor(rng),
    makeMessage: texMessage,
  };
}

window.buildTextures = buildTextures;
window.TEX = TEX;
