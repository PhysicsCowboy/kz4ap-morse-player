# Morse Player

An Android app that plays books as Morse code. It opens an EPUB or text file, cleans it up,
abbreviates some words, and sends it with PARIS timing at a speed that creeps upward. It replaces the
chain EPUB -> text -> OCRClean.py -> MorseAbbreviate.py -> gus_morse -> MP3 files -> podcast app.

The design, with formulas and the reasons behind the defaults, is in [docs/DESIGN.md](docs/DESIGN.md).

## Using it

- **Add book** takes an EPUB or a text file. The summary afterward lets you choose the sections and lists any
  characters that cannot be sent.
- **Back** goes back 40 characters to the start of a word. **Double-tap it** to have the
  passage read aloud, then the Morse resumes from there. Three or more quick taps just go back that many times. A headset's "previous" button does the same.
- **Tap a word**, then **Play from here**, to jump to it. A long press does both at once. **Tap a [†]** to read a note that is not being sent.
- **The magnifying glass** finds text in the book. The arrows step through the matches, and **Play from here** jumps to one.
- The button at the top switches between the original text and the text as sent.
- The list button shows the sections. Unchecked ones are skipped.
- **Settings** has the speed, how fast it rises, back distance, abbreviations, characters, notes, voice and tone.
- **If a Bluetooth headset distorts at random moments,** turn off "HD audio" for it in Android's Bluetooth settings.

## Building

Needs a JDK (Android Studio's bundled one works; point `JAVA_HOME` at its `jbr` folder) and the Android SDK.

    gradlew :core:test              text, timing and import tests, no phone needed
    gradlew :app:assembleRelease    app/build/outputs/apk/release/app-release.apk
    gradlew :core:test -PepubDir=C:/some/folder    runs the importers over real books and prints a summary

The release build is signed with the building machine's debug key. An APK built on a different computer
has a different key, and Android will not install it over the first one without uninstalling, which
deletes the books and places.

## Layout

- `core/`: plain Kotlin, no Android. Import, character substitution, abbreviations, sequencing, timing, tone.
- `app/`: storage, audio output, text-to-speech, media controls, screens.

## License

GPL-3.0-or-later; see `LICENSE`.
