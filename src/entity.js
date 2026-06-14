/* ============================================================================
 * entity.js — "The Visitor". A tall, thin, pale thing with a wrong face.
 * Its body is drawn procedurally (so it can flicker and distort frame to frame)
 * and its mind is a small state machine: DORMANT -> WANDER -> STALK -> HUNT ->
 * CHARGE. It navigates by BFS, is drawn toward your light and noise, and gets
 * faster every time you take a fragment. You cannot fight it. Only run. Only hide.
 * ==========================================================================*/
'use strict';

const EST = { DORMANT: 0, WANDER: 1, STALK: 2, HUNT: 3, CHARGE: 4 };

class Entity {
  constructor(rng, x, y) {
    this.rng = rng;
    this.x = x; this.y = y;
    this.state = EST.DORMANT;
    this.speed = 0;
    this.path = [];
    this.repath = 0;
    this.target = { x, y };
    this.sees = false;
    this.lostTimer = 0;
    this.dormantTimer = 6;     // grace period at the very start
    this.proximity = 0;        // 0..1, drives heartbeat / tint / static
    this.stepTimer = 0;
    this.distortTimer = 0;
    this.aggr = 0;             // visual aggression 0..1
    this._cv = document.createElement('canvas');
    this._cv.width = 100; this._cv.height = 170;
    this.tex = null;
    this._render(0);
    this.caught = false;
  }

  /* --- the look. redrawn often so it never holds still --------------------- */
  _render(aggr) {
    const g = this._cv.getContext('2d');
    const W = this._cv.width, H = this._cv.height, r = this.rng;
    g.clearRect(0, 0, W, H);
    const cx = W / 2;
    const jit = () => (r() * 2 - 1) * (1 + aggr * 3);

    // sickly pale skin
    const skin = `rgb(${188 + (r() * 12 - 6) | 0},${193 + (r() * 10 - 5) | 0},${180 + (r() * 10 - 5) | 0})`;
    const dark = 'rgba(20,16,18,1)';

    // long thin limbs (drawn first, behind torso)
    g.strokeStyle = skin; g.lineWidth = 4 + r() * 2;
    g.lineCap = 'round';
    const armSwing = Math.sin(performance.now() * 0.004) * (4 + aggr * 16);
    [-1, 1].forEach((s) => {
      g.beginPath();
      g.moveTo(cx + s * 8, 64);
      g.lineTo(cx + s * (16 + aggr * 4) + jit(), 100 + armSwing * s);
      g.lineTo(cx + s * (12 + aggr * 18) + jit(), 150 + jit()); // unnaturally long
      g.stroke();
    });
    // legs
    [-1, 1].forEach((s) => {
      g.beginPath();
      g.moveTo(cx + s * 5, 120);
      g.lineTo(cx + s * 7 + jit(), H - 2);
      g.stroke();
    });

    // torso: thin, tapering
    g.fillStyle = skin;
    g.beginPath();
    g.moveTo(cx - 11, 60);
    g.lineTo(cx + 11, 60);
    g.lineTo(cx + 7 + jit(), 124);
    g.lineTo(cx - 7 + jit(), 124);
    g.closePath(); g.fill();

    // long neck + small head (small head = deeply uncanny)
    g.fillRect(cx - 3, 40, 6, 22);
    const hr = 13;
    g.beginPath(); g.arc(cx + jit() * 0.5, 30, hr, 0, U.TAU); g.fill();

    // face — voids for eyes, a wrong mouth
    const eyeY = 28;
    const open = aggr;                       // mouth opens with aggression
    g.fillStyle = dark;
    [-1, 1].forEach((s) => {
      g.beginPath();
      g.ellipse(cx + s * 5, eyeY, 2.6 + aggr, 3.4 + aggr * 2, 0, 0, U.TAU);
      g.fill();
    });
    // glowing pupils when roused
    if (aggr > 0.25) {
      g.fillStyle = `rgba(${180 + aggr * 75 | 0},20,24,${0.6 + aggr * 0.4})`;
      [-1, 1].forEach((s) => { g.fillRect(cx + s * 5 - 1, eyeY - 1, 2, 2); });
    }
    // occasional third eye on the forehead (rare, only when distorted)
    if (r() < 0.10 + aggr * 0.2) {
      g.fillStyle = dark;
      g.beginPath(); g.ellipse(cx, 20, 2, 2.6, 0, 0, U.TAU); g.fill();
    }
    // the smile: thin line at rest, a vertical maw when hunting
    g.strokeStyle = dark; g.lineWidth = 1.5 + open * 2;
    g.beginPath();
    if (open < 0.3) {
      g.moveTo(cx - 6, 36 + jit() * 0.3);
      g.quadraticCurveTo(cx, 38 + open * 4, cx + 6, 36 + jit() * 0.3); // faint smile
      g.stroke();
    } else {
      g.fillStyle = dark;
      g.beginPath();
      g.ellipse(cx, 37, 3 + open * 2, 4 + open * 7, 0, 0, U.TAU);  // open maw
      g.fill();
      // teeth
      g.fillStyle = '#cfcabf';
      for (let i = -2; i <= 2; i++) g.fillRect(cx + i * 1.6, 34, 1, 2 + open * 3);
    }

    // scanline/tear distortion when aggressive
    if (aggr > 0.4) {
      for (let i = 0; i < 6 * aggr; i++) {
        const yy = (r() * H) | 0, hh = 1 + (r() * 3) | 0, dx = (r() * 8 - 4) * aggr;
        const slice = g.getImageData(0, yy, W, hh);
        g.putImageData(slice, dx, yy);
      }
    }

    // read back to a sampleable, alpha-aware buffer
    const im = g.getImageData(0, 0, W, H).data;
    const data = new Uint32Array(W * H);
    for (let i = 0; i < W * H; i++) {
      const a = im[i * 4 + 3];
      // drop near-transparent AA fringe so the raycaster (no blending) stays clean
      data[i] = a < 40 ? 0 :
        ((255 << 24) | (im[i * 4 + 2] << 16) | (im[i * 4 + 1] << 8) | im[i * 4]) >>> 0;
    }
    this.tex = { w: W, h: H, data };
  }

