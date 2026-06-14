/* ============================================================================
 * game.js — the glue. Owns the run: player movement, the light/sanity/battery
 * economy that keeps you helpless, fragment collection, the exit, death & the
 * jumpscare, and the full-screen post FX (chromatic ghosting, torn-signal
 * glitch bands, film grain, the breathing flashlight vignette, red flash).
 * ==========================================================================*/
'use strict';

class Game {
  constructor(dom) {
    this.dom = dom;
    this.seed = (Date.now() ^ (Math.random() * 0xffffffff)) >>> 0;
    this.rng = U.makeRNG(this.seed);
    this.audio = new AudioEngine();
    this.input = new Input(dom.scene);
    this.ray = new Raycaster(dom.scene);
    this.director = new Director(this.audio, U.makeRNG(this.seed ^ 0x9e3779b9));
    this.director.attach(this);

    this.state = 'title';
    this.time = 0;
    this.fx = { shake: 0, distort: 0, red: 0, grain: 0.1 };
    this.phantoms = [];
    this.bannerData = null;

    this.player = { x: 1.5, y: 1.5, angle: 0, flashOn: true, sprinting: false, stamina: 1 };
    this.cam = { x: 0, y: 0, dirX: 1, dirY: 0, planeX: 0, planeY: 0.72, pitch: 0 };

    this.fxctx = dom.fx.getContext('2d');
    this._buildNoise();
    this._fragTex = this._makeFragTex();

    this.input.onToggleLight = () => {
      if (this.state !== 'play') return;
      this.player.flashOn = !this.player.flashOn;
      this.audio.footstep(0, 0.05);
    };
    this.input.onInteract = () => this._interact();

    addEventListener('resize', () => { this.ray.resize(); this._sizeFx(); });
    this._sizeFx();
  }

  /* --------------------------------------------------------------------- */
  _sizeFx() {
    this.dom.fx.width = innerWidth; this.dom.fx.height = innerHeight;
  }
  _buildNoise() {
    const c = document.createElement('canvas'); c.width = c.height = 160;
    const g = c.getContext('2d');
    const im = g.createImageData(160, 160);
    for (let i = 0; i < 160 * 160; i++) {
      const v = (Math.random() * 255) | 0;
      im.data[i * 4] = im.data[i * 4 + 1] = im.data[i * 4 + 2] = v;
      im.data[i * 4 + 3] = 255;
    }
    g.putImageData(im, 0, 0);
    this.noiseCanvas = c;
  }
  _makeFragTex() {
    const w = 40, h = 56, data = new Uint32Array(w * h);
    const cx = w / 2, cy = h / 2;
    for (let y = 0; y < h; y++) for (let x = 0; x < w; x++) {
      // diamond shard with a soft glow falloff
      const dx = Math.abs(x - cx) / cx, dy = Math.abs(y - cy) / cy;
      const dia = dx + dy;
      if (dia < 0.9) {                       // solid shard; halo comes from light glow
        const k = 0.45 + (1 - dia) * 0.55;
        const r = 230, gg = 226, b = 178;
        data[y * w + x] = ((255 << 24) | (((b * k) | 0) << 16) | (((gg * k) | 0) << 8) | ((r * k) | 0)) >>> 0;
      }
    }
    return { w, h, data };
  }

  /* --------------------------------------------------------------------- */
  begin() {            // title -> intro (first user gesture: unlock audio)
    this.audio.init(); this.audio.resume();
    this.state = 'intro';
    this._show('intro');
  }
  enter() {            // intro -> play (gesture used to grab pointer lock)
    this.audio.resume();
    this.newRun();
    this.state = 'play';
    this._hideAll();
    this.input.requestLock();
  }

  newRun() {
    this.tex = buildTextures(this.rng);
    this.level = new Level(this.rng);
    this.ray.msgCache.clear();
    this.ray.setLevel(this.level, this.tex);
    const e = this.level.entity;
    this.entity = new Entity(U.makeRNG(this.seed ^ 0x1234567), e.x, e.y);
    this.player.x = this.level.start.x;
    this.player.y = this.level.start.y;
    this.player.angle = Math.PI * 0.25;
    this.player.flashOn = true; this.player.stamina = 1;
    this.sanity = 1; this.battery = 1; this.fragsTaken = 0;
    this.flashFlickerUntil = 0;
    this.phantoms.length = 0; this.bannerData = null;
    this.time = 0;
    this.banner('FIND THE FIVE FRAGMENTS.', 4, false);
  }

