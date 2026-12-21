package io.github.jnesew.paudiobooks.metadata

import androidx.media3.common.Metadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.container.MdtaMetadataEntry
import androidx.media3.extractor.metadata.id3.CommentFrame
import androidx.media3.extractor.metadata.id3.BinaryFrame
import androidx.media3.extractor.metadata.id3.InternalFrame
import androidx.media3.extractor.metadata.id3.TextInformationFrame
import androidx.media3.extractor.metadata.vorbis.VorbisComment
import java.util.Locale

/** Audiobook policy on upstream entries; no container parsing and no inferred name separators. */
@UnstableApi
internal class EmbeddedMetadataCollector {
    private class Values(private val multiple: Boolean = false, sorted: Boolean = false) {
        private var priority = Int.MAX_VALUE
        private val values: MutableSet<String> = if (sorted) sortedSetOf() else linkedSetOf()
        private val sources = sortedSetOf<String>()
        private var length = 0
        fun add(value: String?, rank: Int = 0, source: String = "explicit") {
            val text = normalizeField(value) ?: return
            if (rank > priority) return
            if (rank < priority) { values.clear(); sources.clear(); length = 0; priority = rank }
            if (text in values) return
            if (values.size >= 32 || length + text.length + values.size * 2 > InspectionLimits.FIELD_CHARS) return
            values.add(text); sources.add(source); length += text.length
        }
        fun value(): String? = if (multiple) values.takeIf { it.isNotEmpty() }?.joinToString(", ") else values.singleOrNull()
        fun source(): String? = sources.takeIf { value() != null }?.joinToString(", ")
    }
    val xiph = XiphChapters()
    private val albumArtist = Values(true)
    private val title = Values()
    private val author = Values(true)
    private val narrator = Values(true)
    private val translator = Values(true)
    private val series = Values()
    private val seriesNumber = Values()
    private val genre = Values(true, sorted = true)
    private val publisher = Values()
    private val date = Values()
    private val releaseDate = Values()
    private val description = Values()
    private val subtitle = Values()
    private val language = Values()
    private val edition = Values()
    private val isbn10 = Values()
    private val isbn13 = Values()
    private val asin = Values()
    private val published = Values()
    private val copyright = Values()
    private val sortTitle = Values()
    private val sortAuthor = Values()
    private val trackTotal = Values()
    private val discTotal = Values()
    private val discNumber = Values()
    private var inspected = 0

    fun accept(entry: Metadata.Entry) {
        if (++inspected > 4096) return
        when (entry) {
            is VorbisComment -> {
                xiph.accept(entry.key, entry.value)
                accept(entry.key, listOf(entry.value))
            }
            is BinaryFrame -> if (entry.id in listOf("IPLS", "IPL", "MVNM", "MVIN")) {
                // Media3 leaves these legacy/unofficial text frames as already bounded payloads.
                val values = legacyText(entry.data)
                if (entry.id == "IPLS" || entry.id == "IPL") values.chunked(2).filter { it.size == 2 }.forEach { role(it[0],it[1]) }
                else accept(entry.id, values)
            }
            is InternalFrame -> if (entry.domain == "com.apple.iTunes") accept(entry.description, listOf(entry.text))
            is TextInformationFrame -> when (entry.id) {
                "TXXX", "TXX" -> accept(entry.description, entry.values)
                "TIT3", "TT3", "TLAN", "TLA", "TCOP", "TCR", "TSOA", "TSOT", "TSOP",
                "TRCK", "TRK", "TPOS", "TPA" -> accept(entry.id, entry.values)
                "TALB", "TAL" -> entry.values.take(32).forEach { title.add(it) }
                "TPE1", "TP1" -> entry.values.take(32).forEach { artist(it) }
                "TPE2", "TP2" -> entry.values.take(32).forEach { artist(it, album = true) }
                "TCOM", "TCM" -> entry.values.take(32).forEach { narrator.add(it, 20, "composer") }
                "TIPL", "IPLS", "IPL" -> entry.values.take(64).chunked(2).filter { it.size == 2 }.forEach { role(it[0], it[1]) }
                "MVNM" -> entry.values.take(32).forEach { series.add(it, 20, "movement") }
                "MVIN" -> entry.values.take(32).forEach { seriesNumber.add(it, 20, "movement") }
                "TPUB", "TPB" -> entry.values.take(32).forEach { publisher.add(it) }
                "TDRC", "TYER", "TYE" -> entry.values.take(32).forEach { date.add(it, if (entry.id == "TDRC") 0 else 10) }
                "TDRL" -> entry.values.take(32).forEach { releaseDate.add(it) }
                // Keep Media3's numeric-ID3-genre decoding while retaining repeated free-text genres.
                "TCON", "TCO" -> entry.values.take(32).forEach { value ->
                    val builder = androidx.media3.common.MediaMetadata.Builder()
                    TextInformationFrame("TCON", null, listOf(value)).populateMediaMetadata(builder)
                    genre.add(builder.build().genre?.toString())
                }
            }
            is CommentFrame -> if (entry.description.isBlank() || entry.description.equals("description", true) || entry.description == entry.text)
                description.add(entry.text, 10)
            is MdtaMetadataEntry -> if (entry.typeIndicator == 1 && entry.value.size <= InspectionLimits.FIELD_CHARS * 4) {
                val key = entry.key.take(128)
                accept(key.removePrefix("com.apple.quicktime."), listOf(entry.value.toString(Charsets.UTF_8)))
            }
        }
    }

