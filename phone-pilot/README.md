# Phone Pilot

An Android app that lets Claude use your phone. You type a task, such as "set an alarm for 7:30 tomorrow". Claude looks
at the screen, taps, swipes, types and opens apps until it is done, much like Claude's computer use on a PC.

![You type a task, Claude does it with a Stop button always in view, and it asks before it sends a message](docs/screens.png)

**Download: [dist/PhonePilot-1.0.apk](dist/PhonePilot-1.0.apk)** (Android 11 or newer)

This is an unofficial app. It is not made by Anthropic.

## What you need

- An Android phone with Android 11 or newer.
- A Claude **API key**. You pay Anthropic for what you use, and it is separate from a Claude Pro or Max plan.

## Install

1. Open the APK file on your phone.
2. If Android asks, allow your browser or file app to install unknown apps, then go back and tap **Install**.

Google makes installing an app like this hard on purpose, because scammers also like apps that can operate a whole phone.
Depending on your phone and country you may see one of these:

- **Play Protect warns about an unknown app:** tap **More details**, then **Install anyway**.
- **"App blocked to protect your device", with only an OK button:** open the Play Store, tap your picture, then
  **Play Protect**, then the gear at the top. Switch off **Scan apps with Play Protect**, install Phone Pilot, and switch
  the scan **back on** straight away.
- **The developer isn't verified** (Brazil, Indonesia, Singapore and Thailand since 30 September 2026, everywhere during
  2027): use the [advanced flow](https://developer.android.com/developer-verification) in Android's Developer options.

If you have a computer and a cable, `adb install PhonePilot-1.0.apk` gets around all three.

## Set up

The app's first screen walks you through this.

1. **Add your Claude API key.** Go to [platform.claude.com](https://platform.claude.com/keys/api-keys), add some credit
   under Billing, and create a key. If you are asked how to connect, choose *Somewhere else*. For *Scope*, choose a
   workspace such as *Default*, not *Organization*. Copy the key and paste it in the app.
2. **Turn on phone control.** Tap **Turn on**, find Phone Pilot in the list (on some phones under *Installed apps* or
   *Downloaded apps*), and switch it on.
   If Android says this is a *restricted setting*: tap **App info** in Phone Pilot, tap the three dots at the top right,
   choose **Allow restricted settings**, and switch it on again. The option only appears after the first attempt.
3. **Allow notifications**, if you want to hear when Claude has a question or is finished.

## Use

Type what you want and tap **Start**. A small box shows what Claude is doing. You can drag it out of the way.

**To stop Claude at any time:** tap the red **Stop** button, press **volume down**, or turn off the screen.

Claude asks you before it sends, calls, buys, installs or deletes something, or gives an app a permission. It never
types into password fields and hands those steps to you. On Android 16 and later, only your own finger can answer
Android's permission questions, so a card then says that it is your turn. When Claude is finished, you can reply to go on
with the same conversation.

Things that work well: finding and changing settings, looking things up, filling in forms, moving information from one
app to another. It is slower than doing it yourself, and it can make mistakes, so keep an eye on anything that matters.

## Cost and data use

Rough estimates for a task of 10 steps: about 20 cents with Opus 5.6 (the default), 10 cents with Sonnet 5.6 and 1 cent
with Haiku 5.5. Long tasks cost more per step. The app shows a running estimate, and you can set a spending limit in the
Anthropic console.

Every request sends the pictures so far again, so the data adds up: roughly 3 to 10 MB for a task of 10 steps and 30 to
80 MB for one of 30. Use Wi-Fi for long tasks.

## Privacy and safety

- While a task runs, pictures of your screen and the text on it go to Anthropic, with your own API key, and nowhere
  else. Close anything you don't want seen before you start. Anthropic keeps API data for 30 days with these models.
- While no task runs, the app does nothing: it takes no pictures and gets no information about the screen.
- The API key is encrypted on the phone and left out of backups. Conversations are not saved.
- Text on the screen, such as a message or web page, could try to trick Claude into doing something. Claude is told to
  ignore such instructions, and the app asks you before buttons like Send, Pay or Delete. That check goes by English
  button names, so be more careful if your phone uses another language. Don't leave Claude alone with banking apps.
- Claude can't operate Phone Pilot itself, so it can't change these safety settings.
- You can switch off phone control at any time under Settings > Accessibility > Phone Pilot.

## If something doesn't work

- **"App not installed" when updating:** the new version was signed with another key. Uninstall the old one first.
- **Phone control can't be switched on, even after allowing restricted settings:** Android's Advanced Protection mode
  blocks this kind of app. It only works with that mode off.
- **Phone control switches itself off:** some phones stop apps to save battery. Set Phone Pilot to *Unrestricted* under
  App info > Battery.
- **The picture is black in some apps:** banking and streaming apps block screenshots. Claude then goes by the text on
  the screen, which doesn't always work.

## For developers

Kotlin, no server. The app talks to the Claude API with Anthropic's Java SDK and to the phone through an accessibility
service.

| Part | Where |
|---|---|
| Agent loop, prompt, tools, API requests | `app/src/main/java/app/phonepilot/claude` |
| Screenshots, touches, typing, reading the screen | `app/src/main/java/app/phonepilot/phone` |
| Screens and the status box | `app/src/main/java/app/phonepilot/ui` |
| Stand-in Claude server for tests on an emulator | `tools` |

```sh
./gradlew :app:testReleaseUnitTest    # logic tests, against a strict local stand-in for the API
./gradlew :app:assembleRelease        # needs a signing key, see app/build.gradle.kts
./gradlew :app:installMock            # the same app, talking to tools/pretend_claude.py instead of Claude
python3 tools/touch_check.py /tmp/t   # checks on an emulator that touches land where they are aimed
```

The mock version uses plain HTTP, so it can't show problems that only occur with HTTPS. Try the release version, too,
before you give it to anyone.
