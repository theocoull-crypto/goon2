# Crack Prank (Android, made for Pixel Fold)

Fakes the foldable crease failure from the viral photos: a stuck-pixel line shoots from
the hinge to the edge of the inner screen, with a faint line running down the crease.
It's drawn on an invisible overlay above everything, so it stays there while you use the
phone normally: home screen, apps, status bar and lock screen. Touches go straight through.

![preview](preview.png)

Each tap of a volume key makes it worse:
1. cyan stuck-pixel line from the crease to the edge, crease line below it, dark spot where they meet
2. crease line runs the full height, and a second (white) line appears on the other side
3. a black dead-pixel area spreads from the crease
4. and on: more lines (cyan, white, green, magenta)

It's pinned to the physical panel (rotating the phone doesn't move it) and it only shows on
the inner screen: fold the phone and the cover screen looks fine, open it and it's still broken.

## Install & use
1. Download `CrackPrank.apk` on the phone and install it (allow "Install unknown apps").
2. Open **Crack**: it opens straight to a Duo-style lock screen. Unfold the phone and press
   volume to break it. Tap to change wallpaper, double-tap to repair, long-press for settings.

## On your real home screen instead (optional)
1. Long-press the lock screen → settings → **1. Allow "Display over other apps"** → turn it on → go back.
2. Tap **2. Start**, go to your home screen, and press volume.

The volume slider shows and the volume changes as normal, then the screen breaks. Each press
makes it worse. Use **Repair now** or **Stop** in the app to clear it.

**Optional accessibility mode** (hides the volume slider, works on the lock screen too):
tap Crack under Settings → Accessibility once (it says "denied"), then Settings → Apps →
Crack → ⋮ → **Allow restricted settings**, then turn it on. Some phones block this completely.

## Controls
- **Press volume up/down:** break it more
- **Repair now / Stop** in the app: clear it
- Accessibility mode only: hold volume down ~1 s = repair, hold volume up ~1 s = disarm
- **Duo-style lock screen mode** (button in the app, needs no permissions): a full-screen
  lock screen like the one in the crack photos (big tall clock behind the scenery, date,
  flashlight/camera buttons) with the damage on top. Tap to switch wallpaper (desert dunes,
  night with an orange clock, purple waves); double-tap to repair. Wallpapers are drawn in code.

  ![lock screen](preview-lockscreen.png)
- The app also has a **Repair now** button, an optional faint snap sound, and a
  no-setup "fake home screen" mode that only works inside the app.

## Build
`./gradlew assembleRelease` (needs the Android SDK; the GitHub Action builds it too).
