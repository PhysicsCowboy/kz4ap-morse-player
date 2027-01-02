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
accumulate. `PlaybackTest` measures the rendered audio at half amplitude at 20, 53.1 and 60.5 wpm, and with
Farnsworth spacing at 10 wpm overall with 20 wpm characters and at 13 with 25.

Some other Morse programs do not use exact PARIS timing, so the same number can sound faster or slower here.

### Farnsworth spacing

Off by default. It follows the ARRL timing standard (Jon Bloom, KE3Z, QEX, April 1990,
http://www.arrl.org/files/file/Technology/x9004008.pdf). The listener sets an overall speed `s` and a faster character
speed `c`. PARIS has 31 units inside its characters and 19 in the gaps between characters and words, so (**derived**)

    unit inside characters = 1.2 / c seconds
    unit in the gaps       = (60 / s - 31 x 1.2 / c) / 19 seconds

PARIS then still takes 60 / s seconds, and the character and word gaps keep their 3 : 7 ratio. If `c` is not above `s`, timing
is standard. So as the overall speed rises, by hand or by the slow increase, the gaps shrink to normal and the
two meet. The pause after a BT stretches like any other gap. The default `c` of 20 wpm is a **heuristic**; ARRL has used 18 and 15.

### Tone

Raised-cosine edges, 0 to 100% in 4 ms by default, limited to one unit. Marks are timed between their
half-amplitude points, so the rise time does not change the weighting. The 4 ms value is a **heuristic**. Default 600 Hz.

### Speed increase

    wpm += step x (seconds of new material) / (60 x minutes)

applied after every character, so it is continuous. The default step is 0, so the speed
is constant unless the listener sets one. The default interval is 6.5 minutes (**heuristic**).

In Settings the two numbers form one sentence, "Add 0.01 wpm every 6.5 minutes", with the time to gain 1 wpm
(minutes / step) worked out below it.

"New" means at or beyond the furthest point played, so replaying after a back press does not raise
the speed. Choosing a place by hand (long press, section list) starts counting from there. The speed is one
number for all books.

## Characters

`charmap.txt` holds the default substitutions. The list is editable in the app. For each character, in order:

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

Multi-character entries (`. . .` -> `...`) are applied after that. By default `*`, `_` and `|`, which
usually mark formatting, are dropped, `#` is sent as NR, and brackets are sent as parentheses.

## Abbreviations

Each line of the list is a phrase, a tab and its abbreviation, with an optional third column for a
probability that applies to that entry alone. Matching is whole-word, case-insensitive, and longest phrase first, so the
order of the list does not matter. If a phrase is not substituted, shorter ones inside it get their own draw.

Each occurrence is a separate draw with the set probability (0.5 by default), but the draw is a
SplitMix64 hash of (book seed, source offset, phrase) instead of a random stream. A passage therefore
comes out the same every time it is replayed, and raising the probability only adds substitutions.

Each book also has a switch. Until the listener sets it, it follows the book's language: on for English or unknown, off for
anything else, because the built-in list is English and other languages have words that look the same (Italian "come" would
become CUM). Once set, it stays as set even if the language is changed. Off means that no entry is used, including those with
a probability of their own; those entries are still used when the set probability is 0.

## The language of a book

It is worked out when a book is added, or when a book added before version 0.7 is next opened or its details are
shown, and kept with the book as a code such as `it`. Android's own detector reads three samples of 2,000 characters taken at 1/4,
1/2 and 3/4 of the text. Its answer is used if its confidence is at least 0.8; otherwise the language tag in the EPUB
is. The text goes first because the tag is often a leftover default, except in a text under 500 characters, where
detection can be sure and wrong. These numbers are **heuristic**. Android 8 and 9 have no detector, so there only the tag
counts, and a text file's language is unknown. The listener can correct the language in the book's details. It decides the
voice and where the abbreviation switch starts, and nothing else.

## Importing EPUBs

The rules were worked out on ten books that had also been prepared for Morse by hand, by comparing the two texts.

- Sections come from the table of contents. Titles that a listener rarely wants (cover, copyright,
  praise, "also by", index, notes, bibliography and so on) start out skipped. Nothing is
  deleted: the book's details page lets the listener choose. The contents
  page is sent, since it was kept by hand in four of the ten books.
- A chapter that opens with a bare number ("1", "| 1 |") gets "Chapter 1".
- A short line that begins or ends at least 40% of the files (and at least 5) is a site stamp and is
  removed (**heuristic**).
- A copy-protected EPUB is refused with a message.

Eight of those books, imported with default settings, against the text prepared by hand (words that differ, **measured**
with a word diff):

| Book | Words | Only by hand | Only in app | Mostly |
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

Kinds: **marked with a symbol** (`*`, `†`; sent by default), **explains something** and
**only cites a source** (both left out by default). Whether the printed book had a numbered note at the foot of
the page or at the back is not recorded reliably in an EPUB, so the app does not try to say. The last two kinds are told apart by a
**heuristic**: under 8 words, or under 55% ordinary lowercase words, is a citation. The end of a
sentence is also found by rule, and can be fooled by an unusual abbreviation.

## Text files

UTF-8, UTF-16 with a byte-order mark, or Windows-1252. Blank lines separate paragraphs. Three or more
blank lines followed by a heading-like line start a section (**heuristic**). "Rebuild paragraphs"
is for text copied from a PDF or scan: a line ending in closing punctuation ends a paragraph, blank lines do too, and
other line ends become spaces. There is no dictionary, so a word hyphenated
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

The voice speaks the book's language, or the phone's if the book's is not known. One voice can be chosen for each
language. Without a choice, the phone's default voice is used if it speaks the language, otherwise the speech engine's
default for that language. If there is none, a message says so. The choices apply to this app only; the
engine is whichever one the phone uses.

## Holding back the text

"Hide text until it is sent" holds back what has not been heard. A word appears when the word after it begins,
or `n` words later than that if "Words to wait" is `n`. The wait is counted in words, not seconds, so that it means the
same at any speed (**heuristic**). Everything before the first word held back is shown and works as usual; everything after
it is laid out but transparent, so nothing moves when it appears, and it ignores taps. Going back hides the
passage again.

A search shows all the text, because a result needs its surroundings. "Show text" does the same. It is offered only while
paused or scrolled away, and lasts until play is pressed or the listener returns to the current word. A screen reader can
still read the transparent text.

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
- The highlight follows the output position reported by the device, including output delay where the device reports it.
- A media session gives lock-screen and headset control: previous and rewind are back, next and fast
  forward are forward. There is no seek bar there on purpose, since a stray touch would lose the place.
- A headset or remote button holds a wake lock for 5 s. Media3 waits 300 ms after play/pause, in case it is a double
  press, before it acts. With the screen off, the phone could fall asleep in that wait, and playback then began only when
  something else woke it. **Measured** on an emulator allowed to sleep: without the lock, playback began 44 s after the
  press, when the phone was woken; with it, 0.3 s after. **Observed** on a real phone with a Bluetooth clicker: play works
  after 2 minutes paused with the screen off. Pauses over 10 minutes are untested.
- Phone calls and spoken prompts pause playback and it resumes afterward. Unplugging headphones pauses it.
- The place and speed are saved every 5 seconds and at every pause or jump. Resuming repeats the
  character that was interrupted and goes on from there. After the app itself has been restarted, an interrupted
  abbreviation starts from its first letter.
- Morse distorts at random moments over one Bluetooth headset, which connects with LDAC at 96 kHz and an adaptive bit
  rate. **Observed**, December 2026: it is heard in the headset only, not from the speaker or in a recording of the
  phone's own audio; Morse played from a file in Spotify has it too, while music in Spotify does not; an MP3 of
  Morse in a podcast player has it less often than the app; turning off "HD audio" for the headset in Android's Bluetooth
  settings ends it. None of the LDAC playback quality settings in Developer options cured it completely. So it comes
  from sending Morse over LDAC, not from how the app plays sound. Why is **not known**; a likely reason is that a lone
  tone with silent gaps hides codec noise much less than music does. Not tried: a longer rise time, and faint
  noise in the gaps like the residue MP3 compression leaves.
- 250 ms of silence precedes each start, because Bluetooth links tend to swallow the first sounds (**heuristic**).

## Not included

Extra word spacing on its own, code practice exercises, and Morse letters outside English.
