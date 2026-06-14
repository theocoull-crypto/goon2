/* ============================================================================
 * raycaster.js — the eyes. A textured DDA raycaster (Lodev-style) rendering
 * into a low internal resolution for a decayed PS1/VHS feel. Handles:
 *   - dark gradient floor/ceiling with a baked flashlight pool
 *   - textured walls with per-column flashlight + distance falloff
 *   - depth-buffered billboard sprites (entity, fragments) with alpha cutout
 * Post FX (vignette, noise, messages) live in game.js on top of this.
 * ==========================================================================*/
'use strict';

class Raycaster {
  constructor(canvas) {
    this.canvas = canvas;
    this.ctx = canvas.getContext('2d');
    this.fov = 0.72;            // plane half-length (~72° feel, claustrophobic)
    this.viewDist = 11;
    this.msgCache = new Map();  // text -> Uint32 texture
    this.resize();
  }

  resize() {
    const aspect = window.innerWidth / window.innerHeight;
    this.H = 224;                                   // internal render height
    this.W = Math.min(520, Math.round(this.H * aspect));
    this.canvas.width = this.W;
    this.canvas.height = this.H;
    this.img = this.ctx.createImageData(this.W, this.H);
    this.buf = new Uint32Array(this.img.data.buffer); // fast pixel access
    this.zbuf = new Float32Array(this.W);
    this.flashCol = new Float32Array(this.W);
  }

  setLevel(level, tex) { this.level = level; this.tex = tex; }

  _wallTex(cellVal, x, y) {
    switch (cellVal) {
      case WALL.WALLPAPER: return this.tex.wallpaper;
      case WALL.FLESH: return this.tex.flesh;
      case WALL.METAL: return this.tex.metal;
      case WALL.DOOR: return this.tex.door;
      case WALL.MSG: {
        const key = x + ',' + y;
        let t = this.msgCache.get(key);
        if (!t) {
          t = this.tex.makeMessage(this.level.msgText[key] || 'STILL HERE');
          this.msgCache.set(key, t);
        }
        return t;
      }
      default: return this.tex.concrete;
    }
  }