    // Only an unambiguous English credit phrase is a role separator.
    private fun artist(value: String, album: Boolean = false) {
        val rank = if (album) 20 else 10
        val source = if (album) "albumArtist" else "artist"
        val text = normalizeField(value) ?: return
        val parts = creditPhrase.split(text, limit = 3)
        if (parts.size == 2 && parts.all { it.isNotBlank() } && value.length <= InspectionLimits.FIELD_CHARS) {
            author.add(parts[0], rank, source)
            narrator.add(parts[1], if (album) 16 else 15, if (album) "albumArtistCredit" else "artistCredit")
        } else {
            if (album) albumArtist.add(text)
            author.add(text, rank, source)
        }
    }

    fun alternativeNarrator(): String? = albumArtist.value()?.takeIf {
        it.length <= 512 && author.source() == "artist" && !it.equals(author.value(), true) &&
            (narrator.source() == null || narrator.source() == "composer") && !it.equals(narrator.value(), true)
    }

    private companion object {
        val creditPhrase = Regex(" (?:read|narrated) by ", RegexOption.IGNORE_CASE)
    }

    private fun role(role: String, value: String) {
        when (role.trim().lowercase(Locale.ROOT)) {
            "author", "written by" -> author.add(value, 5, "involvedPeople")
            "narrator", "reader", "read by" -> narrator.add(value, 5, "involvedPeople")
            "translator", "translated by" -> translator.add(value, 5, "involvedPeople")
        }
    }

    private fun legacyText(bytes: ByteArray): List<String> {
        if (bytes.size !in 2..(InspectionLimits.FIELD_CHARS * 4 + 1)) return emptyList()
        val encoding = bytes[0].toInt()
        val charset = when (encoding) {
            0 -> Charsets.ISO_8859_1
            1 -> Charsets.UTF_16
            2 -> Charsets.UTF_16BE
            3 -> Charsets.UTF_8
            else -> return emptyList()
        }
        if (encoding in 1..2 && (bytes.size - 1) % 2 != 0) return emptyList()
        return String(bytes,1,bytes.size-1,charset).split('\u0000',limit=65).take(64).map { it.removePrefix("\uFEFF") }
    }

