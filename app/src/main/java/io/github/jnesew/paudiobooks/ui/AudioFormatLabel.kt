package io.github.jnesew.paudiobooks.ui

import androidx.annotation.StringRes
import io.github.jnesew.paudiobooks.R

// Metadata inspection records the audio sample MIME type, not necessarily a file container.
@StringRes
internal fun audioFormatLabel(mime: String?): Int = when (mime?.substringBefore(';')?.trim()?.lowercase()) {
    "audio/mpeg", "audio/mp3", "audio/x-mp3" -> R.string.audio_format_mp3
    "audio/mp4a-latm", "audio/aac", "audio/aac-adts" -> R.string.audio_format_aac
    "audio/mp4", "audio/x-m4a" -> R.string.audio_format_mpeg4
    "audio/flac", "audio/x-flac", "application/x-flac" -> R.string.audio_format_flac
    "audio/vorbis" -> R.string.audio_format_vorbis
    "audio/opus" -> R.string.audio_format_opus
    "audio/ogg", "application/ogg" -> R.string.audio_format_ogg
    "audio/raw" -> R.string.audio_format_pcm
    "audio/wav", "audio/x-wav", "audio/wave" -> R.string.audio_format_wav
    "audio/mpeg-l2" -> R.string.audio_format_mp2
    "audio/amr", "audio/3gpp" -> R.string.audio_format_amr
    "audio/amr-wb" -> R.string.audio_format_amr_wb
    "audio/alac", "audio/x-alac" -> R.string.audio_format_alac
    else -> R.string.audio_format_unknown
}
