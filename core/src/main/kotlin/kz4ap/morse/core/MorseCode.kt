package kz4ap.morse.core

/** Dot-dash patterns for every character the app can send. */
object MorseCode {
    private val table: Map<Char, String> = mapOf(
        'A' to ".-", 'B' to "-...", 'C' to "-.-.", 'D' to "-..", 'E' to ".",
        'F' to "..-.", 'G' to "--.", 'H' to "....", 'I' to "..", 'J' to ".---",
        'K' to "-.-", 'L' to ".-..", 'M' to "--", 'N' to "-.", 'O' to "---",
        'P' to ".--.", 'Q' to "--.-", 'R' to ".-.", 'S' to "...", 'T' to "-",
        'U' to "..-", 'V' to "...-", 'W' to ".--", 'X' to "-..-", 'Y' to "-.--",
        'Z' to "--..",
        '0' to "-----", '1' to ".----", '2' to "..---", '3' to "...--", '4' to "....-",
        '5' to ".....", '6' to "-....", '7' to "--...", '8' to "---..", '9' to "----.",
        '.' to ".-.-.-", ',' to "--..--", ':' to "---...", '?' to "..--..",
        '\'' to ".----.", '-' to "-....-", '/' to "-..-.", '(' to "-.--.",
        ')' to "-.--.-", '"' to ".-..-.", '=' to "-...-", '+' to ".-.-.",
        '@' to ".--.-.",
        // Not in ITU-R M.1677-1, but in common use and in gus_morse.
        ';' to "-.-.-.", '!' to "-.-.--", '_' to "..--.-", '$' to "...-..-",
    )

    /** The BT prosign, sent as one character for a paragraph break. */
    const val BT = "-...-"

    fun pattern(c: Char): String? = table[c]

    fun canSend(c: Char): Boolean = c in table

    val characters: Set<Char> get() = table.keys
}
