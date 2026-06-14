/* ============================================================================
 * director.js — the unseen author of fear. It doesn't chase you; it arranges
 * the room around you. It tunes the ambient dread, schedules whispers and
 * footsteps from nowhere, flickers the light, shifts walls behind your back,
 * shows things at the edge of sight, and occasionally speaks to *you* — using
 * the real date and the real time on your clock.
 * ==========================================================================*/
'use strict';

class Director {
  constructor(audio, rng) {
    this.audio = audio;
    this.rng = rng;
    this.game = null;
    this.tension = 0.15;
    this.whisperT = 4;
    this.eventT = 9;
    this._fourthWallShown = new Set();
  }

  attach(game) { this.game = game; }

  /* personalised lines built from the player's actual clock */
  _fourthWall() {
    const now = new Date();
    const h = now.getHours();
    const dateStr = now.toLocaleDateString(undefined,
      { year: 'numeric', month: 'long', day: 'numeric' });
    const late = (h >= 23 || h < 5);
    const pool = [
      'you should not be awake.',
      'i have been here since before you opened this.',
      `it is ${dateStr}. you came anyway.`,
      'i can hear the room you are sitting in.',
      'put the light down. let me see your face.',
      'you have been here before. you forgot.',
      'do not trust the walls. they answer to me.',
      'keep looking forward.',
      'someone is behind you. not in the game.',
      'close your eyes. i will wait.',
    ];
    if (late) pool.push('it is so late. why are you still here?',
      'everyone else is asleep. only you. only me.');
    // prefer an unseen line
    const fresh = pool.filter((p) => !this._fourthWallShown.has(p));
    const line = U.choice(this.rng, fresh.length ? fresh : pool);
    this._fourthWallShown.add(line);
    return line;
  }

  update(dt) {
    const g = this.game;
    if (!g || g.state !== 'play') return;
    const ent = g.entity;
    const fear = Math.max(ent.proximity, (1 - g.sanity) * 0.8);

    // overall dread -> drives the ambient bed
    this.tension = U.clamp(
      0.15 + ent.proximity * 0.7 + (1 - g.sanity) * 0.45 + (ent.sees ? 0.25 : 0),
      0, 1);
    this.audio.setTension(this.tension);

    // the player's own heartbeat, faster the more afraid they are
    const bpm = 58 + fear * 95;
    const hvol = fear > 0.06 ? 0.08 + fear * 0.5 : 0;
    this.audio.heartbeat(dt, bpm, hvol);

    // screen distortion + chromatic tear scale with fear; entity sight = spike
    g.fx.distort = U.lerp(g.fx.distort, fear * 0.6 + (ent.sees ? 0.4 : 0), 0.1);
    g.fx.grain = 0.08 + fear * 0.35;

    // whispers: rarer when calm, near-constant when terrified
    this.whisperT -= dt;
    if (this.whisperT <= 0) {
      this.whisperT = U.lerp(9, 1.0, this.tension) * (0.6 + this.rng() * 0.8);
      this.audio.whisper();
      if (this.rng() < 0.25 + this.tension * 0.4) this._maybeBanner();
    }

    // staged events, more frequent under pressure
    this.eventT -= dt;
    if (this.eventT <= 0) {
      this.eventT = U.lerp(11, 2.5, this.tension) * (0.7 + this.rng() * 0.7);
      this._event(fear);
    }
  }

  _maybeBanner() {
    // ~1 in 3 whisper-banners is a direct fourth-wall line; rest are scrawls
    if (this.rng() < 0.34) this.game.banner(this._fourthWall(), 4.5, true);
    else this.game.banner(U.choice(this.rng, [
      'it sees you', 'do not run', 'left. go left.', 'it is not the only one',
      'stop breathing so loud', 'you are bleeding light', 'almost',
    ]), 2.8, false);
  }

  _event(fear) {
    const g = this.game, r = this.rng;
    // weighted pick by tension
    const roll = r();
    if (roll < 0.26) {
      // flashlight betrays you
      g.flashFlickerUntil = g.time + 0.25 + r() * 0.7;
      this.audio.whisper(0);
    } else if (roll < 0.48) {
      // a wall grows behind you — the map is never the same twice
      if (g.level.shiftWall(g.player.x, g.player.y, g.cam.dirX, g.cam.dirY)) {
        this.audio.footstep((r() * 2 - 1), 0.12);
      }
    } else if (roll < 0.70) {
      // a glimpse at the edge of vision, gone before you can be sure
      this._glimpse();
    } else if (roll < 0.86) {
      // breath right behind your head
      this.audio.whisper(r() < 0.5 ? -0.9 : 0.9);
      g.fx.shake = Math.max(g.fx.shake, 0.4 + fear * 0.6);
    } else if (roll < 0.95) {
      this._maybeBanner();
    } else if (fear > 0.3) {
      // rare non-lethal jolt: it lunges and is suddenly gone
      this.audio.boom();
      g.fx.shake = 1.4; g.fx.red = 0.7;
      this._glimpse(0.0, 2.4, 0.55);
    }
    // corrupt the browser tab title now and then — it bleeds out of the game
    if (this.rng() < 0.45) {
      document.title = U.choice(this.rng, [
        'STILL HERE', 'look behind you', 'it sees you', "don't look away",
        'i am in here', 'it is 2026', 'help', 'run.', 'still here.',
      ]);
    }
  }

  /* spawn a short-lived phantom of the entity at the edge of sight */
  _glimpse(angleOff = (this.rng() < 0.5 ? -0.42 : 0.42), distOverride, ttl = 0.32) {
    const g = this.game;
    const a = g.player.angle + angleOff;
    const d = distOverride || (2.6 + this.rng() * 2.5);
    const x = g.player.x + Math.cos(a) * d;
    const y = g.player.y + Math.sin(a) * d;
    if (g.level.isWall(x, y)) return;
    g.phantoms.push({
      x, y, tex: g.entity.tex, scale: 1.15, vMove: 28, glow: 0.15, ttl,
    });
  }
}

window.Director = Director;
