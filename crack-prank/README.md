# Crack Prank (Android)

Looks like your home screen. Press a volume button and the fold "fails", like the
viral foldable crease-crack photos: a thin line appears down the hinge and a glowing
cyan line of dead pixels shoots from the crease to the edge (with a tiny snap + buzz).

Each press makes it worse: 1) cyan line, 2) a second line on the other side,
3) a black dead-pixel patch spreading out from the crease, 4+) more coloured lines.

![preview](preview.png)

## Install
1. Download `CrackPrank.apk` on the phone and open it (allow "Install unknown apps" for your browser/Files when asked).
2. Open **Crack**.

## Use
- **Background:** by default the app shows your real wallpaper. To make it look exactly like
  your home screen (icons and all), screenshot your home screen, open the app, **long-press**,
  and pick that screenshot. Do this once folded and once unfolded — the Pixel Fold's outer and
  inner screens each remember their own screenshot and swap automatically.
- **Volume up/down:** break the screen a bit more (the volume slider never appears).
- **Double-tap:** repair the screen.
- **Back / swipe up:** exit.

## Build
`./gradlew assembleRelease` (needs the Android SDK; the GitHub Action builds it too).
