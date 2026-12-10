# Bubble Keys

An Android keyboard where every key is a drop of water. Press a key and it squashes under your finger, then wobbles back into shape. The keys bend the background behind them the way real water does.

<p align="center">
  <img src="docs/demo.gif" width="400" alt="Typing on Bubble Keys: each key squashes and springs back, with a preview bubble above">
</p>

<p align="center"><a href="docs/demo.mp4">Watch the full-quality video</a></p>

<p align="center">
  <img src="docs/keyboard.png" width="32%" alt="The letter keys as glass drops over a photo background">
  <img src="docs/emoji.png" width="32%" alt="The emoji picker">
  <img src="docs/settings.png" width="24%" alt="The Bubble Keys settings page">
</p>

## What it does

- **Water keys.** On Android 13 and newer, a GPU shader draws each key as a real refracting drop: it bends the light, casts a shadow and squashes when pressed. Older phones get a painted version of the same look.
- **Your own background.** Pick any photo from your gallery and the keys sit on it like drops on glass.
- **Emoji picker.** All of Unicode's emoji in their usual groups, with a recently used row. Emoji your phone can't draw are hidden.
- **Voice typing.** The mic key dictates through the phone's own speech service. Words show up as you speak, and the key pulses with your voice.
- **Small touches.** A bubble sound you can turn off, key previews, auto-capitals, delete that repeats when held, and an enter key that turns into Search, Send, Go, Next or Done to match the text box.
- **Shortcut to settings.** Hold the emoji key to open the Bubble Keys page.

## Install

You need Android 9 or newer.

1. Build it (below) or get an APK, and install it.
2. Open the Bubble Keys app and tap **Set as default keyboard**.
3. Turn on Bubble Keys in the list, go back, and tap **Switch to Bubble Keys now**.

The first time you tap the mic, the app asks once for microphone access, then sends you back to where you were.

## Build

You need JDK 17 and the Android SDK (compile SDK 36).

```sh
./gradlew assembleRelease
adb install -r app/build/outputs/apk/release/app-release.apk
adb shell ime set app.bubblekeys/.BubbleIme
```

The release build is minified and signed with the debug key, so it's for your own phone, not the Play Store. Reinstalling resets the chosen keyboard, so the last line picks it again.

## How it's built

Plain Kotlin with no AndroidX. The keyboard is one custom `View`.

- `BubbleIme.kt`: the keyboard service. Typing, shift and auto-caps, the enter action, voice typing and the emoji panel.
- `KeyboardView.kt`: lays out the keys and handles touch: multi-touch, sliding between keys, long press and repeating delete.
- `Droplet.kt`: the spring physics of each drop.
- `WaterShader.kt`: the AGSL shader for the water look (Android 13+). `DropletPainter.kt` is the fallback for older phones.
- `EmojiPanel.kt` and `Emojis.kt`: the emoji picker. The list in `assets/emoji.txt` is built from Unicode's `emoji-test.txt` 16.0.
- `Dictation.kt`: voice typing through `SpeechRecognizer`.
- `Backgrounds.kt`: the glass background, from a photo or the built-in night look.
- `design/`: the browser test pages used to tune the drop shape and the water.

## Privacy

Bubble Keys has no internet permission and sends nothing anywhere. Voice typing is the one exception, and it goes through your phone's speech service, which is Google's on most phones. Depending on the phone and the language, that service may send your audio to Google's servers.