  /* clear line of sight from entity to (tx,ty)? simple grid march */
  _los(level, tx, ty) {
    let x = this.x, y = this.y;
    const dx = tx - x, dy = ty - y;
    const steps = (Math.max(Math.abs(dx), Math.abs(dy)) * 6) | 0;
    for (let i = 1; i <= steps; i++) {
      const t = i / steps;
      if (level.isWall(x + dx * t, y + dy * t)) return false;
    }
    return true;
  }

  /* BFS path from our cell to the player's cell over open space */
  _bfs(level, tx, ty) {
    const sx = this.x | 0, sy = this.y | 0, gx = tx | 0, gy = ty | 0;
    if (sx === gx && sy === gy) return [];
    const W = level.w, H = level.h;
    const prev = new Int32Array(W * H).fill(-1);
    const seen = new Uint8Array(W * H);
    const q = [sy * W + sx]; seen[sy * W + sx] = 1;
    const dirs = [1, -1, W, -W];
    let head = 0, found = false;
    while (head < q.length) {
      const cur = q[head++];
      if (cur === gy * W + gx) { found = true; break; }
      const cxv = cur % W, cyv = (cur / W) | 0;
      for (const d of dirs) {
        const n = cur + d;
        const nx = n % W, ny = (n / W) | 0;
        if (Math.abs(nx - cxv) + Math.abs(ny - cyv) !== 1) continue; // no wrap
        if (n < 0 || n >= W * H || seen[n]) continue;
        if (level.isWall(nx + 0.5, ny + 0.5)) continue;
        seen[n] = 1; prev[n] = cur; q.push(n);
      }
    }
    if (!found) return [];
    const path = [];
    let c = gy * W + gx;
    while (c !== sy * W + sx && c !== -1) {
      path.push({ x: (c % W) + 0.5, y: ((c / W) | 0) + 0.5 });
      c = prev[c];
    }
    path.reverse();
    return path;
  }

  _moveTo(level, tx, ty, dt) {
    const dx = tx - this.x, dy = ty - this.y;
    const d = Math.hypot(dx, dy) || 1;
    const nx = this.x + (dx / d) * this.speed * dt;
    const ny = this.y + (dy / d) * this.speed * dt;
    if (!level.isWall(nx, this.y)) this.x = nx;
    if (!level.isWall(this.x, ny)) this.y = ny;
  }

