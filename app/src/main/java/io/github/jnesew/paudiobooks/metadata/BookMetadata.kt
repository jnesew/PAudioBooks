package io.github.jnesew.paudiobooks.metadata

import androidx.room.Embedded

data class Catalog(
    val subtitle: String? = null,
    val language: String? = null,
    val abridgement: String? = null,
    val isbn10: String? = null,
    val isbn13: String? = null,
    val asin: String? = null,
    val originalPublicationDate: String? = null,
    val copyright: String? = null,
    val sortTitle: String? = null,
    val sortAuthor: String? = null,
) {
    fun fields() = listOf(subtitle, language, abridgement, isbn10, isbn13, asin,
        originalPublicationDate, copyright, sortTitle, sortAuthor)

    fun populated() = takeIf { fields().any { it != null } }
}

/** Bounded embedded book fields. Dates retain their tagged precision; description is inert text. */
data class BookMetadata(
    val title: String? = null,
    val author: String? = null,
    val narrator: String? = null,
    val translator: String? = null,
    val series: String? = null,
    val seriesNumber: String? = null,
    val genre: String? = null,
    val publisher: String? = null,
    val date: String? = null,
    val releaseDate: String? = null,
    val description: String? = null,
    val authorSource: String? = null,
    val narratorSource: String? = null,
    val translatorSource: String? = null,
    val seriesSource: String? = null,
    @Embedded(prefix = "catalog_") val catalog: Catalog? = null,
    val trackTotal: Int? = null,
    val discTotal: Int? = null,
    val discNumber: Int? = null,
) {
    fun fields(): List<String?> = listOf(title, author, narrator, translator, series, seriesNumber,
        genre, publisher, date, releaseDate, description, authorSource, narratorSource, translatorSource, seriesSource) +
        (catalog ?: Catalog()).fields() + listOf(trackTotal?.toString(), discTotal?.toString(), discNumber?.toString())
    fun textLength(): Long = fields().sumOf { it?.length?.toLong() ?: 0 }
    fun isBounded(): Boolean = fields().all { it == null || it.length <= InspectionLimits.FIELD_CHARS }
}

/** Missing fields do not vote. Conflicting nonempty values stay unknown, independent of file order. */
fun agreedBookMetadata(input: List<BookMetadata>): BookMetadata {
    fun agree(field: (BookMetadata) -> String?): String? = input.mapNotNull(field).distinct().singleOrNull()
    return BookMetadata(agree { it.title }, agree { it.author }, agree { it.narrator }, agree { it.translator },
        agree { it.series }, agree { it.seriesNumber }, agree { it.genre }, agree { it.publisher },
        agree { it.date }, agree { it.releaseDate }, agree { it.description },
        catalog = Catalog(agree { it.catalog?.subtitle }, agree { it.catalog?.language },
            agree { it.catalog?.abridgement }, agree { it.catalog?.isbn10 }, agree { it.catalog?.isbn13 },
            agree { it.catalog?.asin }, agree { it.catalog?.originalPublicationDate }, agree { it.catalog?.copyright },
            agree { it.catalog?.sortTitle }, agree { it.catalog?.sortAuthor }).populated())
}

fun suggestedBookTitle(metadata: List<BookMetadata>, trackTitles: List<String?>, fallback: String): String =
    (agreedBookMetadata(metadata).title ?: trackTitles.mapNotNull(::normalizeField).distinct().singleOrNull() ?: fallback).take(512)
