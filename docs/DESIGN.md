# Design

Each choice below is marked **derived** (follows from a definition), **measured**, or **heuristic**
(a judgment that could reasonably be different).

## Pipeline

    EPUB or text file
      -> importer: sections, notes, paragraphs          once, at import; stored as text.txt + book.json
      -> CharMap: every character to sendable form       per paragraph, while playing
      -> Abbreviations: random but repeatable            per paragraph, while playing
      -> Sequencer: characters, gaps, paragraph BTs
      -> MorseSynth: 48 kHz 16-bit mono samples
      -> AudioTrack

The stored text keeps its original characters. **Every position in the app is an offset into that
text**, and each sent character carries the source range it came from. So the highlight, the voice and
the saved place keep working when abbreviations, substitutions or note settings change mid-book.

## Timing

PARIS timing (**derived** from the definition: "PARIS" plus its word space is 50 units, sent `wpm`
times a minute):

    unit = 1.2 / wpm seconds
    dit 1, dah 3, gap inside a character 1, between characters 3, between words 7

The synthesizer keeps one fractional sample clock for a whole session, so rounding does not
accumulate. `PlaybackTest` measures the rendered audio at half amplitude at 20, 53.1 and 60.5 wpm.

### Converting speeds from gus_morse

gus_morse does not use PARIS timing. **Measured** from two of the MP3 files (medians, at half amplitude):

| | nominal 52.10 | nominal 53.10 | in units of 1/wpm s | PARIS |
|---|---|---|---|---|
| dit plus following gap | 38.46 ms | 37.73 ms | 2 | 2 (units of 1.2/wpm s) |
| gap between characters | 78.19 ms | 76.73 ms | 4 | 3 |
| gap between words | 155.01 ms | 152.11 ms | 8 | 7 |

This matches its source: the dit is `1/wpm` seconds instead of `1.2/wpm`, and each character's
trailing element gap is added to the character gap instead of being part of it. PARIS then takes
55 of its units, which gives (**derived**, ignoring its extra sample per element, about 0.4%):

- same overall speed: PARIS wpm = 1.2 x 50/55 x nominal = **1.091 x nominal**
- same character speed: PARIS wpm = 1.2 x nominal

Check on real audio (**measured**): an independent decoder read one of those MP3 files (nominal 53.10) back into
text, 18,301 PARIS units in 379.39 s, which is 57.89 wpm. The app's code sending the same decoded text at 57.8
takes 379.49 s and decodes to the same 358 words. Characters are slower (dit 20.8 ms, was 18.9) and the gaps
between characters shorter (62 ms, was 77).

A new installation starts at 20 wpm with no speed increase; the numbers above are for setting it to match gus_morse.

### Tone

Raised-cosine edges, 0 to 100% in 4 ms by default, limited to one unit. Marks are timed between their
half-amplitude points, so the rise time does not change the weighting. gus_morse uses 1.4 ms linear
edges (15 samples at 11025 Hz), which are wider in bandwidth. The 4 ms value is a **heuristic**. Default 600 Hz.

### Speed increase

    wpm += step x (seconds of new material) / (60 x minutes)

applied after every character, so it is continuous. Defaults: step 0 (constant speed), 6.5 minutes. The gus_morse routine
was 0.01 wpm per file. Its files were labeled 7.995 minutes but averaged 6.46 and 6.52 minutes in two books,
**measured** from their sizes at the bit rate of the two decoded files.

In Settings the two numbers form one sentence, "Add 0.01 wpm every 6.5 minutes", with the time to gain 1 wpm
(minutes / step) worked out below it.

"New" means at or beyond the furthest point played, so replaying after a back press does not raise
the speed. Choosing a place by hand (long press, section list) starts counting from there. The speed is one
number for all books.

## Characters

`charmap.txt` holds the substitutions from OCRClean.py, MorseAbbreviate.py and gus_morse plus others,
and is editable in the app. For each character, in order:

1. Whitespace of any kind becomes a space, and runs of spaces become one.
2. The substitution list, after Unicode NFC composition, so `e` + combining accent equals `é`.
   An entry for a letter in one case serves the other case too, unless that has its own entry. Every accented
   Latin letter in Unicode's Latin blocks is listed, with its base letter, so that it can be seen and changed.