  /* --------------------------------------------------------------------- */
  update(dt) {
    this.time += dt;
    // FX decays run in every state so death/win keep animating
    this.fx.shake *= Math.pow(0.05, dt);
    this.fx.red *= Math.pow(0.15, dt);
    for (let i = this.phantoms.length - 1; i >= 0; i--) {
      this.phantoms[i].ttl -= dt;
      if (this.phantoms[i].ttl <= 0) this.phantoms.splice(i, 1);
    }
    if (this.bannerData) { this.bannerData.ttl -= dt; if (this.bannerData.ttl <= 0) this.bannerData = null; }

    if (this.state === 'dead') { this.deadTimer -= dt; if (this.deadTimer <= 0) this._show('death'); return; }
    if (this.state !== 'play') return;

    this._updatePlayer(dt);
    this._updateMeters(dt);

    // hand the entity a read-only view of the player
    this.player.sprinting = this._isSprinting;
    this.entity.update(dt, this.player, this.level, this.audio, this.fragsTaken);

    this.director.update(dt);
    this._checkPickups();
    this._checkExit();

    if (this.entity.caught) return this._die();
    if (this.sanity <= 0) { this._sanityZero += dt; if (this._sanityZero > 4.5) this._die(true); }
    else this._sanityZero = 0;
  }

  _updatePlayer(dt) {
    const p = this.player, k = this.input;
    // look
    p.angle += k.consumeMouse() * 0.0022;
    if (k.down('arrowleft')) p.angle -= 1.8 * dt;
    if (k.down('arrowright')) p.angle += 1.8 * dt;

    // movement intent
    let fwd = 0, str = 0;
    if (k.down('w', 'arrowup')) fwd += 1;
    if (k.down('s', 'arrowdown')) fwd -= 1;
    if (k.down('a')) str -= 1;
    if (k.down('d')) str += 1;

    const moving = fwd !== 0 || str !== 0;
    const wantSprint = k.down('shift') && fwd > 0 && p.stamina > 0.05;
    this._isSprinting = wantSprint && moving;
    const speed = (this._isSprinting ? 4.3 : 2.6);

    if (this._isSprinting) p.stamina = Math.max(0, p.stamina - 0.34 * dt);
    else p.stamina = Math.min(1, p.stamina + 0.16 * dt);

    const dirX = Math.cos(p.angle), dirY = Math.sin(p.angle);
    const vx = (dirX * fwd - dirY * str) * speed;
    const vy = (dirY * fwd + dirX * str) * speed;
    const r = 0.22;
    const mx = vx * dt, my = vy * dt;
    if (mx && !this.level.isWall(p.x + mx + Math.sign(mx) * r, p.y)) p.x += mx;
    if (my && !this.level.isWall(p.x, p.y + my + Math.sign(my) * r)) p.y += my;

    // footstep audio + head bob
    if (moving) {
      this._bobT = (this._bobT || 0) + dt * (this._isSprinting ? 11 : 7);
      const newStep = Math.sin(this._bobT) > 0.92;
      if (newStep && !this._wasStep) this.audio.footstep(0, 0.05 + (this._isSprinting ? 0.04 : 0));
      this._wasStep = newStep;
    } else this._bobT = 0;
    this.cam.pitch = Math.sin(this._bobT || this.time) * (moving ? 2.5 : 1.0)
      + Math.sin(this.time * 1.6) * 0.8; // breathing
  }

  _updateMeters(dt) {
    const p = this.player, e = this.entity;
    // flashlight drains battery; darkness & the entity drain sanity
    const lightUp = p.flashOn && this.battery > 0;
    if (lightUp) this.battery = Math.max(0, this.battery - 0.011 * dt);

    let dS = 0;
    if (!lightUp) dS -= 0.03 + e.proximity * 0.05;
    else if (e.proximity < 0.2) dS += 0.014;        // calm + lit = slow relief
    if (e.sees) dS -= 0.06;
    dS -= e.proximity * 0.04;
    this.sanity = U.clamp(this.sanity + dS * dt, 0, 1);
  }

