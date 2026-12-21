package io.github.jnesew.paudiobooks.ui

import android.content.ContentResolver
import android.net.Uri
import androidx.media3.session.MediaController
import io.github.jnesew.paudiobooks.AudiobookApplication
import io.github.jnesew.paudiobooks.R
import io.github.jnesew.paudiobooks.playback.PlaybackService
import io.github.jnesew.paudiobooks.portability.PortabilityPreview
import io.github.jnesew.paudiobooks.portability.PortabilitySelection
import io.github.jnesew.paudiobooks.portability.ProgressPortability
import io.github.jnesew.paudiobooks.portability.TransferJson
import io.github.jnesew.paudiobooks.portability.UnverifiedExportAudioException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class TransferUi(
    val busy: Boolean = false,
    val cancellable: Boolean = false,
    val preview: PortabilityPreview? = null,
    val complete: Boolean = false,
    val chooseExportDestination: Boolean = false
)

/** Owns transfer preview, journal recovery and work for the library ViewModel's lifetime. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal class ProgressTransfer(
    private val app: AudiobookApplication,
    private val scope: CoroutineScope,
    private val onError: (Int) -> Unit
) {
    private val transferJournal = app.getSharedPreferences("transfer_journal", 0)
    private val transferService = ProgressPortability(app.library)
    private val _transfer = MutableStateFlow(TransferUi())
    val transfer = _transfer.asStateFlow()
    private var transferJob: Job? = null
    private var preparedExport: ByteArray? = null
    fun cancelTransfer() { if (_transfer.value.cancellable) transferJob?.cancel() }

    fun dismissTransferPreview() { _transfer.value = _transfer.value.copy(preview = null) }
    fun dismissTransferComplete() { _transfer.value = _transfer.value.copy(complete = false) }
    fun prepareExport(controller: MediaController?, hasTrack: Boolean) {
        if (_transfer.value.busy || preparedExport != null) return
        if (app.transferDocuments.busy) { onError(R.string.transfer_document_busy); return }
        _transfer.value = _transfer.value.copy(busy = true, cancellable = true)
        transferJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                withContext(Dispatchers.IO) { requireVerifiedAudio() }
                if (hasTrack && controller?.pauseAndSave() != true) {
                    onError(R.string.progress_save_failed)
                    return@launch
                }
                // Validate and freeze the payload before ACTION_CREATE_DOCUMENT;
                // that picker can create a file before the app gets control again.
                preparedExport = transferService.encode()
                _transfer.value = _transfer.value.copy(chooseExportDestination = true)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                onError(if (failure is UnverifiedExportAudioException) R.string.transfer_needs_verification
                    else R.string.export_prepare_failed)
            } finally {
                _transfer.value = _transfer.value.copy(busy = false, cancellable = false)
            }
        }
    }

    fun exportPickerLaunched() {
        _transfer.value = _transfer.value.copy(chooseExportDestination = false)
    }

    fun importPickerUnavailable() = onError(R.string.picker_unavailable)

    fun exportPickerUnavailable() {
        preparedExport = null
        onError(R.string.picker_unavailable)
    }

    fun exportProgress(uri: Uri?) {
        val encoded = preparedExport
        preparedExport = null
        if (uri == null) return
        if (encoded == null || _transfer.value.busy) { onError(R.string.export_incomplete); return }
        if (app.transferDocuments.busy) { onError(R.string.transfer_document_busy); return }
        _transfer.value = _transfer.value.copy(busy = true, cancellable = true)
        transferJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                require(uri.scheme == ContentResolver.SCHEME_CONTENT)
                withContext(Dispatchers.IO) {
                    check(transferJournal.edit().putBoolean("export_in_progress", true).commit())
                }
                app.transferDocuments.write(uri, encoded)
                withContext(Dispatchers.IO) {
                    check(transferJournal.edit().remove("export_in_progress").commit())
                }
                _transfer.value = _transfer.value.copy(complete = true)
            } catch (cancel: CancellationException) {
                // The provider may have already truncated/written the chosen document.
                // Keep the journal on scope destruction; explicit Cancel reports the partial export.
                if (scope.coroutineContext[Job]?.isActive != false) {
                    withContext(NonCancellable + Dispatchers.IO) {
                        transferJournal.edit().remove("export_in_progress").commit()
                    }
                    onError(R.string.export_incomplete)
                }
                throw cancel
            }
            catch (failure: Exception) {
                withContext(Dispatchers.IO) { transferJournal.edit().remove("export_in_progress").commit() }
                onError(R.string.export_incomplete)
            }
            finally { _transfer.value = _transfer.value.copy(busy = false, cancellable = false) }
        }
    }
    fun previewProgress(uri: Uri) {
        if (_transfer.value.busy) return
        if (app.transferDocuments.busy) { onError(R.string.transfer_document_busy); return }
        _transfer.value = _transfer.value.copy(busy = true, cancellable = true)
        transferJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                require(uri.scheme == ContentResolver.SCHEME_CONTENT)
                val bytes = app.transferDocuments.read(uri)
                val preview = transferService.preview(java.io.ByteArrayInputStream(bytes))
                _transfer.value = _transfer.value.copy(preview = preview)
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { onError(R.string.portability_failed) }
            finally { _transfer.value = _transfer.value.copy(busy = false, cancellable = false) }
        }
    }
    fun applyProgress(
        choices: List<PortabilitySelection>,
        controller: MediaController?,
        activeBook: String?,
        hasTrack: Boolean
    ) {
        val preview = _transfer.value.preview ?: return
        if (_transfer.value.busy) return
        scope.launch {
            _transfer.value = _transfer.value.copy(busy = true)
            var unloaded = false
            try {
                if (controller?.command(PlaybackService.UNLOAD_AND_SAVE) != true) error("save")
                unloaded = hasTrack
                transferService.apply(preview, choices)
                _transfer.value = _transfer.value.copy(preview = null, complete = true)
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { onError(R.string.portability_failed) }
            finally {
                if (unloaded && activeBook != null && controller?.loadBook(activeBook) != true) onError(R.string.playback_failed)
                _transfer.value = _transfer.value.copy(busy = false)
            }
        }
    }
    private suspend fun requireVerifiedAudio() {
        val library = app.library.library()
        val books = app.library.books().limited(TransferJson.MAX_BOOKS + 1)
        require(books.size <= TransferJson.MAX_BOOKS)
        val unverified = books.any { book ->
            library.limitedTracks(book.id, TransferJson.MAX_TRACKS + 1).any { track ->
                !requireNotNull(library.asset(track.assetId)).identityVerified
            }
        }
        if (unverified) throw UnverifiedExportAudioException()
    }

    init {
        scope.launch(Dispatchers.IO) {
            if (transferJournal.getBoolean("export_in_progress", false)) {
                if (transferJournal.edit().remove("export_in_progress").commit()) onError(R.string.export_incomplete)
            }
        }
    }
}
