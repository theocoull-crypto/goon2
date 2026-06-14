/* ============================================================================
 * level.js — generates "The Hollow": a maze that pretends to be a building.
 * Recursive-backtracker for a perfect maze, lightly braided (some loops) so
 * dead-ends don't make it trivially safe, then dressed with textures, scrawled
 * messages, fragment pickups, and start / entity / exit positions.
 * ==========================================================================*/
'use strict';

/* wall cell texture ids the raycaster understands */
const WALL = { CONCRETE: 1, WALLPAPER: 2, FLESH: 3, METAL: 4, DOOR: 5, MSG: 6 };

const SCRAWLS = [
  'STILL HERE', 'DONT LOOK BACK', 'IT KNOWS YOUR NAME', 'NO EXIT',
  'TURN AROUND', 'WE NEVER LEFT', 'IT WEARS MY FACE', 'YOU ARE LATE',
  'CLOSE YOUR EYES', 'IT IS BEHIND', 'THE WALLS MOVE', 'STAY',
];

class Level {
  constructor(rng, w = 23, h = 23) {
    this.rng = rng;
    this.w = w | 1; this.h = h | 1; // force odd
    this.grid = [];       // 0 empty, else WALL.*
    this.msgText = {};     // "x,y" -> message string for MSG walls
    this.fragments = [];   // {x,y,taken}
    this.start = { x: 1.5, y: 1.5 };
    this.entity = { x: 0, y: 0 };
    this.exit = { x: 0, y: 0, cell: null, open: false };
    this._generate();
  }

  cell(x, y) {
    if (x < 0 || y < 0 || x >= this.w || y >= this.h) return WALL.CONCRETE;
    return this.grid[y][x];
  }
  isWall(x, y) {
    const c = this.cell(x | 0, y | 0);
    if (c === 0) return false;
    if (c === WALL.DOOR && this.exit.open) return false; // open door is passable
    return true;
  }

  _generate() {
    const { w, h, rng } = this;
    // start solid, carve passages
    this.grid = Array.from({ length: h }, () => new Array(w).fill(WALL.CONCRETE));

    const carve = (cx, cy) => {
      this.grid[cy][cx] = 0;
      const dirs = [[0, -2], [0, 2], [-2, 0], [2, 0]];
      for (let i = dirs.length - 1; i > 0; i--) { // shuffle
        const j = (rng() * (i + 1)) | 0; [dirs[i], dirs[j]] = [dirs[j], dirs[i]];
      }
      for (const [dx, dy] of dirs) {
        const nx = cx + dx, ny = cy + dy;
        if (nx > 0 && ny > 0 && nx < w - 1 && ny < h - 1 && this.grid[ny][nx] !== 0) {
          this.grid[cy + dy / 2][cx + dx / 2] = 0;
          carve(nx, ny);
        }
      }
    };
    carve(1, 1);

    // braid: knock out ~12% of remaining walls to create loops/flow
    for (let y = 1; y < h - 1; y++)
      for (let x = 1; x < w - 1; x++)
        if (this.grid[y][x] !== 0 && rng() < 0.12 &&
            !(x % 2 === 0 && y % 2 === 0)) this.grid[y][x] = 0;

    this._dress();
    this._place();
  }

  /* assign textures to wall cells + sprinkle message walls */
  _dress() {
    const { w, h, rng } = this;
    for (let y = 0; y < h; y++) for (let x = 0; x < w; x++) {
      if (this.grid[y][x] === 0) continue;
      const r = rng();
      let tex;
      if (r < 0.55) tex = WALL.WALLPAPER;
      else if (r < 0.85) tex = WALL.CONCRETE;
      else if (r < 0.95) tex = WALL.METAL;
      else tex = WALL.FLESH; // rare and disturbing
      this.grid[y][x] = tex;
    }
    // message walls: pick interior wall cells adjacent to a passage
    let placed = 0;
    let tries = 0;
    while (placed < SCRAWLS.length && tries < 4000) {
      tries++;
      const x = 1 + ((rng() * (w - 2)) | 0), y = 1 + ((rng() * (h - 2)) | 0);
      if (this.grid[y][x] === 0) continue;
      const nearOpen = this.grid[y][x - 1] === 0 || this.grid[y][x + 1] === 0 ||
                       this.grid[y - 1] && this.grid[y - 1][x] === 0 ||
                       this.grid[y + 1] && this.grid[y + 1][x] === 0;
      if (!nearOpen) continue;
      this.grid[y][x] = WALL.MSG;
      this.msgText[x + ',' + y] = SCRAWLS[placed];
      placed++;
    }
  }

