/* ============================================================================
 * audio.js — fully procedural sound. No asset files: every drone, heartbeat,
 * whisper and scream is synthesized with the Web Audio API at runtime.
 * Sound is ~70% of horror, so this module gets the most love.
 * ==========================================================================*/
'use strict';

class AudioEngine {
  constructor() {
    this.ctx = null;
    this.ready = false;
    this.noiseBuf = null;
    this.master = null;
    this.droneGain = null;
    this._whisperTimer = 0;
    this._heartPhase = 0;
  }

  /* must be called from a user gesture (the click-to-begin screen) */
  init() {
    if (this.ready) return;
    const Ctx = window.AudioContext || window.webkitAudioContext;
    this.ctx = new Ctx();
    const ctx = this.ctx;

    this.master = ctx.createGain();
    this.master.gain.value = 0.9;
    this.master.connect(ctx.destination);

    // a gentle global low-pass so nothing is ever piercing-clean — muffled,
    // like you're hearing the world through walls.
    this.muffle = ctx.createBiquadFilter();
    this.muffle.type = 'lowpass';
    this.muffle.frequency.value = 9000;
    this.muffle.connect(this.master);

    // pre-render 2s of white noise we can reuse for whispers/static/footsteps
    const len = ctx.sampleRate * 2;
    this.noiseBuf = ctx.createBuffer(1, len, ctx.sampleRate);
    const d = this.noiseBuf.getChannelData(0);
    for (let i = 0; i < len; i++) d[i] = Math.random() * 2 - 1;

    this._buildDrone();
    this._buildStatic();
    this.ready = true;
  }

  resume() { if (this.ctx && this.ctx.state === 'suspended') this.ctx.resume(); }
  now() { return this.ctx ? this.ctx.currentTime : 0; }

  /* ---- the bed: a slowly shifting dissonant drone of dread ---------------- */
  _buildDrone() {
    const ctx = this.ctx;
    this.droneGain = ctx.createGain();
    this.droneGain.gain.value = 0.0;
    const lp = ctx.createBiquadFilter();
    lp.type = 'lowpass';
    lp.frequency.value = 320;
    this.droneGain.connect(lp).connect(this.muffle);

    // three detuned low oscillators a semitone-ish apart = unease
    [55, 55.6, 82.2].forEach((f, i) => {
      const o = ctx.createOscillator();
      o.type = i === 2 ? 'sawtooth' : 'sine';
      o.frequency.value = f;
      const g = ctx.createGain();
      g.gain.value = i === 2 ? 0.08 : 0.22;
      // slow LFO wobble so the pitch breathes, never sits still
      const lfo = ctx.createOscillator();
      lfo.frequency.value = 0.05 + i * 0.03;
      const lfoG = ctx.createGain();
      lfoG.gain.value = 1.5 + i;
      lfo.connect(lfoG).connect(o.frequency);
      o.connect(g).connect(this.droneGain);
      o.start(); lfo.start();
    });
  }

  /* persistent filtered noise for tension; gain driven by proximity/sanity */
  _buildStatic() {
    const ctx = this.ctx;
    const src = ctx.createBufferSource();
    src.buffer = this.noiseBuf; src.loop = true;
    const bp = ctx.createBiquadFilter();
    bp.type = 'bandpass'; bp.frequency.value = 1800; bp.Q.value = 0.7;
    this.staticGain = ctx.createGain();
    this.staticGain.gain.value = 0.0;
    src.connect(bp).connect(this.staticGain).connect(this.muffle);
    src.start();
  }

  /* set the ambient intensity 0..1 — the director ramps this with tension */
  setTension(t) {
    if (!this.ready) return;
    const n = this.now();
    this.droneGain.gain.setTargetAtTime(0.18 + t * 0.5, n, 0.6);
    this.staticGain.gain.setTargetAtTime(t * 0.05, n, 0.4);
    this.muffle.frequency.setTargetAtTime(900 + t * 6000, n, 0.8);
  }

  /* ---- heartbeat: call each frame with bpm + volume; it schedules thumps -- */
  heartbeat(dt, bpm, vol) {
    if (!this.ready || vol <= 0.001) { this._heartPhase = 0; return; }
    this._heartPhase += dt * (bpm / 60);
    if (this._heartPhase >= 1) {
      this._heartPhase -= 1;
      this._thump(vol, 0);
      this._thump(vol * 0.7, 0.16); // the lub-DUB second beat
    }
  }
  _thump(vol, delay) {
    const ctx = this.ctx, n = this.now() + delay;
    const o = ctx.createOscillator();
    o.type = 'sine';
    o.frequency.setValueAtTime(70, n);
    o.frequency.exponentialRampToValueAtTime(35, n + 0.18);
    const g = ctx.createGain();
    g.gain.setValueAtTime(0.0001, n);
    g.gain.exponentialRampToValueAtTime(vol, n + 0.02);
    g.gain.exponentialRampToValueAtTime(0.0001, n + 0.28);
    o.connect(g).connect(this.master);
    o.start(n); o.stop(n + 0.3);
  }

  /* ---- a whisper: bandpassed noise swept across the stereo field ---------- */
  whisper(pan = (Math.random() * 2 - 1)) {
    if (!this.ready) return;
    const ctx = this.ctx, n = this.now();
    const src = ctx.createBufferSource();
    src.buffer = this.noiseBuf;
    src.playbackRate.value = 0.6 + Math.random() * 0.5;
    const bp = ctx.createBiquadFilter();
    bp.type = 'bandpass';
    bp.frequency.setValueAtTime(900 + Math.random() * 600, n);
    bp.frequency.linearRampToValueAtTime(1400 + Math.random() * 900, n + 0.5);
    bp.Q.value = 6;
    const g = ctx.createGain();
    g.gain.setValueAtTime(0.0001, n);
    g.gain.linearRampToValueAtTime(0.06 + Math.random() * 0.05, n + 0.1);
    g.gain.exponentialRampToValueAtTime(0.0001, n + 0.6 + Math.random() * 0.4);
    const p = ctx.createStereoPanner ? ctx.createStereoPanner() : null;
    if (p) { p.pan.value = pan; src.connect(bp).connect(g).connect(p).connect(this.master); }
    else src.connect(bp).connect(g).connect(this.master);
    src.start(n); src.stop(n + 1.2);
  }

