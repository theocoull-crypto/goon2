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

## Install & setup (once)
1. Download `CrackPrank.apk` on the phone and install it (allow "Install unknown apps").
2. Open **Crack** and tap **Open app info** → ⋮ (top right) → **Allow restricted settings**.
   (Android blocks accessibility for sideloaded apps until you do this. The ⋮ option only
   appears after you've tried the greyed-out Crack switch in Accessibility once.)
3. Tap **Open accessibility settings** → Downloaded apps → **Crack** → turn it on.

## Controls
- **Tap volume up/down:** break it more (the volume slider never shows up)
- **Hold volume down ~1 s:** repair
- **Hold volume up ~1 s:** disarm (volume keys work normally); re-arm in the app
- **Duo-style lock screen mode** (button in the app, needs no permissions): a full-screen
  lock screen like the one in the crack photos (big tall clock behind the scenery, date,
  flashlight/camera buttons) with the damage on top. Tap to switch wallpaper (desert dunes,
  night with an orange clock, purple waves); double-tap to repair. Wallpapers are drawn in code.

  ![lock screen](preview-lockscreen.png)
- The app also has a **Repair now** button, an optional faint snap sound, and a
  no-setup "fake home screen" mode that only works inside the app.

## Build
`./gradlew assembleRelease` (needs the Android SDK; the GitHub Action builds it too).
