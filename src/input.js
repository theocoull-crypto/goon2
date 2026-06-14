/* ============================================================================
 * input.js — keyboard + pointer-lock mouse look. Kept tiny and stateless-ish
 * so the game loop just reads .keys and consumes .mouseDX each frame.
 * ==========================================================================*/
'use strict';

class Input {
  constructor(canvas) {
    this.canvas = canvas;
    this.keys = Object.create(null);
    this.mouseDX = 0;
    this.locked = false;
    this.onInteract = null;   // E
    this.onToggleLight = null; // F

    addEventListener('keydown', (e) => {
      const k = e.key.toLowerCase();
      this.keys[k] = true;
      if (k === 'e' && this.onInteract) this.onInteract();
      if (k === 'f' && this.onToggleLight) this.onToggleLight();
      if ([' ', 'arrowup', 'arrowdown', 'arrowleft', 'arrowright'].includes(k))
        e.preventDefault();
    });
    addEventListener('keyup', (e) => { this.keys[e.key.toLowerCase()] = false; });

    document.addEventListener('pointerlockchange', () => {
      this.locked = document.pointerLockElement === canvas;
    });
    document.addEventListener('mousemove', (e) => {
      if (this.locked) this.mouseDX += e.movementX;
    });
  }

  requestLock() {
    if (this.canvas.requestPointerLock) this.canvas.requestPointerLock();
  }

  consumeMouse() { const d = this.mouseDX; this.mouseDX = 0; return d; }

  down(...ks) { return ks.some((k) => this.keys[k]); }
}

window.Input = Input;
