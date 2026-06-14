/* ============================================================================
 * utils.js — small math / helper toolbox shared across the whole game.
 * Everything here is intentionally dependency-free so it loads first.
 * ==========================================================================*/
'use strict';

const TAU = Math.PI * 2;

/* deterministic-ish PRNG (mulberry32). Seeded once at boot so a single run is
 * coherent, but every new run feels different. */
function makeRNG(seed) {
  let a = seed >>> 0;
  return function () {
    a |= 0; a = (a + 0x6D2B79F5) | 0;
    let t = Math.imul(a ^ (a >>> 15), 1 | a);
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

const clamp = (v, lo, hi) => (v < lo ? lo : v > hi ? hi : v);
const lerp = (a, b, t) => a + (b - a) * t;
const smooth = (t) => t * t * (3 - 2 * t);

/* shortest angular distance, keeps turns from spinning the long way round */
function angleDelta(a, b) {
  let d = (b - a) % TAU;
  if (d < -Math.PI) d += TAU;
  if (d > Math.PI) d -= TAU;
  return d;
}

const dist2 = (ax, ay, bx, by) => {
  const dx = ax - bx, dy = ay - by;
  return dx * dx + dy * dy;
};
const dist = (ax, ay, bx, by) => Math.sqrt(dist2(ax, ay, bx, by));

/* pack/unpack little-endian RGBA so we can blast pixels straight into a
 * Uint32 view of the framebuffer. */
const rgba = (r, g, b, a = 255) =>
  ((a << 24) | (b << 16) | (g << 8) | r) >>> 0;

/* multiply a packed color by a light factor (per-channel), clamped. Used for
 * the flashlight falloff and proximity tinting. */
function shade(c, lr, lg, lb) {
  const r = clamp(((c & 255) * lr) | 0, 0, 255);
  const g = clamp((((c >> 8) & 255) * lg) | 0, 0, 255);
  const b = clamp((((c >> 16) & 255) * lb) | 0, 0, 255);
  return ((255 << 24) | (b << 16) | (g << 8) | r) >>> 0;
}

const randRange = (rng, lo, hi) => lo + rng() * (hi - lo);
const choice = (rng, arr) => arr[(rng() * arr.length) | 0];

/* expose on window so the classic (non-module) scripts can share them */
window.U = {
  TAU, makeRNG, clamp, lerp, smooth, angleDelta,
  dist, dist2, rgba, shade, randRange, choice,
};
