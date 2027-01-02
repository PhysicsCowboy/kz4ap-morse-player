package kz4ap.morseplayer

import android.content.Context
import android.os.Build
import android.view.textclassifier.TextClassificationManager
import android.view.textclassifier.TextLanguage
import java.util.Locale
import kz4ap.morse.core.languageOf
import kz4ap.morse.core.languageSample

fun phoneLanguage(): String = languageOf(Locale.getDefault().language)

/** "Italian" for "it", in the phone's language. */
fun languageName(code: String): String =
    Locale.forLanguageTag(code).displayLanguage.replaceFirstChar { it.titlecase(Locale.getDefault()) }

/**
 * The language [text] is written in, by the phone's own detector, or empty if that is not clear or the phone is older
 * than Android 10. The least confidence, 0.8, is a **heuristic**. Not for the main thread.
 */
fun detectLanguage(context: Context, text: String): String {
    val sample = languageSample(text)
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || sample.length < 40) return ""
    return runCatching {
        val classifier = context.getSystemService(TextClassificationManager::class.java).textClassifier
        val found = classifier.detectLanguage(TextLanguage.Request.Builder(sample).build())
        if (found.localeHypothesisCount == 0) return ""
        val best = found.getLocale(0)
        if (found.getConfidenceScore(best) >= 0.8f) languageOf(best.toLanguageTag()) else ""
    }.getOrDefault("")
}
