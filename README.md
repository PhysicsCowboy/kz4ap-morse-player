# Morse Player

An Android app that plays books as Morse code. Give it an EPUB or a text file, and it sends the book
as Morse at the speed you choose, highlights each word as it is sent, and remembers your place.

It is meant for people who already copy Morse by ear and want something longer to listen to. It does not
teach the code.

## Features

- **EPUB and plain text.** You choose which chapters to include. Copy-protected EPUBs cannot be opened.
- **Standard (PARIS) timing** from 5 to 150 wpm, with adjustable tone and rise time.
- **Constant or rising speed.** The speed stays put unless you ask for a slow increase, such as 0.01 wpm every
  few minutes.
- **Go back and hear it again.** The back button repeats the last few words. Double-tap it to have them read
  aloud in a normal voice, so you can check your copy without looking.
- **Abbreviations.** Common words can be shortened the way operators do (AND to ES, YOU to U). You can edit the
  list and set how often abbreviations are used, from never to always.
- **Accents and symbols** are converted to characters that Morse has. That list can be edited too.
- **Footnotes and endnotes** can be sent where they occur, marked with a short signal, or left out.
- **Search** for any phrase and play from there.
- **Works with the screen off,** from the lock screen and from headset buttons.

## Installing

There is no ready-made download yet, so you need to [build it](#building). It runs on Android 8 or later.

## Using it

1. Tap **Add book** and pick a file. Check the list of sections, then open the book.
2. Set your speed in **Settings**. It starts at 20 wpm. Each time a word could be abbreviated,
   there is a 50% chance that it is; you can change that too.
3. Press play.

While listening:

- **Back** and **Forward** move 40 characters, which you can change. On a headset, use "previous" and "next".
- **Double-tap Back** to have the passage read aloud. Three or more quick taps go back that many times.
- **Tap a word,** then **Play from here**, to jump to it.
- **Tap [†]** to read a note that is not being sent.
- **Original / As sent** switches between the book's own text and the text with abbreviations.
- The **magnifying glass** searches, and the **list button** shows the chapters.

If Morse sounds distorted at random moments over a Bluetooth headset, try turning off "HD audio" for that headset
in Android's Bluetooth settings.

## Building

You need the Android SDK and a JDK. Android Studio includes both; to build from the command line, point
`JAVA_HOME` at its `jbr` folder.

    ./gradlew :app:assembleRelease    # writes app/build/outputs/apk/release/app-release.apk
    ./gradlew :core:test              # runs the tests; no phone needed

The APK is signed with your own computer's debug key. Android will not install it over a copy built on another
computer, and uninstalling that copy deletes its books and places.

The code is in two parts: `core/` turns a book into Morse and has no Android code, and `app/` is the player.
[docs/DESIGN.md](docs/DESIGN.md) explains how it works in detail.

## License

GPL-3.0-or-later; see `LICENSE`.
