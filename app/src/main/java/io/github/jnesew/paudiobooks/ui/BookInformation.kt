package io.github.jnesew.paudiobooks.ui

import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.jnesew.paudiobooks.R
import io.github.jnesew.paudiobooks.library.BookDetails
import io.github.jnesew.paudiobooks.playback.Timeline
import io.github.jnesew.paudiobooks.playback.TrackSpan
import java.time.format.DateTimeFormatter
import java.time.format.DecimalStyle

@Composable
internal fun BookInformationWindow(
    details: BookDetails, audioFilesOpen: Boolean, available: Boolean?, controllerReady: Boolean,
    onDismiss: () -> Unit, onAudioFiles: () -> Unit, onBack: () -> Unit,
    onReadMetadata: () -> Unit, onVerify: () -> Unit, onRescan: () -> Unit
) {
    val dismiss = if (audioFilesOpen) onBack else onDismiss
    InputDialog(stringResource(if (audioFilesOpen) R.string.audio_files else R.string.book_information), dismiss, content = {
        if (audioFilesOpen) AudioFilesContent(details, available, controllerReady, onReadMetadata, onVerify, onRescan)
        else BookInformationContent(details, onAudioFiles)
    }, actions = {
        TextButton(onClick = dismiss) { Text(stringResource(if (audioFilesOpen) R.string.back else R.string.done)) }
    })
}

@Composable
private fun BookInformationContent(details: BookDetails, onAudioFiles: () -> Unit) {
    val book = details.book
    val catalog = book.catalog
    BookFact(stringResource(R.string.catalog_subtitle), catalog?.subtitle)
    book.importedDescription?.takeIf { it.isNotBlank() }?.let {
        Text(it, Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodyLarge)
    }
    BookFact(stringResource(R.string.catalog_language), catalog?.language?.let { catalogLabel(LibraryFacet.LANGUAGE, it) })
    BookFact(stringResource(R.string.catalog_abridgement), catalog?.abridgement?.let { catalogLabel(LibraryFacet.ABRIDGEMENT, it) })
    BookFact(stringResource(R.string.book_genre), book.importedGenre)
    BookFact(stringResource(R.string.book_publisher), book.importedPublisher)
    CatalogDate(R.string.catalog_original, catalog?.originalPublicationDate)
    CatalogDate(R.string.book_released, book.importedReleaseDate)
    BookFact(stringResource(R.string.catalog_isbn10), catalog?.isbn10)
    BookFact(stringResource(R.string.catalog_isbn13), catalog?.isbn13)
    BookFact(stringResource(R.string.catalog_asin), catalog?.asin)
    BookFact(stringResource(R.string.catalog_copyright), catalog?.copyright)
    val duration = Timeline.total(details.tracks.map { TrackSpan(it.track.id, it.asset.durationMs) })
    val label = duration?.let { stringResource(R.string.total_duration, listeningTime(it)) } ?: stringResource(R.string.unknown_duration)
    val spoken = duration?.let { stringResource(R.string.total_duration, listeningTime(it, spoken = true)) } ?: label
    Text(label, Modifier.semantics { contentDescription = spoken }, style = MaterialTheme.typography.bodyMedium)
    OverviewRow(stringResource(R.string.audio_files), null, onClick = onAudioFiles)
}

@Composable
private fun AudioFilesContent(
    details: BookDetails, available: Boolean?, controllerReady: Boolean,
    onReadMetadata: () -> Unit, onVerify: () -> Unit, onRescan: () -> Unit
) {
    val context = LocalContext.current
    val linked = details.tracks.any { it.documentSource != null }
    Text(stringResource(if (linked) R.string.linked_audio else R.string.private_copy), style = MaterialTheme.typography.titleMedium)
    Text(stringResource(if (linked) R.string.linked_audio_help else R.string.private_audio_help), style = MaterialTheme.typography.bodyMedium)
    Text(stringResource(if (available == null) R.string.audio_unchecked else if (available) R.string.audio_available else R.string.audio_unavailable))
    details.tracks.map { audioFormatLabel(it.asset.mimeType) }.distinct().forEach { Text(stringResource(it)) }
    Text(pluralStringResource(R.plurals.audio_file_count, details.tracks.size, details.tracks.size))
    Text(if (details.tracks.any { it.documentSource != null && it.documentSource.sizeHint == null }) stringResource(R.string.size_unknown)
        else stringResource(R.string.size_label, Formatter.formatShortFileSize(context, details.tracks.sumOf { it.asset.sizeBytes })))
    val tags = details.tracks.mapNotNull { it.track.metadata }
    tags.mapNotNull { it.discTotal }.distinct().singleOrNull()?.let {
        BookFact(stringResource(R.string.catalog_discs), it.toString())
    }
    val discs = tags.filter { it.trackTotal != null }.groupBy { it.discNumber }
    discs.entries.sortedBy { it.key }.forEach { (disc, tracks) ->
        val total = tracks.mapNotNull { it.trackTotal }.distinct().singleOrNull() ?: return@forEach
        val label = if (disc != null) stringResource(R.string.catalog_disc_tracks, disc)
            else stringResource(R.string.catalog_tracks)
        BookFact(label, total.toString())
    }
    if (details.tracks.any { it.documentSource?.metadataPending == true || it.track.refreshPending })
        Text(stringResource(R.string.link_metadata_pending))
    OutlinedButton(onClick = onReadMetadata, enabled = controllerReady, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(details.metadataAction()))
    }
    if (linked) Text(stringResource(if (details.tracks.all { it.asset.identityVerified })
        R.string.audio_verified else R.string.audio_unverified))
    if (linked) OutlinedButton(onClick = onVerify, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.verify_audio)) }
    if (details.linkedRoot != null) OutlinedButton(onClick = onRescan, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.rescan_folder)) }
}

internal fun BookDetails.metadataAction() =
    if (tracks.any { it.documentSource?.metadataPending == true || it.track.refreshPending }) R.string.read_metadata
    else R.string.refresh_book_details

@Composable
private fun CatalogDate(label: Int, raw: String?) {
    val locale = LocalConfiguration.current.locales[0]
    bookReleaseDate(raw)?.let {
        val pattern = android.text.format.DateFormat.getBestDateTimePattern(locale, it.skeleton)
        BookFact(stringResource(label), it.date.format(DateTimeFormatter.ofPattern(pattern, locale)
            .withDecimalStyle(DecimalStyle.of(locale))))
    }
}

@Composable
private fun BookFact(label: String, value: String?) {
    value?.takeIf { it.isNotBlank() }?.let {
        Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(it, style = MaterialTheme.typography.bodyLarge)
        }
    }
}
