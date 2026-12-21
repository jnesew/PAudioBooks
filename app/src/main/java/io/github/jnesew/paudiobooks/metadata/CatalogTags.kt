package io.github.jnesew.paudiobooks.metadata

import java.util.Locale

internal fun validCount(value: String?) = value?.trim()?.toIntOrNull()?.takeIf { it in 1..100_000 }

private val languageCodes by lazy {
    buildMap {
        for (code in Locale.getISOLanguages()) {
            val locale = Locale.forLanguageTag(code)
            put(code, code)
            runCatching { locale.isO3Language }.getOrNull()?.let { put(it, code) }
        }
        putAll(mapOf("fre" to "fr", "ger" to "de", "dut" to "nl", "chi" to "zh",
            "cze" to "cs", "gre" to "el", "ice" to "is", "wel" to "cy", "rum" to "ro"))
    }
}

// Looking up localized names is expensive in a disposable inspector.
// Avoid loading every language's resources for the usual ISO code tags.
private val languageNames by lazy {
    buildMap {
        for (code in Locale.getISOLanguages()) {
            val locale = Locale.forLanguageTag(code)
            put(locale.getDisplayLanguage(Locale.ENGLISH).lowercase(Locale.ROOT), code)
            put(locale.getDisplayLanguage(locale).lowercase(Locale.ROOT), code)
        }
    }
}

internal fun languageCode(value: String): String? {
    if (value.length > 64) return null
    val tag = value.trim().lowercase(Locale.ROOT).replace('_', '-')
    if (tag in listOf("", "und", "unknown", "zxx", "mul")) return null
    val primary = tag.substringBefore('-')
    if (primary in listOf("und", "zxx", "mul")) return null
    if (primary.length in 2..3 && primary.all { it in 'a'..'z' }) {
        return languageCodes[primary] ?: primary.takeIf { it.length == 3 }
    }
    return languageNames[tag]
}

internal fun normalizedIsbn(raw: String): String? {
    if (raw.length > 64) return null
    val s = raw.trim().uppercase(Locale.ROOT).replace(Regex("^ISBN(?:-1[03])?[: ]*"), "")
        .replace("-", "").replace(" ", "")
    if (s.matches(Regex("[0-9]{9}[0-9X]"))) {
        val sum = s.indices.sumOf { (10 - it) * (if (s[it] == 'X') 10 else s[it].digitToInt()) }
        return s.takeIf { sum % 11 == 0 }
    }
    if (!s.matches(Regex("97[89][0-9]{10}"))) return null
    val sum = s.indices.sumOf { s[it].digitToInt() * (if (it % 2 == 0) 1 else 3) }
    return s.takeIf { sum % 10 == 0 }
}

internal fun abridgement(value: String, booleanTag: String?): String? =
    when (value.trim().lowercase(Locale.ROOT)) {
        "abridged" -> "abridged"
        "unabridged" -> "unabridged"
        "true", "1", "yes" -> booleanTag
        "false", "0", "no" -> when (booleanTag) {
            "abridged" -> "unabridged"
            "unabridged" -> "abridged"
            else -> null
        }
        else -> null
    }