3. Characters that have a Morse code are sent as they are.
4. NFKD decomposition: accents fall off, ligatures and full-width forms become plain letters.
5. Greek and Cyrillic words are transliterated. A Greek letter standing alone is named (α -> ALPHA).
6. Anything left is not sent. It is counted at import and listed with its Unicode name.

A replacement's leading space is sent only after a letter or digit: 29½ -> `29 1/2`, (½) -> `(1/2)`. Neighboring
superscripts share one pair of parentheses: 10¹² -> `10(12)`. Subscripts are sent plainly: H₂O -> `H2O`. The
importer turns numbers in `<sup>` into superscript characters, so 10<sup>4</sup> does not become 104, except in
fractions written as 1<sup>1</sup>/<sub>2</sub>.

Multi-character entries (`. . .` -> `...`) are applied after that. Differences from the old chain:
`*`, `_` and `|` are dropped, `#` is sent as NR, and brackets are sent as parentheses.

## Abbreviations

The list and its file format are MorseAbbreviations.txt's, with an optional third column for a
per-entry probability. Matching is whole-word, case-insensitive, and longest phrase first, so the
order of the list does not matter. If a phrase is not substituted, shorter ones inside it get their own draw.

Each occurrence is a separate draw with the set probability (0.5 by default), but the draw is a
SplitMix64 hash of (book seed, source offset, phrase) instead of a random stream. A passage therefore
comes out the same every time it is replayed, and raising the probability only adds substitutions.

## Importing EPUBs

The rules come from comparing the archived EPUB conversions with their hand-edited versions.

- Sections come from the table of contents. Titles that were always cut by hand (cover, copyright,
  praise, "also by", index, notes, bibliography and so on) start out skipped. Nothing is
  deleted: the summary shown after adding a book and the section list both let the listener choose. The contents
  page is sent, since four of the ten hand-edited books kept it.
- A chapter that opens with a bare number ("1", "| 1 |") gets "Chapter 1".
- A short line that begins or ends at least 40% of the files (and at least 5) is a site stamp and is
  removed (**heuristic**).
- A copy-protected EPUB is refused with a message.

Check against the hand-edited text, with default settings (words that differ, **measured** with a word diff):

| Book | Words | Only in edited | Only in app | Mostly |
|---|---|---|---|---|
| A | 114,120 | 19 | 0 | title lines |
| B | 152,672 | 16 | 0 | title lines |
| C | 93,615 | 267 | 337 | note numbers removed from the text; contents page |
| D | 37,650 | 35 | 31 | "Chapter" added |
| E | 186,784 | 38 | 23 | a line of vertical bars |
| F | 85,431 | 636 | 19 | photo section skipped |
| G | 110,664 | 29 | 551 | photo captions |
| H | 64,807 | 19 | 148 | contents page, a publisher's sign-up page |

### Notes

Each note is placed in the text where it is referenced, as ` [note]`, and recorded with its kind.
For each kind the listener chooses: send it in parentheses, send only a mark in its place (a word of its own,
`FN` by default), or leave it out. The reader shows a note that is not sent as [†], and tapping that, or the
mark in the as-sent view, opens it. The mark's source range is the whole note. `FN` was chosen because it is not a
word and does not resemble punctuation in Morse; how it sounds at speed has not been tried (**heuristic**).

| How the book links it | Placed |
|---|---|
| A linked marker in the text (`*`, `†`, a superscript, bracketed or plain number) | exactly at the marker |
| An endnote that links back to an unmarked phrase | at the end of that sentence |
| A number in the text and a numbered note at the end of the chapter or book, with no link | at the number, if the numbering agrees |
| Neither a link nor a number | cannot be placed; stays in the skipped Notes section |

For the unlinked numbers, the references and the notes are each split into runs counting up from 1, normally one
run per chapter. The runs are paired in order, only if there are equally many, and a pair of different lengths is
left alone. A superscript right after a digit or a one- or two-letter word is taken for an exponent (**heuristic**).

Notes at the end of a chapter are found by a line that says only "Notes". Once they are placed in the text they are
removed from the chapter's end, and so is that line.

