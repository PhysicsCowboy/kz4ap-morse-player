# Morse Player

An Android app that plays books as Morse code. Give it an EPUB or a text file, and it sends the book
as Morse at the speed you choose, highlights each word as it is sent, and remembers your place.

It is meant for people who already copy Morse by ear and want something longer to listen to. It does not
teach the code.

**[Download the latest version](https://github.com/PhysicsCowboy/kz4ap-morse-player/releases/latest)** (Android APK). [What changed in each version](CHANGELOG.md)

<img src="docs/images/original.png" width="270" alt="The player showing the book's original text, with the current word and letter highlighted"> <img src="docs/images/as-sent.png" width="270" alt="The same page as it is sent in Morse, in capitals and with some words abbreviated">

*The same page as the original text (left) and as it is sent, with abbreviations (right).*

## Features

- **EPUB and plain text.** You choose which chapters to include. Copy-protected EPUBs cannot be opened.
- **Standard (PARIS) timing** from 5 to 150 wpm, with adjustable tone and rise time.
- **Farnsworth spacing** for those still building up speed: fast characters with longer gaps between them.
- **Constant or rising speed.** The speed stays put unless you ask for a slow increase, such as 0.01 wpm every
  few minutes.
- **Go back and hear it again.** The back button repeats the last few words. Double-tap it to have them read
  aloud in a normal voice, in the book's own language, so you can check your copy without looking.
- **Abbreviations.** Common words can be shortened the way operators do (AND to ES, YOU to U). You can edit the
  list and set how often abbreviations are used, from never to always, or turn them off for a single book. The built-in
  list is English, so they start off for books in other languages.
- **Accents and symbols** are converted to characters that Morse has. That list can be edited too.
- **Footnotes and endnotes** can be sent where they occur, marked with a short signal, or left out.
- **Search** for any phrase and play from there.
- **Works with the screen off,** from the lock screen and from headset buttons.

## Installing

Morse Player is not in the Play Store. Download the APK from the
[Releases page](https://github.com/PhysicsCowboy/kz4ap-morse-player/releases) on your phone and open it. Android will ask you to
allow installing apps from your browser or file manager, and may warn that the app is unknown.

It is made for Android 8 or later, but has been tested mainly on Android 16.

If Android's warnings or waiting period keep you from installing this, please
[open an issue](https://github.com/PhysicsCowboy/kz4ap-morse-player/issues). If enough people run into it, I'll register the
app with Google.

## Using it

1. Tap **Add book** and pick a file. Check the list of sections, then open the book.
2. Set your speed in **Settings**. It starts at 20 wpm. Each time a word could be abbreviated,
   there is a 50% chance that it is; you can change that too.
   If you are newer to Morse, turn on **Farnsworth spacing**, and set the chance of abbreviating to 0.
3. Press play.

While listening:

- **Back** and **Forward** move 40 characters, which you can change. On a headset, use "previous" and "next".
- **Double-tap Back** to have the passage read aloud. Three or more quick taps go back that many times.
- **Tap a word,** then **Play from here**, to jump to it.
- **Tap [†]** to read a note that is not being sent.
- **Original / As sent** switches between the book's own text and the text with abbreviations.
- The **magnifying glass** searches the book.
- The **list button** shows the book's details: its chapters, which of them to skip, its language, and whether to use
  abbreviations. **Details** in the **⋮** menu beside a book opens the same page.

If Morse sounds distorted at random moments over a Bluetooth headset, try turning off "HD audio" for that headset
in Android's Bluetooth settings.

## Building

You need the Android SDK and a JDK. Android Studio includes both; to build from the command line, point
`JAVA_HOME` at its `jbr` folder.

    ./gradlew :app:assembleRelease    # writes app/build/outputs/apk/release/app-release.apk
    ./gradlew :core:test              # runs the tests; no phone needed

An APK you build is signed with your own computer's debug key, so Android will not install it over the published one.
Uninstalling that one first deletes its books and places.

The code is in two parts: `core/` turns a book into Morse and has no Android code, and `app/` is the player.
[docs/DESIGN.md](docs/DESIGN.md) explains how it works in detail.

## License

GPL-3.0-or-later; see `LICENSE`.
