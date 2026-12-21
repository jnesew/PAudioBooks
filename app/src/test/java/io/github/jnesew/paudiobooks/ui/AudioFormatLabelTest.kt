package io.github.jnesew.paudiobooks.ui

import io.github.jnesew.paudiobooks.R
import org.junit.Assert.assertEquals
import org.junit.Test

class AudioFormatLabelTest {
    @Test fun recognizesSampleFormatsWithoutGuessingContainers() {
        assertEquals(R.string.audio_format_mp3, audioFormatLabel("audio/mpeg"))
        assertEquals(R.string.audio_format_aac, audioFormatLabel("audio/mp4a-latm"))
        assertEquals(R.string.audio_format_pcm, audioFormatLabel("audio/raw"))
        assertEquals(R.string.audio_format_opus, audioFormatLabel("audio/opus"))
        assertEquals(R.string.audio_format_flac, audioFormatLabel(" Audio/X-FLAC; charset=utf-8"))
    }

    @Test fun unknownValuesDoNotAppearAsTechnicalLabels() {
        assertEquals(R.string.audio_format_unknown, audioFormatLabel(null))
        assertEquals(R.string.audio_format_unknown, audioFormatLabel("application/octet-stream"))
        assertEquals(R.string.audio_format_unknown, audioFormatLabel("audio/x-unrecognized"))
    }
}
