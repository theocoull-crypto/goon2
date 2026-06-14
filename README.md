# STILL HERE

> something stayed behind when you closed your eyes.

A first-person psychological horror game that runs in your browser. No install,
no engine, no asset files — pure HTML5 Canvas, JavaScript, and the Web Audio
API. Every wall texture, every sound, and the thing that hunts you are
generated at runtime.

**Play it:** open `index.html` in a modern browser (Chrome/Edge/Firefox).
Best with **headphones, in the dark, alone.**

> ⚠️ **Content warning:** sudden loud sounds, flashing/glitching images, and
> jump scares. Not recommended if you are sensitive to those.

---

## The game

You wake in **The Hollow** — a maze that pretends to be a building. The
wallpaper peels to show plaster; some walls are not wallpaper at all. Words are
scrawled where you are meant to find them. Something is in here with you, and it
has been waiting.

- **Find the five fragments of yourself**, scattered through the dark. Each one
  you take buys you light and a moment of clarity — and makes *it* faster.
- **Reach the door** once all five are gathered.
- **You cannot fight.** You can only run, break line of sight, and ration your
  light. It is slower than your sprint — but only just, and your legs give out.

### Controls
| | |
|---|---|
| **W A S D** / arrows | move |
| **mouse** | look |
| **Shift** | run (drains stamina) |
| **F** | toggle flashlight |
| **Esc** | pause / release the mouse |

### The meters
- **LIGHT** — your flashlight battery. It only drains while the light is on.
  Fragments recharge it. With no light, the dark eats your mind.
- **RUN** — stamina. Sprinting is your only escape; it does not last.
- **MIND** — sanity. It bleeds in darkness and when the entity sees you. At
  zero, the dark takes you.

---

## What makes it frightening

Horror is direction, not gore. A hidden **director** shapes the room around you:

- **Procedural audio** — a detuned dread drone, your own heartbeat speeding with
  fear, whispers swept across the stereo field, dissonant stingers when you are
  seen, and a synthesized scream for the kill. All generated live.
- **An entity that thinks** — `DORMANT → WANDER → STALK → HUNT → CHARGE`. It
  navigates by breadth-first search, is drawn to your light and your footsteps,
  remembers where you went, and grows faster with every fragment you take. Its
  body is redrawn every few frames so it never holds still — a small head on a
  long neck, voids for eyes, a smile that opens into a maw.
- **The shifting maze** — walls quietly grow behind your back, so the map is
  never the one you remember. (It is verified solvable after every change, so it
  can never actually trap you.)
- **Things at the edge of sight** — glimpses that are gone before you can be sure.
- **It breaks the fourth wall** — it knows the real date and the hour on your
  clock, it writes to your browser's tab title, and it notices when you look away.

---

## Architecture

Plain classic scripts (so it runs straight off the filesystem), one concern per
file:

| file | role |
|---|---|
| `src/utils.js` | math, RNG, color packing/shading helpers |
| `src/audio.js` | the procedural Web Audio engine (drone, heartbeat, whispers, stingers, scream) |
| `src/textures.js` | runtime-generated wall surfaces + the scrawled-message generator |
| `src/level.js` | maze generation, texturing, item/spawn placement, solvability guard |
| `src/raycaster.js` | the DDA raycaster: textured walls, flashlight lighting, depth-buffered sprites |
| `src/entity.js` | the creature — its uncanny procedural body and hunting AI |
| `src/director.js` | the orchestrator of dread: tension, events, fourth-wall lines |
| `src/input.js` | keyboard + pointer-lock mouse look |
| `src/game.js` | the run: movement, the light/sanity/battery economy, post-FX, death & win |
| `src/main.js` | boot, screen wiring, frame loop |

The world renders at a low internal resolution and is upscaled — the crunch is
deliberate, a decayed PS1/VHS feel. Post effects (chromatic ghosting, torn-signal
glitch bands, film grain, the breathing flashlight vignette) composite on top.

---

## Running locally

Just open the file:

```
# macOS
open index.html
# Linux
xdg-open index.html
# or serve it (any static server works)
python3 -m http.server 8000   # then visit http://localhost:8000
```

No build step. No dependencies. It is already here.
