# Crack Prank (Android, made for Pixel Fold)

Fakes the foldable crease failure from the viral photos: a thick striped band (cyan / white /
cyan) shoots from the hinge to the edge of the inner screen, with a big black flame-shaped mark
where it meets the crease and a thin cyan line running down the crease below it.
It's drawn on an invisible overlay above everything, so it stays there while you use the
phone normally: home screen, apps, status bar and lock screen. Touches go straight through.

![preview](preview.png)

Each tap of a volume key makes it worse:
1. cyan / white / cyan band from the crease to the edge, black mark at the crease, cyan crease line below
2. a second band (lavender / white / light cyan / blue) on the other side
3. a black dead-pixel area spreads from the crease
4. and on: more bands (white + purple, flat cyan, blue / white)

On Android 14+ the broken lines use HDR, so they shine brighter than the rest of the screen
(least noticeable when the phone is already at full brightness).

It's pinned to the physical panel (rotating the phone doesn't move it) and it only shows on
the inner screen: fold the phone and the cover screen looks fine, open it and it's still broken.

## Install & use
1. Download `CrackPrank.apk` on the phone and install it (allow "Install unknown apps").
2. Open **Crack**: it opens straight to a Duo-style lock screen (big clock over your own
   wallpaper). Unfold the phone and press volume to break it. Tap to hide/show the clock,
   double-tap to repair, long-press for settings.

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
- The app also has a **Repair now** button, an optional faint snap sound, and a
  no-setup "fake home screen" mode that only works inside the app.

## Build
`./gradlew assembleRelease` (needs the Android SDK; the GitHub Action builds it too).
