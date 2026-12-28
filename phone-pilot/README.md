# Phone Pilot

An Android app that lets Claude use your phone. You ask Claude something like "set an alarm for 7:30 tomorrow on my
phone". Claude looks at the phone's screen, taps, swipes, types and opens apps until it is done, much like Claude's
computer use on a PC.

It works with **your own Claude account**. There is no API key and no extra bill: your normal Claude app does the
thinking, and Phone Pilot is the connector that lets it reach the phone.

![Claude asks before it starts, works with a Stop button always in view, and shows the result](docs/screens.png)

**Download: [dist/PhonePilot-2.0.1.apk](dist/PhonePilot-2.0.1.apk)** (Android 11 or newer)

This is an unofficial app. It is not made by Anthropic or ngrok.

## What you need

- An Android phone with Android 11 or newer.
- A Claude account. Custom connectors work on every plan. The free plan allows one connector and has low usage limits, and
  using a phone takes many steps, so a paid plan is much more useful.
- A free [ngrok](https://ngrok.com) account. ngrok gives your phone the internet address that Claude needs to reach it.

## Install

1. Open the APK file on your phone.
2. If Android asks, allow your browser or file app to install unknown apps, then go back and tap **Install**.

If you had version 1, just install this one over it.

Google makes installing an app like this hard on purpose, because scammers also like apps that can operate a whole phone.
Depending on your phone and country you may see one of these:

- **Play Protect warns about an unknown app:** tap **More details**, then **Install anyway**.
- **"App blocked to protect your device", with only an OK button:** open the Play Store, tap your picture, then
  **Play Protect**, then the gear at the top. Switch off **Scan apps with Play Protect**, install Phone Pilot, and switch
  the scan **back on** straight away.
- **The developer isn't verified** (Brazil, Indonesia, Singapore and Thailand since 30 September 2026, everywhere during
  2027): use the [advanced flow](https://developer.android.com/developer-verification) in Android's Developer options.

If you have a computer and a cable, `adb install PhonePilot-2.0.1.apk` gets around all three.

## Set up

The app's first screen walks you through this. You do it once.

1. **Turn on phone control.** Tap **Turn on**, find Phone Pilot in the list (on some phones under *Installed apps* or
   *Downloaded apps*), and switch it on.
   If Android says this is a *restricted setting*: tap **App info** in Phone Pilot, tap the three dots at the top right,
   choose **Allow restricted settings**, and switch it on again. The option only appears after the first attempt.
2. **Give the phone an address.** Tap **Get address**, make a free ngrok account, copy the code under
   [Your Authtoken](https://dashboard.ngrok.com/get-started/your-authtoken) and paste it in the app.
3. **Add the phone to Claude.** Tap **Show me how**. In short:
   - Open [claude.ai/customize/connectors](https://claude.ai/customize/connectors) in the browser, on the phone or on a
     computer. Tap **Add**, then **Add custom connector**.
   - Paste the address from the app and continue. Choose **API key** as the sign-in method, paste the key from the app, and
     send it as **Authorization: Bearer**. "API key" is only what Claude's page calls it: this one is made up by Phone
     Pilot and costs nothing.
   - Open the new connector and set its tool permissions to **Always allow**. Otherwise Claude waits for you in its own app
     before every single tap.
4. **Allow notifications**, if you want to hear when Claude has a question or is finished.

## Use

Ask Claude in a chat, in the app or at claude.ai: "Use Phone Pilot to turn on dark mode on my phone." Or type the task in
Phone Pilot and tap **Send to Claude**, which opens Claude with your task filled in.

The phone must be unlocked. When Claude wants to start, the phone asks you first. Then a small box shows what Claude is
doing. You can drag it out of the way.

**To stop Claude at any time:** tap the red **Stop** button, press **volume down**, or turn off the screen.

Claude asks you before it sends, calls, buys, installs or deletes something, or gives an app a permission. It never
types into password fields and hands those steps to you. On Android 16 and later, only your own finger can answer
Android's permission questions, so a card then says that it is your turn.

Things that work well: finding and changing settings, looking things up, filling in forms, moving information from one
app to another. It is slower than doing it yourself, and it can make mistakes, so keep an eye on anything that matters.
Every step counts towards your Claude plan's usage limits, and every picture stays in the chat, so start a new chat for a
new task.

## Privacy and safety

- While Claude uses the phone, pictures of your screen and the text on it go through ngrok to your Claude account, and
  become part of that chat. Close anything you don't want seen before you start.
- While Claude isn't using it, the app does nothing: it takes no pictures and gets no information about the screen.
- The address is public, but it only answers to the key, which is made on your phone and known only to your Claude
  account. Whoever has both could ask to use the phone, and you would then see the question on the screen. If you ever
  shared them by mistake, tap **New key** under Settings.
- The phone is only connected while the screen is on and phone control is on. The switch at the top of the app
  disconnects it completely.
- The key and the ngrok code are encrypted on the phone and left out of backups.
- Text on the screen, such as a message or web page, could try to trick Claude into doing something. Claude is told to
  ignore such instructions, and the app asks you before buttons like Send, Pay or Delete. That check goes by English
  button names, so be more careful if your phone uses another language. Don't leave Claude alone with banking apps.
- Claude can't operate Phone Pilot itself, so it can't change these safety settings.
- You can switch off phone control at any time under Settings > Accessibility > Phone Pilot.

## If something doesn't work

- **Claude says that it can't reach the connector:** unlock the phone and open Phone Pilot. The card at the top has to
  say **Ready for Claude**.
- **Claude doesn't use the phone:** in the chat, tap **+**, then **Connectors**, and switch Phone Pilot on. Mention it by
  name: "Use Phone Pilot to…".
- **Claude stops after every step:** set the connector's tool permissions to **Always allow**.
- **Claude stops when you leave its app:** ask it from claude.ai on a computer instead, and watch the phone.
- **"App not installed" when updating:** the new version was signed with another key. Uninstall the old one first.
- **Phone control can't be switched on, even after allowing restricted settings:** Android's Advanced Protection mode
  blocks this kind of app. It only works with that mode off.
- **Phone control switches itself off:** some phones stop apps to save battery. Set Phone Pilot to *Unrestricted* under
  App info > Battery.
- **The picture is black in some apps:** banking and streaming apps block screenshots. Claude then goes by the text on
  the screen, which doesn't always work.

## For developers

Kotlin, no server of its own. The app is an MCP server (Streamable HTTP, stateless) that listens on the phone itself.
ngrok's Java SDK gives it a public address, and an accessibility service does what Claude asks.

| Part | Where |
|---|---|
| Web server, MCP, tools, tunnel | `app/src/main/java/app/phonepilot/connector` |
| Screenshots, touches, typing, reading the screen | `app/src/main/java/app/phonepilot/phone` |
| Screens and the status box | `app/src/main/java/app/phonepilot/ui` |
| When Claude may do something, and Stop | `app/src/main/java/app/phonepilot/Pilot.kt` |

```sh
./gradlew :app:testReleaseUnitTest    # logic tests
./gradlew :app:assembleRelease        # needs a signing key, see app/build.gradle.kts
adb forward tcp:8765 tcp:8765         # then any MCP client can use http://127.0.0.1:8765/mcp
```

`tools/touch_check.py` plays Claude's part and checks on a real screen that taps, swipes and typed text end up where they
should.

ngrok's native code only exists for ARM, so on an x86 emulator use an image that can translate ARM code, such as
`system-images;android-34;google_apis;x86_64`. The build type `pretend` connects to a stand-in for ngrok's server in
`tools/pretend-ngrok`, so that the whole way can be tested without an account:

```sh
cd tools/pretend-ngrok && ./run.sh    # makes a certificate, and waits for the app
./gradlew :app:installPretend         # the same app, connecting to it. Any code of 20 characters will do
curl http://127.0.0.1:8080/           # plays the public address
```
