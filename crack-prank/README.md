# Crack Prank (Android)

Looks like your home screen. Press a volume button and the screen "shatters" —
cracks spread out from an impact point, with a glass-crack sound and a vibration.
Each press adds another crack.

![preview](preview.png)

## Install
1. Download `CrackPrank.apk` on the phone and open it (allow "Install unknown apps" for your browser/Files when asked).
2. Open **Crack**.

## Use
- **Background:** by default the app shows your real wallpaper. To make it look exactly like
  your home screen (icons and all), screenshot your home screen, open the app, **long-press**,
  and pick that screenshot. Do this once folded and once unfolded — the Pixel Fold's outer and
  inner screens each remember their own screenshot and swap automatically.
- **Volume up/down:** crack the screen (the volume slider never appears).
- **Double-tap:** repair the screen.
- **Back / swipe up:** exit.

## Build
`./gradlew assembleRelease` (needs the Android SDK; the GitHub Action builds it too).