  _checkPickups() {
    for (const f of this.level.fragments) {
      if (f.taken) continue;
      if (U.dist2(f.x, f.y, this.player.x, this.player.y) < 0.45) {
        f.taken = true; this.fragsTaken++;
        this.audio.chime();
        this.battery = Math.min(1, this.battery + 0.3);
        this.sanity = Math.min(1, this.sanity + 0.18);
        const left = this.level.remaining();
        if (left > 0) {
          this.banner(`${this.fragsTaken} / 5 — IT IS CLOSER NOW.`, 3.2, false);
          this.audio.stinger();
        } else {
          this.level.exit.open = true;
          this.banner('THE DOOR IS OPEN. RUN.', 5, true);
          this.audio.boom();
        }
      }
    }
  }

  _checkExit() {
    const ex = this.level.exit;
    if (ex.open && U.dist2(ex.x, ex.y, this.player.x, this.player.y) < 0.8) this._win();
  }

  _interact() {
    if (this.state === 'play') return;          // nothing manual to interact yet
  }

  _die(byMadness) {
    if (this.state === 'dead') return;
    this.state = 'dead';
    this.deadTimer = 1.5;
    this.fx.red = 1; this.fx.shake = 2.2; this.fx.distort = 1;
    if (document.pointerLockElement) document.exitPointerLock();
    if (byMadness) this.audio.boom(); else this.audio.scream();
  }
  _win() {
    if (this.state === 'win') return;
    this.state = 'win';
    if (document.pointerLockElement) document.exitPointerLock();
    this.audio.setTension(0);
    this._show('win');
  }

  banner(text, ttl = 3, fourth = false) { this.bannerData = { text, ttl, max: ttl, fourth }; }

  /* ===================  RENDER  ======================================= */
  render() {
    const p = this.player, cam = this.cam;
    cam.x = p.x; cam.y = p.y;
    cam.dirX = Math.cos(p.angle); cam.dirY = Math.sin(p.angle);
    cam.planeX = -cam.dirY * this.ray.fov; cam.planeY = cam.dirX * this.ray.fov;

    if (this.state === 'play' || this.state === 'dead') {
      // flashlight value with flicker from battery / fear / director
      let flash = 0;
      if (p.flashOn && this.battery > 0 && this.state === 'play') {
        flash = 1;
        if (this.time < this.flashFlickerUntil) flash = Math.random() < 0.5 ? 0 : 0.4;
        if (this.battery < 0.18 && Math.random() < 0.3) flash = 0;
        if (this.sanity < 0.3 && Math.random() < 0.12) flash = 0;
        flash *= 0.8 + 0.2 * this.battery;
      }
      const prox = this.entity ? this.entity.proximity : 0;
      const light = {
        flash, ambient: 0.03 + (1 - this.sanity) * 0.02,
        tintR: 1,
        tintG: U.clamp(1 - prox * 0.5 - (1 - this.sanity) * 0.12, 0.25, 1),
        tintB: U.clamp(1 - prox * 0.6 - (1 - this.sanity) * 0.06, 0.25, 1),
      };
      const sprites = [];
      if (this.entity && this.entity.dormantTimer <= 0)
        sprites.push(this.entity.sprite());
      for (const f of this.level.fragments) {
        if (f.taken) continue;
        sprites.push({
          x: f.x, y: f.y, tex: this._fragTex, scale: 0.4,
          vMove: 40 + Math.sin(this.time * 2 + f.bob) * 10, glow: 0.5,
        });
      }
      for (const ph of this.phantoms) sprites.push(ph);

      this.ray.render(cam, light, sprites);
      this._postFX(flash);
    }

    this._renderHUD();
    this._renderBanner();
  }

