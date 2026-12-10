# Evilify

A music player where every song is terrible. Red, not green. Android APK in `dist/evilify.apk`.

**Install:** copy `dist/evilify.apk` to your phone, open it, and allow "install unknown apps" when asked.

## The catalogue (all original, all bad)
- **Oh My God I Can't Believe This** – the whole song is that one sentence. Has a key change.
- **My Toaster Left Me** – country heartbreak about a toaster
- **The Bus Is Late (Live)** – a third-grade recorder concert
- **Is It Done Yet (Drop Mix)** – EDM where the drop is a microwave
- **I Stepped On A Lego** – 80s power ballad; the guitar solo is a kazoo
- **My Turn On The Aux** – a kid raps; the hi-hat drifts off-beat
- **The WiFi Password** – grandma reads it over lounge jazz
- **Evilify Premium Jingle** – it's an ad

## Evil features
Unskippable ads every two songs, shuffle that's mostly one song, a pause button that sometimes says "No.", search that always suggests the same song, liking a song un-likes another, Premium costs one soul, and a Wrapped you shouldn't share.

## Rebuilding
`tools/gen_songs.py` synthesizes the songs (numpy + espeak-ng + ffmpeg), `tools/gen_art.py` draws the covers and icon, and `./build.sh` packages the APK without Gradle (see the apt packages listed at the top of the script).