  /* ---- footstep: soft filtered transient, panned ------------------------- */
  footstep(pan = 0, vol = 0.25) {
    if (!this.ready) return;
    const ctx = this.ctx, n = this.now();
    const src = ctx.createBufferSource();
    src.buffer = this.noiseBuf;
    src.playbackRate.value = 0.5;
    const lp = ctx.createBiquadFilter();
    lp.type = 'lowpass'; lp.frequency.value = 500;
    const g = ctx.createGain();
    g.gain.setValueAtTime(vol, n);
    g.gain.exponentialRampToValueAtTime(0.0001, n + 0.12);
    const p = ctx.createStereoPanner ? ctx.createStereoPanner() : null;
    if (p) { p.pan.value = pan; src.connect(lp).connect(g).connect(p).connect(this.master); }
    else src.connect(lp).connect(g).connect(this.master);
    src.start(n); src.stop(n + 0.15);
  }

  /* ---- stinger: the dissonant spike when the entity notices you ----------- */
  stinger() {
    if (!this.ready) return;
    const ctx = this.ctx, n = this.now();
    [523, 554, 740, 784].forEach((f) => {
      const o = ctx.createOscillator();
      o.type = 'sawtooth'; o.frequency.value = f * (0.5 + Math.random() * 0.05);
      const g = ctx.createGain();
      g.gain.setValueAtTime(0.0001, n);
      g.gain.exponentialRampToValueAtTime(0.09, n + 0.01);
      g.gain.exponentialRampToValueAtTime(0.0001, n + 1.0);
      const lp = ctx.createBiquadFilter();
      lp.type = 'lowpass'; lp.frequency.value = 3000;
      o.connect(g).connect(lp).connect(this.master);
      o.start(n); o.stop(n + 1.05);
    });
  }

  /* ---- boom: sub-bass impact for jump scares ----------------------------- */
  boom() {
    if (!this.ready) return;
    const ctx = this.ctx, n = this.now();
    const o = ctx.createOscillator();
    o.type = 'sine';
    o.frequency.setValueAtTime(120, n);
    o.frequency.exponentialRampToValueAtTime(28, n + 0.7);
    const g = ctx.createGain();
    g.gain.setValueAtTime(0.0001, n);
    g.gain.exponentialRampToValueAtTime(0.95, n + 0.005);
    g.gain.exponentialRampToValueAtTime(0.0001, n + 1.1);
    o.connect(g).connect(this.master);
    o.start(n); o.stop(n + 1.15);
    // crunchy noise transient on top
    const src = ctx.createBufferSource();
    src.buffer = this.noiseBuf;
    const ng = ctx.createGain();
    ng.gain.setValueAtTime(0.5, n);
    ng.gain.exponentialRampToValueAtTime(0.0001, n + 0.25);
    src.connect(ng).connect(this.master);
    src.start(n); src.stop(n + 0.3);
  }

  /* ---- scream: the death sound. distorted swept formants ------------------ */
  scream() {
    if (!this.ready) return;
    const ctx = this.ctx, n = this.now();
    this.boom();
    for (let i = 0; i < 5; i++) {
      const o = ctx.createOscillator();
      o.type = 'sawtooth';
      const base = 300 + i * 140;
      o.frequency.setValueAtTime(base, n);
      o.frequency.linearRampToValueAtTime(base * 2.4, n + 0.25);
      o.frequency.linearRampToValueAtTime(base * 0.6, n + 1.4);
      const g = ctx.createGain();
      g.gain.setValueAtTime(0.0001, n);
      g.gain.exponentialRampToValueAtTime(0.12, n + 0.05);
      g.gain.setValueAtTime(0.12, n + 1.0);
      g.gain.exponentialRampToValueAtTime(0.0001, n + 1.6);
      const ws = ctx.createWaveShaper();
      ws.curve = this._distCurve(80);
      o.connect(ws).connect(g).connect(this.master);
      o.start(n); o.stop(n + 1.65);
    }
  }

  _distCurve(amount) {
    const k = amount, n = 256, c = new Float32Array(n);
    for (let i = 0; i < n; i++) {
      const x = (i * 2) / n - 1;
      c[i] = ((3 + k) * x * 20 * Math.PI / 180) / (Math.PI + k * Math.abs(x));
    }
    return c;
  }

  /* a soft chime for picking up a fragment — fragile, music-box-like */
  chime() {
    if (!this.ready) return;
    const ctx = this.ctx, n = this.now();
    [880, 1320, 1760].forEach((f, i) => {
      const o = ctx.createOscillator();
      o.type = 'triangle'; o.frequency.value = f;
      const g = ctx.createGain();
      g.gain.setValueAtTime(0.0001, n + i * 0.06);
      g.gain.exponentialRampToValueAtTime(0.07, n + i * 0.06 + 0.01);
      g.gain.exponentialRampToValueAtTime(0.0001, n + i * 0.06 + 0.9);
      o.connect(g).connect(this.master);
      o.start(n + i * 0.06); o.stop(n + i * 0.06 + 0.95);
    });
  }
}

window.AudioEngine = AudioEngine;