  _postFX(flash) {
    const g = this.fxctx, w = this.dom.fx.width, h = this.dom.fx.height;
    const scene = this.dom.scene;
    g.imageSmoothingEnabled = false;       // keep ghost/glitch copies crunchy
    g.clearRect(0, 0, w, h);

    // shake on the whole stage
    const sh = this.fx.shake;
    const dx = (Math.random() * 2 - 1) * sh * 16, dy = (Math.random() * 2 - 1) * sh * 16;
    this.dom.game.style.transform = `translate(${dx}px,${dy}px)`;

    // chromatic ghosting / double-vision from distortion
    const dist = this.fx.distort;
    if (dist > 0.02) {
      g.globalCompositeOperation = 'lighter';
      const off = dist * 9 + sh * 6;
      g.globalAlpha = 0.28 * Math.min(1, dist + sh);
      g.drawImage(scene, off, 0, w, h);
      g.drawImage(scene, -off, 0, w, h);
      g.globalAlpha = 1; g.globalCompositeOperation = 'source-over';
    }

    // torn-signal horizontal glitch bands when very distorted / on jolts
    if (dist > 0.35 || sh > 0.4) {
      const sH = scene.height, sW = scene.width;
      const bands = 2 + (dist * 5) | 0;
      for (let i = 0; i < bands; i++) {
        const yy = Math.random() * h;
        const bh = 4 + Math.random() * 26;
        const ox = (Math.random() * 2 - 1) * (24 + dist * 60);
        g.drawImage(scene, 0, (yy / h) * sH, sW, (bh / h) * sH, ox, yy, w, bh);
      }
    }

    // breathing flashlight vignette — pitch black at the edges, tiny lit core
    const cxp = w / 2, cyp = h / 2;
    const core = (0.18 + flash * 0.30) * Math.min(w, h);
    const edge = Math.max(w, h) * 0.75;
    const grad = g.createRadialGradient(cxp, cyp, core, cxp, cyp, edge);
    grad.addColorStop(0, 'rgba(0,0,0,0)');
    grad.addColorStop(1, `rgba(0,0,0,${0.96 - flash * 0.25})`);
    g.fillStyle = grad; g.fillRect(0, 0, w, h);

    // sanity stain (sickly green creeping in)
    const ms = 1 - this.sanity;
    if (ms > 0.05) { g.fillStyle = `rgba(20,40,22,${ms * 0.28})`; g.fillRect(0, 0, w, h); }

    // red flash
    if (this.fx.red > 0.02) { g.fillStyle = `rgba(140,0,0,${this.fx.red * 0.6})`; g.fillRect(0, 0, w, h); }

    // film grain
    g.globalAlpha = this.fx.grain;
    g.globalCompositeOperation = 'overlay';
    const ns = this.noiseCanvas;
    g.drawImage(ns, -Math.random() * 60, -Math.random() * 60, w + 120, h + 120);
    g.globalAlpha = 1; g.globalCompositeOperation = 'source-over';

    // the death face: the entity, screen-filling, for the kill moment
    if (this.state === 'dead' && this.entity) {
      const f = this.entity._cv;
      const s = Math.min(w, h) * (0.9 + Math.random() * 0.1);
      const ar = f.width / f.height;
      const fw = s * ar, fh = s;
      g.globalAlpha = 0.92;
      g.drawImage(f, cxp - fw / 2 + (Math.random() * 2 - 1) * 10,
        cyp - fh / 2 + (Math.random() * 2 - 1) * 10, fw, fh);
      g.globalAlpha = 1;
    }
  }

  _renderHUD() {
    const d = this.dom;
    if (this.state !== 'play') { d.hud.style.opacity = 0; return; }
    d.hud.style.opacity = 1;
    const left = this.level.remaining();
    d.objective.textContent = left > 0
      ? `FRAGMENTS  ${this.fragsTaken} / 5`
      : 'FIND THE DOOR';
    d.battery.style.width = (this.battery * 100) + '%';
    d.stamina.style.width = (this.player.stamina * 100) + '%';
    d.sanity.style.width = (this.sanity * 100) + '%';
    d.sanity.style.background = this.sanity < 0.35 ? '#7a1518' : '#3a5a4a';
  }

  _renderBanner() {
    const el = this.dom.banner;
    if (!this.bannerData) { el.style.opacity = 0; return; }
    const b = this.bannerData;
    const k = Math.min(1, b.ttl / 0.6) * Math.min(1, (b.max - b.ttl) / 0.3 + 0.2);
    el.textContent = b.text;
    el.className = b.fourth ? 'fourth' : 'scrawl';
    el.style.opacity = U.clamp(k, 0, 1) * (b.fourth ? (0.7 + Math.random() * 0.3) : 1);
  }

  /* ---- DOM screen helpers --------------------------------------------- */
  _hideAll() { ['title', 'intro', 'death', 'win', 'pause'].forEach((s) => this.dom[s].classList.add('hidden')); }
  _show(s) { this._hideAll(); this.dom[s].classList.remove('hidden'); }
}

window.Game = Game;