Kinds: **marked with a symbol** (`*`, `†`; sent by default, as in the hand-edited books), **explains something** and
**only cites a source** (both left out by default). Whether the printed book had a numbered note at the foot of
the page or at the back is not recorded reliably in an EPUB, so the app does not try to say. The last two kinds are told apart by a
**heuristic**: under 8 words, or under 55% ordinary lowercase words, is a citation. The end of a
sentence is also found by rule, and can be fooled by an unusual abbreviation.

## Text files

UTF-8, UTF-16 with a byte-order mark, or Windows-1252. Blank lines separate paragraphs. Three or more
blank lines followed by a heading-like line start a section (**heuristic**). "Rebuild paragraphs"
applies OCRClean.py's rules for PDF and OCR text. Without a dictionary on the phone, a word hyphenated
across lines is joined if the joined form occurs elsewhere in the same book.

## Paragraph breaks

One BT per blank line, at most three, each followed by a 7-unit gap plus an optional extra pause after the last.

## Back, forward and the voice

Back moves a set number of *sent* characters (word spaces count as one, a paragraph break as one),
then to the start of that word.

A double tap on back reads the passage aloud. The first tap acts at once. The second is held for 400 ms
(adjustable, **heuristic**): if no third follows, the phone's text-to-speech reads the original text from where the
first tap led through the word that was playing at that tap, which is one back distance, and the Morse resumes
from where the reading began. If a third does follow, all of them count as ordinary presses, so tapping quickly
still goes back quickly. Only two quick steps back and no more are not possible; two slower ones are.

The voice can be chosen in the app. The choice applies to this app only; the engine is whichever one the phone uses.

## Search

Search looks in the original text, not the text as sent. Capitals, accents, line breaks, and the style of quotes and
dashes make no difference. A match cannot run from one paragraph into the next. Skipped sections and notes that are not
sent are left out, because playback cannot start there. It opens on the first match at or after the current place, and
the arrows wrap around at either end. Nothing moves until "Play from here", which counts as choosing a place by hand:
from there on, text counts as new for the speed increase.

## Playback on Android

- Sound is generated up to 4 seconds ahead (**heuristic**), so that the app can be held up that long without a gap;
  playback starts once the first half second is ready. Pausing or moving discards what has not been heard, so the
  buffer adds no delay. With the earlier half-second buffer, **measured** on the emulator, freezing the app for 300 ms
  left a gap; with 4 seconds a 3 s freeze did not.
- The highlight follows the output position reported by
  the device, including output delay where the device reports it.
- A media session gives lock-screen and headset control: previous and rewind are back, next and fast
  forward are forward. There is no seek bar there on purpose, since a stray touch would lose the place.
- Phone calls and spoken prompts pause playback and it resumes afterward. Unplugging headphones pauses it.
- The place and speed are saved every 5 seconds and at every pause or jump. Resuming repeats the
  character that was interrupted and goes on from there. After the app itself has been restarted, an interrupted
  abbreviation starts from its first letter.
- Morse distorts at random moments over one Bluetooth headset, which connects with LDAC at 96 kHz and an adaptive bit
  rate. **Observed**, December 2026: it is heard in the headset only, not from the speaker or in a recording of the
  phone's own audio; Morse played from a file in Spotify has it too, while music in Spotify does not; an old Morse MP3
  in a podcast player has it less often than the app; turning off "HD audio" for the headset in Android's Bluetooth
  settings ends it. None of the LDAC playback quality settings in Developer options cured it completely. So it comes
  from sending Morse over LDAC, not from how the app plays sound. Why is **not known**; a likely reason is that a lone
  tone with silent gaps hides codec noise much less than music does. Not tried: a longer rise time, and faint
  noise in the gaps like the residue in the old MP3s.
- 250 ms of silence precedes each start, because Bluetooth links tend to swallow the first sounds (**heuristic**).

## Not carried over

Farnsworth spacing, extra word spacing, Koch and jumbled practice, Spanish and Esperanto letters, and commands
embedded in the text (`*WPM=20*`). gus_morse also has code to turn Roman chapter numbers into Arabic ones,
but the line has already lost the whitespace its pattern needs, so it never runs; the app sends them as written.
