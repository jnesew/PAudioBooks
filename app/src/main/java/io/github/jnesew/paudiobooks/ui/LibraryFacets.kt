package io.github.jnesew.paudiobooks.ui

import io.github.jnesew.paudiobooks.library.BookSummary
import java.text.Normalizer
import java.util.Locale

internal typealias LibraryFacet = io.github.jnesew.paudiobooks.preferences.LibraryFacet
internal data class LibraryFacetOption(val key: String, val label: String?, val count: Int)
internal const val MISSING_FACET = "missing"
internal const val MAX_GENRES_PER_BOOK = 64
internal const val MAX_AUTHORS_PER_BOOK = 32
private val spaces = "\\s+".toRegex()

/** Normalize display labels without rewriting the imported metadata. */
internal fun facetLabel(value: String?): String? = value?.trim()?.replace(spaces, " ")?.takeIf { it.isNotEmpty() }
internal fun facetKey(value: String?): String = facetLabel(value)?.let {
    "value:" + Normalizer.normalize(it, Normalizer.Form.NFC).lowercase(Locale.ROOT)
} ?: MISSING_FACET
/** Flat metadata cannot distinguish every surname-first credit from an author list. */
private fun authorLabels(value: String?): List<String?> {
    val label = facetLabel(value) ?: return listOf(null)
    val parts = label.splitToSequence(',').mapNotNull(::facetLabel).toList()
    if (parts.isEmpty()) return listOf(null)
    val names = if (parts.size > 1 && parts.all { it.split(' ').size >= 2 }) parts else listOf(label)
    return names.distinctBy(::facetKey).take(MAX_AUTHORS_PER_BOOK)
}
private fun genreLabels(value: String): Sequence<String> = sequence {
    for (part in value.splitToSequence(',', ';')) {
        for (group in part.splitToSequence("//", " /", "/ ")) {
            val label = facetLabel(group) ?: continue
            // A compact slash can also belong to a genre such as Sci-Fi/Fantasy.
            if (label.count { it == '/' } == 1 && !label.startsWith('/') && !label.endsWith('/')) yield(label)
            yieldAll(label.splitToSequence('/').mapNotNull(::facetLabel))
        }
    }
}

internal fun BookSummary.facetValues(field: LibraryFacet): List<String?> = when (field) {
    LibraryFacet.GENRE -> genreLabels(book.importedGenre.orEmpty())
        .distinctBy(::facetKey).take(MAX_GENRES_PER_BOOK).toList().takeIf { it.isNotEmpty() } ?: listOf(null)
    LibraryFacet.AUTHOR -> authorLabels(book.displayAuthor)
    LibraryFacet.LANGUAGE -> listOf(book.catalog?.language)
    LibraryFacet.ABRIDGEMENT -> listOf(book.catalog?.abridgement)
}
private fun BookSummary.facetKeys(field: LibraryFacet) = facetValues(field).map(::facetKey).toSet()
internal data class FacetSelection(
    val genres: Set<String>, val authors: Set<String>,
    val languages: Set<String> = emptySet(), val abridgements: Set<String> = emptySet()
) {
    operator fun get(field: LibraryFacet) = when (field) {
        LibraryFacet.GENRE -> genres
        LibraryFacet.AUTHOR -> authors
        LibraryFacet.LANGUAGE -> languages
        LibraryFacet.ABRIDGEMENT -> abridgements
    }
}

internal fun filterBookFacets(books: List<BookSummary>, selection: FacetSelection,
    except: LibraryFacet? = null): List<BookSummary> {
    val active = LibraryFacet.entries.filter { it != except && selection[it].isNotEmpty() }
    if (active.isEmpty()) return books
    return books.filter { book -> active.all { field -> book.facetKeys(field).any(selection[field]::contains) } }
}

/** Counts respect search/status and all other selected facets. */
internal fun libraryFacetOptions(
    books: List<BookSummary>, base: List<BookSummary>, field: LibraryFacet, selection: FacetSelection
): List<LibraryFacetOption> {
    val labels = linkedMapOf<String, String?>()
    books.forEach { book ->
        book.facetValues(field).forEach { value ->
            val key = facetKey(value)
            if (key !in labels || value != null && value < labels[key].orEmpty()) labels[key] = value
        }
    }
    val selected = selection[field]
    // A removed book must not leave an invisible filter that cannot be unchecked.
    selected.forEach { if (it !in labels) labels[it] = it.takeIf { it != MISSING_FACET }?.removePrefix("value:") }
    val eligible = filterBookFacets(base, selection, except = field)
    val counts = mutableMapOf<String, Int>()
    eligible.forEach { book -> book.facetKeys(field).forEach { key -> counts[key] = (counts[key] ?: 0) + 1 } }
    return labels.map { (key, label) -> LibraryFacetOption(key, label, counts[key] ?: 0) }
        .sortedWith(compareBy<LibraryFacetOption> { it.key == MISSING_FACET }
            .thenBy { librarySearchKey(it.label.orEmpty()) }.thenBy { it.key })
}