  /* collect every empty cell, place start/fragments/entity/exit by distance */
  _place() {
    const { w, h, rng } = this;
    const open = [];
    for (let y = 1; y < h - 1; y++) for (let x = 1; x < w - 1; x++)
      if (this.grid[y][x] === 0) open.push({ x, y });

    this.start = { x: 1.5, y: 1.5 };
    const sx = 1, sy = 1;
    const far = open.slice().sort((a, b) =>
      U.dist2(b.x, b.y, sx, sy) - U.dist2(a.x, a.y, sx, sy));

    // exit: carve a door at the farthest wall from start
    const exitCell = far[0];
    this.exit = { x: exitCell.x + 0.5, y: exitCell.y + 0.5, cell: exitCell, open: false };
    // turn one neighbouring wall into the DOOR
    for (const [dx, dy] of [[0, -1], [0, 1], [-1, 0], [1, 0]]) {
      const nx = exitCell.x + dx, ny = exitCell.y + dy;
      if (this.cell(nx, ny) && this.cell(nx, ny) !== WALL.DOOR) {
        this.grid[ny][nx] = WALL.DOOR;
        this.exit.cell = { x: nx, y: ny };
        this.exit.x = nx + 0.5; this.exit.y = ny + 0.5;
        break;
      }
    }

    // entity spawns far from the player too
    this.entity = { x: far[2].x + 0.5, y: far[2].y + 0.5 };

    // 5 fragments, spread out (pick from the farther half, min spacing)
    this.fragments = [];
    const pool = far.slice(0, Math.floor(far.length * 0.8));
    let guard = 0;
    while (this.fragments.length < 5 && guard < 5000) {
      guard++;
      const c = U.choice(rng, pool);
      const fx = c.x + 0.5, fy = c.y + 0.5;
      if (U.dist2(fx, fy, this.start.x, this.start.y) < 9) continue;
      if (this.fragments.some(f => U.dist2(f.x, f.y, fx, fy) < 16)) continue;
      this.fragments.push({ x: fx, y: fy, taken: false, bob: rng() * U.TAU });
    }
  }

  remaining() { return this.fragments.filter(f => !f.taken).length; }

  /* flood fill of walkable cells reachable from (sx,sy) */
  _reachable(sx, sy) {
    const { w: W, h: H } = this;
    const seen = new Uint8Array(W * H);
    const start = (sy | 0) * W + (sx | 0);
    const q = [start]; seen[start] = 1;
    const dirs = [1, -1, W, -W];
    let head = 0;
    while (head < q.length) {
      const cur = q[head++], cx = cur % W, cy = (cur / W) | 0;
      for (const d of dirs) {
        const n = cur + d, nx = n % W, ny = (n / W) | 0;
        if (Math.abs(nx - cx) + Math.abs(ny - cy) !== 1) continue;
        if (n < 0 || n >= W * H || seen[n]) continue;
        if (this.isWall(nx + 0.5, ny + 0.5)) continue;
        seen[n] = 1; q.push(n);
      }
    }
    return seen;
  }

  /* can the player still reach every uncollected fragment and the exit? */
  solvableFrom(px, py) {
    const seen = this._reachable(px, py), W = this.w;
    for (const f of this.fragments)
      if (!f.taken && !seen[(f.y | 0) * W + (f.x | 0)]) return false;
    const ec = this.exit.cell;
    let exitOk = false;
    for (const [dx, dy] of [[0, -1], [0, 1], [-1, 0], [1, 0]]) {
      const nx = ec.x + dx, ny = ec.y + dy;
      if (this.cell(nx, ny) === 0 && seen[ny * W + nx]) exitOk = true;
    }
    return exitOk;
  }

  /* the director's signature trick: silently reshape a wall the player can't
   * currently see, so the maze is never quite the map they remember. Always
   * verified solvable afterwards so it can never trap you. */
  shiftWall(px, py, dirX, dirY) {
    const { w, h, rng } = this;
    for (let attempt = 0; attempt < 30; attempt++) {
      const x = 1 + ((rng() * (w - 2)) | 0), y = 1 + ((rng() * (h - 2)) | 0);
      if (U.dist2(x, y, px, py) < 25) continue;          // not under their nose
      if ((x - px) * dirX + (y - py) * dirY > 0) continue; // only behind them
      if (this.grid[y][x] !== 0) continue;
      this.grid[y][x] = WALL.WALLPAPER;
      if (this.solvableFrom(px, py)) return true;        // keep it
      this.grid[y][x] = 0;                                // would trap — revert
    }
    return false;
  }
}

window.Level = Level;
window.WALL = WALL;
