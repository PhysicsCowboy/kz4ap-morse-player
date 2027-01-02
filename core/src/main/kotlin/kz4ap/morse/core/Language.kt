package kz4ap.morse.core

import java.util.Locale

/**
 * The language alone, as a code: "it" for "it-IT", "it_IT" or "ita". Empty if the tag names no language. Codes are
 * compared only after going through here, since the same language can be written in more than one way.
 */
fun languageOf(tag: String): String {
    val code = tag.trim().substringBefore('-').substringBefore('_').lowercase(Locale.ROOT)
    return when {
        !Regex("[a-z]{2,3}").matches(code) || code in setOf("und", "mul", "mis", "zxx") -> ""
        code.length == 3 -> TWO_LETTERS[code] ?: code
        // Some systems use old codes for a few languages ("iw" for "he"); this settles on one.
        else -> Locale.forLanguageTag(code).language.takeIf { it in ISO_LANGUAGES || code in ISO_LANGUAGES }.orEmpty()
    }
}

/**
 * The language of a book, given the [tag] in its file and what was [detected] in its text, either of which may be empty.
 * The text decides, because the tag is often a leftover default, unless there is so little text that detection
 * can be sure and wrong. 500 characters is a **heuristic**.
 */
fun bookLanguage(tag: String, detected: String, length: Int): String {
    val tagged = languageOf(tag)
    return if (tagged.isNotEmpty() && length < 500) tagged else languageOf(detected).ifEmpty { tagged }
}

/** Three pieces of a book to detect its language from, spread out to avoid the front matter. */
fun languageSample(text: String): String {
    val size = 2_000
    if (text.length <= 3 * size) return text
    return (1..3).joinToString("\n") { text.substring(text.length / 4 * it).take(size) }
}

private val ISO_LANGUAGES = Locale.getISOLanguages().toSet()

private val TWO_LETTERS: Map<String, String> =
    ISO_LANGUAGES.associateBy({ runCatching { Locale.forLanguageTag(it).isO3Language }.getOrDefault("") }, { Locale.forLanguageTag(it).language }) +
        // The other three-letter codes, which library catalogs use.
        mapOf("ger" to "de", "fre" to "fr", "dut" to "nl", "gre" to "el", "cze" to "cs", "rum" to "ro")