    private fun accept(key: String?, values: List<String>) {
        val tag = key?.take(64)?.trim()?.uppercase(Locale.ROOT) ?: return
        val keyName = tag.replace("_", "").replace("-", "").replace(" ", "")
        for (value in values.take(32)) when (tag) {
            "ALBUM" -> title.add(value)
            "AUTHOR" -> author.add(value, 0, "author")
            "ARTIST" -> artist(value)
            "ALBUMARTIST", "ALBUM_ARTIST", "ALBUM ARTIST" -> artist(value, album = true)
            "NARRATOR" -> narrator.add(value, 0, "narrator")
            "PERFORMER" -> narrator.add(value, 10, "performer")
            "COMPOSER" -> narrator.add(value, 20, "composer")
            "TRANSLATOR" -> translator.add(value, 0, "translator")
            "SERIES" -> series.add(value, 0, "series")
            "SERIESNUMBER", "SERIES-PART", "SERIES_PART", "SERIES_INDEX" -> seriesNumber.add(value)
            "MVNM", "MOVEMENTNAME" -> series.add(value, 20, "movement")
            "MVIN", "MOVEMENTNUMBER" -> seriesNumber.add(value, 20, "movement")
            "GENRE" -> genre.add(value)
            "PUBLISHER", "ORGANIZATION" -> publisher.add(value, if (tag == "PUBLISHER") 0 else 10)
            "DATE", "CREATIONDATE" -> date.add(value)
            "YEAR" -> date.add(value, 10)
            "RELEASEDATE", "RELEASE_DATE" -> releaseDate.add(value)
            "DESCRIPTION" -> description.add(value)
            "COMMENT" -> description.add(value, 10)
            else -> catalogTag(keyName, normalizeField(value) ?: continue)
        }
    }

    private fun catalogTag(key: String, text: String) {
        when (key) {
            "SUBTITLE", "TIT3", "TT3" -> subtitle.add(text)
            "LANGUAGE", "LANG", "TLAN", "TLA" -> language.add(languageCode(text))
            "ABRIDGEMENT", "ABRIDGMENT", "EDITION" -> edition.add(abridgement(text, null))
            "ABRIDGED", "UNABRIDGED" -> edition.add(abridgement(text, key.lowercase(Locale.ROOT)))
            "ISBN", "ISBN10", "ISBN13" -> normalizedIsbn(text)?.let {
                if (it.length == 10) isbn10.add(it) else isbn13.add(it)
            }
            "ASIN", "AUDIBLEASIN" -> asin.add(text.uppercase(Locale.ROOT).takeIf { it.matches(Regex("[A-Z0-9]{10}")) })
            "ORIGINALPUBLICATIONDATE", "ORIGINALPUBLICATIONYEAR", "ORIGINALLYPUBLISHED" -> published.add(text)
            "COPYRIGHT", "TCOP", "TCR" -> copyright.add(text)
            "ALBUMSORT", "SORTALBUM", "TSOA" -> sortTitle.add(text)
            "TITLESORT", "SORTTITLE", "TSOT" -> sortTitle.add(text, 10)
            "AUTHORSORT", "SORTAUTHOR" -> sortAuthor.add(text)
            "ARTISTSORT", "SORTARTIST", "TSOP" -> sortAuthor.add(text, 10)
            "ALBUMARTISTSORT", "SORTALBUMARTIST" -> sortAuthor.add(text, 20)
            "TOTALTRACKS", "TRACKTOTAL", "TRACKCOUNT" -> trackTotal.add(validCount(text)?.toString())
            "TOTALDISCS", "DISCTOTAL", "DISCCOUNT" -> discTotal.add(validCount(text)?.toString())
            "TRCK", "TRK", "TRACKNUMBER", "TRACK" ->
                trackTotal.add(validCount(text.substringAfter('/', ""))?.toString(), 10)
            "TPOS", "TPA", "DISCNUMBER", "DISC" -> {
                discNumber.add(validCount(text.substringBefore('/'))?.toString())
                discTotal.add(validCount(text.substringAfter('/', ""))?.toString(), 10)
            }
        }
    }

    fun build() = BookMetadata(title.value(), author.value(), narrator.value(), translator.value(),
        series.value(), seriesNumber.value().takeUnless { seriesNumber.source() == "movement" && series.source() != "movement" }, genre.value(), publisher.value(), date.value(), releaseDate.value(),
        description.value(), author.source(), narrator.source(), translator.source(), series.source(),
        Catalog(subtitle.value(), language.value(), edition.value(), isbn10.value(), isbn13.value(),
            asin.value(), published.value(), copyright.value(), sortTitle.value(), sortAuthor.value()).populated(),
        validCount(trackTotal.value()), validCount(discTotal.value()), validCount(discNumber.value()))
}