  /* main render. cam:{x,y,dirX,dirY,planeX,planeY}; light:{flash,ambient,
   * tintR,tintG,tintB}; sprites: array of {x,y,tex,scale,vMove,glow} */
  render(cam, light, sprites) {
    const { W, H, buf, zbuf } = this;
    const { x: px, y: py, dirX, dirY, planeX, planeY } = cam;
    const lvl = this.level;

    // --- per-column flashlight factor (narrow soft cone) ---
    for (let x = 0; x < W; x++) {
      const c = (2 * x) / W - 1;
      let cone = 1 - c * c * 1.7;
      cone = cone < 0 ? 0 : cone * cone;
      this.flashCol[x] = cone * light.flash;
    }

    // --- floor & ceiling with baked flashlight pool ---
    const half = (H / 2) | 0;
    const horizon = (half + (cam.pitch || 0)) | 0;        // head-bob / breathing
    for (let y = 0; y < H; y++) {
      const isCeil = y < horizon;
      // distance-ish factor from horizon -> nearer (bottom/top edges) brighter
      const f = Math.abs(y - horizon) / half;             // 0 at horizon..1 edge
      const rowShade = isCeil ? f * 0.10 : 0.04 + f * 0.5;
      const baseR = isCeil ? 18 : 26, baseG = isCeil ? 18 : 22, baseB = isCeil ? 24 : 20;
      const rowOff = y * W;
      for (let x = 0; x < W; x++) {
        const lf = light.ambient + this.flashCol[x] * rowShade;
        const r = U.clamp((baseR * lf) | 0, 0, 255);
        const g = U.clamp((baseG * lf) | 0, 0, 255);
        const b = U.clamp((baseB * lf) | 0, 0, 255);
        buf[rowOff + x] = (255 << 24 | b << 16 | g << 8 | r) >>> 0;
      }
    }

    // --- walls (DDA) ---
    for (let x = 0; x < W; x++) {
      const cameraX = (2 * x) / W - 1;
      const rdX = dirX + planeX * cameraX;
      const rdY = dirY + planeY * cameraX;
      let mapX = px | 0, mapY = py | 0;
      const dDistX = Math.abs(1 / rdX), dDistY = Math.abs(1 / rdY);
      let stepX, stepY, sDistX, sDistY;
      if (rdX < 0) { stepX = -1; sDistX = (px - mapX) * dDistX; }
      else { stepX = 1; sDistX = (mapX + 1 - px) * dDistX; }
      if (rdY < 0) { stepY = -1; sDistY = (py - mapY) * dDistY; }
      else { stepY = 1; sDistY = (mapY + 1 - py) * dDistY; }

      let hit = 0, side = 0, cellVal = 0, guard = 0;
      while (!hit && guard++ < 64) {
        if (sDistX < sDistY) { sDistX += dDistX; mapX += stepX; side = 0; }
        else { sDistY += dDistY; mapY += stepY; side = 1; }
        cellVal = lvl.cell(mapX, mapY);
        if (cellVal !== 0 && !(cellVal === WALL.DOOR && lvl.exit.open)) hit = 1;
      }

      const perp = side === 0 ? (sDistX - dDistX) : (sDistY - dDistY);
      zbuf[x] = perp;
      const lineH = (H / perp) | 0;
      let drawStart = (-lineH / 2 + horizon) | 0; if (drawStart < 0) drawStart = 0;
      let drawEnd = (lineH / 2 + horizon) | 0; if (drawEnd >= H) drawEnd = H - 1;

      // texture x
      let wallX = side === 0 ? py + perp * rdY : px + perp * rdX;
      wallX -= Math.floor(wallX);
      const t = this._wallTex(cellVal, mapX, mapY);
      let texX = (wallX * TEX) | 0;
      if (side === 0 && rdX > 0) texX = TEX - texX - 1;
      if (side === 1 && rdY < 0) texX = TEX - texX - 1;

      // lighting for this column
      const distFall = 1 / (1 + perp * perp * 0.06);
      let lf = light.ambient + this.flashCol[x] * distFall;
      if (side === 1) lf *= 0.72;                 // shade y-faces for depth
      if (cellVal === WALL.FLESH) lf *= 1.15;     // flesh seems to glisten
      const lr = lf * light.tintR, lg = lf * light.tintG, lb = lf * light.tintB;

      const step = TEX / lineH;
      let texPos = (drawStart - horizon + lineH / 2) * step;
      const colOff = x;
      for (let y = drawStart; y <= drawEnd; y++) {
        const texY = ((texPos) & (TEX - 1));
        texPos += step;
        buf[y * W + colOff] = U.shade(t[texY * TEX + texX], lr, lg, lb);
      }
    }

    // --- sprites (sorted far -> near) ---
    if (sprites && sprites.length) {
      sprites.sort((a, b) =>
        U.dist2(b.x, b.y, px, py) - U.dist2(a.x, a.y, px, py));
      const invDet = 1 / (planeX * dirY - dirX * planeY);
      for (const s of sprites) {
        const spx = s.x - px, spy = s.y - py;
        const tX = invDet * (dirY * spx - dirX * spy);
        const tY = invDet * (-planeY * spx + planeX * spy); // depth
        if (tY <= 0.1) continue;
        const screenX = ((W / 2) * (1 + tX / tY)) | 0;
        const scale = s.scale || 1;
        const sh = Math.abs((H / tY) * scale) | 0;
        const sw = sh;
        const vMove = (s.vMove || 0) / tY;
        const vCenter = (horizon + vMove) | 0;
        let startY = (vCenter - sh / 2) | 0, endY = (vCenter + sh / 2) | 0;
        let startX = (screenX - sw / 2) | 0, endX = (screenX + sw / 2) | 0;
        const cs0 = Math.max(0, startX), cs1 = Math.min(W - 1, endX);
        const t = s.tex;
        // lighting: flashlight + distance; entity glow forces visibility
        const distFall = 1 / (1 + tY * tY * 0.05);
        for (let x = cs0; x <= cs1; x++) {
          if (tY >= zbuf[x]) continue;                 // occluded by wall
          const texX = (((x - startX) * t.w) / sw) | 0;
          let lf = light.ambient + this.flashCol[x] * distFall + (s.glow || 0);
          const lr = lf * light.tintR, lg = lf * light.tintG, lb = lf * light.tintB;
          for (let y = Math.max(0, startY); y <= Math.min(H - 1, endY); y++) {
            const texY = (((y - startY) * t.h) / sh) | 0;
            const tc = t.data[texY * t.w + texX];
            if ((tc >>> 24) === 0) continue;            // transparent
            buf[y * W + x] = U.shade(tc, lr, lg, lb);
          }
        }
      }
    }

    this.ctx.putImageData(this.img, 0, 0);
  }
}

window.Raycaster = Raycaster;
