package io.github.jnesew.paudiobooks.metadata

/** Xiph Chapter Extension. Names can precede timestamps, and indices need not be contiguous. */
internal class XiphChapters {
    private val starts = mutableMapOf<Int, Long>()
    private val names = mutableMapOf<Int, String>()
    private var remaining = InspectionLimits.CHAPTER_TEXT_CHARS

    fun accept(key: String, value: String) {
        if (key.length != 10 && key.length != 14) return
        val match = chapterKey.matchEntire(key) ?: return
        val index = match.groupValues[1].toInt()
        if (match.groupValues[2].isNotEmpty()) {
            if (index in names || remaining == 0) return
            val name = normalizeField(value)?.take(remaining) ?: return
            names[index] = name
            remaining -= name.length
        } else {
            if (value.length > 32) return
            val (hours, minutes, seconds, fraction) = timestamp.matchEntire(value.trim())?.destructured ?: return
            val ms = hours.toLong() * 3600000 + minutes.toLong() * 60000 +
                seconds.toLong() * 1000 + fraction.take(3).padEnd(3, '0').toLong()
            // Conflicting times for one index cannot be resolved by tag order.
            val previous = starts[index]
            starts[index] = if (previous == null || previous == ms) ms else -1
        }
    }

    fun chapters(durationMs: Long?): List<InspectedChapter> {
        val raw = starts.toSortedMap().map { (index, time) -> RawChapter(time, null, names[index], false) }
        val valid = normalizeChapters(raw, durationMs)
        return valid.mapIndexed { i, chapter ->
            chapter.copy(endMs = valid.getOrNull(i + 1)?.startMs ?: durationMs)
        }
    }

    private companion object {
        val chapterKey = Regex("CHAPTER([0-9]{3})(NAME)?", RegexOption.IGNORE_CASE)
        val timestamp = Regex("""([0-9]{1,6}):([0-5][0-9]):([0-5][0-9])(?:[.]([0-9]{1,9}))?""")
    }
}