  update(dt, player, level, audio, fragsTaken) {
    const pd = U.dist(this.x, this.y, player.x, player.y);
    this.proximity = U.clamp(1 - pd / 9, 0, 1);

    if (this.dormantTimer > 0) {
      this.dormantTimer -= dt;
      this.proximity *= 0.3;
      return;
    }

    // can it perceive you? line of sight, OR drawn to your light/noise nearby
    const losClear = this._los(level, player.x, player.y);
    const lured = (player.flashOn && pd < 8) || (player.sprinting && pd < 6);
    const detect = (losClear && pd < this.viewRange()) || (lured && losClear);

    if (detect) {
      if (!this.sees && this.state < EST.HUNT) audio.stinger();
      this.sees = true; this.lostTimer = 0;
      this.state = pd < 3 ? EST.CHARGE : EST.HUNT;
    } else if (this.sees) {
      this.lostTimer += dt;
      if (this.lostTimer > 3.5) { this.sees = false; this.state = EST.STALK; }
    }

    // escalation: faster the more fragments you've claimed
    const tier = fragsTaken * 0.22;
    switch (this.state) {
      case EST.WANDER: this.speed = 1.5; this.aggr = 0; break;
      case EST.STALK: this.speed = 1.9 + tier; this.aggr = 0.3; break;
      case EST.HUNT: this.speed = 2.25 + tier; this.aggr = 0.7; break;
      case EST.CHARGE: this.speed = 2.9 + tier; this.aggr = 1; break;
      default: this.speed = 0;
    }

    // pathing
    this.repath -= dt;
    const goal = (this.sees || this.state === EST.STALK)
      ? { x: player.x, y: player.y } : this.target;
    if (this.repath <= 0 || this.path.length === 0) {
      this.path = this._bfs(level, goal.x, goal.y);
      this.repath = this.sees ? 0.35 : 0.8;
      if (this.state === EST.WANDER && this.path.length === 0) {
        // pick a new wander target
        for (let i = 0; i < 20; i++) {
          const tx = 1 + (this.rng() * (level.w - 2)) | 0;
          const ty = 1 + (this.rng() * (level.h - 2)) | 0;
          if (!level.isWall(tx + 0.5, ty + 0.5)) { this.target = { x: tx + 0.5, y: ty + 0.5 }; break; }
        }
      }
    }
    if (this.state === EST.STALK && this.lostTimer > 7) this.state = EST.WANDER;
    if (this.state === EST.DORMANT) this.state = EST.WANDER;

    // follow path (or charge straight if it has LOS and is close)
    if (this.sees && pd < 4 && losClear) {
      this._moveTo(level, player.x, player.y, dt);
    } else if (this.path.length) {
      const next = this.path[0];
      this._moveTo(level, next.x, next.y, dt);
      if (U.dist(this.x, this.y, next.x, next.y) < 0.25) this.path.shift();
    }

    // footsteps, panned + pitched by state, louder when near
    this.stepTimer -= dt;
    if (this.speed > 0 && this.stepTimer <= 0) {
      this.stepTimer = this.state >= EST.HUNT ? 0.34 : 0.6;
      const ang = Math.atan2(this.y - player.y, this.x - player.x) - player.angle;
      const pan = U.clamp(Math.sin(ang), -1, 1);
      audio.footstep(pan, 0.06 + this.proximity * 0.3);
    }

    // redraw the body periodically; faster + jerkier when aggressive
    this.distortTimer -= dt;
    if (this.distortTimer <= 0) {
      this.distortTimer = 0.18 - this.aggr * 0.13;
      this._render(this.aggr);
    }

    // contact = death
    if (pd < 0.55) this.caught = true;
  }

  viewRange() { return 8.5; }

  /* sprite descriptor for the raycaster */
  sprite() {
    return {
      x: this.x, y: this.y, tex: this.tex,
      scale: 1.15,
      vMove: 28,                          // sink it so feet meet the floor
      glow: this.aggr > 0.5 ? 0.18 * this.aggr : 0,
    };
  }
}

window.Entity = Entity;
window.EST = EST;
