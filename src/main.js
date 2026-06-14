/* ============================================================================
 * main.js — boot, wire the DOM screens, and run the frame loop. Loaded last.
 * ==========================================================================*/
'use strict';

(function () {
  const $ = (id) => document.getElementById(id);
  const dom = {
    game: $('game'), scene: $('scene'), fx: $('fx'),
    hud: $('hud'), objective: $('objective'),
    battery: $('battery'), stamina: $('stamina'), sanity: $('sanity'),
    banner: $('banner'),
    title: $('title'), intro: $('intro'), death: $('death'),
    win: $('win'), pause: $('pause'),
  };

  const game = new Game(dom);
  window.__game = game; // handy for debugging

  // personalise the intro with the player's real date
  const today = new Date().toLocaleDateString(undefined,
    { weekday: 'long', year: 'numeric', month: 'long', day: 'numeric' });
  $('introDate').textContent = today;

  // --- screen buttons -------------------------------------------------------
  $('beginBtn').addEventListener('click', () => game.begin());
  $('enterBtn').addEventListener('click', () => game.enter());
  $('retryBtn').addEventListener('click', () => game.enter());
  $('winBtn').addEventListener('click', () => game.enter());
  $('resumeBtn').addEventListener('click', () => {
    if (game.state === 'pause') { game.state = 'play'; game._hideAll(); game.input.requestLock(); }
  });

  // it notices when you look away. tab out and it follows you to the title bar;
  // come back and it lets you know it moved.
  document.addEventListener('visibilitychange', () => {
    if (document.hidden) { document.title = 'come back.'; }
    else {
      document.title = 'STILL HERE';
      if (game.state === 'play') game.banner('you left. it moved closer.', 3.5, true);
    }
  });

  // losing pointer lock mid-run = pause (so Esc is a safe "breathe" button)
  document.addEventListener('pointerlockchange', () => {
    if (game.state === 'play' && document.pointerLockElement !== dom.scene) {
      game.state = 'pause';
      game._show('pause');
    }
  });

  // --- frame loop -----------------------------------------------------------
  let last = performance.now();
  function frame(now) {
    let dt = (now - last) / 1000;
    last = now;
    if (dt > 0.05) dt = 0.05;        // clamp after tab-outs
    game.update(dt);
    game.render();
    requestAnimationFrame(frame);
  }
  requestAnimationFrame(frame);
})();
