package com.trvl.app.ui

/** One audio language of a file: a flag emoji, or [own] for one the app draws (ca, eu, gl), else just the [code]. */
data class LanguageBadge(val code: String, val emoji: String? = null, val own: String? = null)

/** ISO 639-1 codes, or es-419 (as `SourceInfo.languages` gives them) → badges, in order. */
fun languageBadges(codes: List<String>): List<LanguageBadge> = codes.distinct().map { code ->
    LanguageBadge(
        code.uppercase(),
        COUNTRY[code]?.let { c -> c.map { Character.toChars(0x1F1E6 + (it - 'A')).concatToString() }.joinToString("") },
        code.takeIf { it in OWN_FLAGS },
    )
}

private val OWN_FLAGS = setOf("ca", "eu", "gl")

// Flag shown for each language: the country most associated with it in film releases.
private val COUNTRY = mapOf(
    "es" to "ES", "es-419" to "MX", "en" to "GB", "fr" to "FR", "de" to "DE", "it" to "IT", "pt" to "PT", "ja" to "JP", "ko" to "KR",
    "zh" to "CN", "ru" to "RU", "nl" to "NL", "pl" to "PL", "sv" to "SE", "da" to "DK", "no" to "NO", "fi" to "FI",
    "tr" to "TR", "ar" to "SA", "he" to "IL", "hi" to "IN", "th" to "TH", "el" to "GR", "cs" to "CZ", "hu" to "HU",
    "ro" to "RO",
)
