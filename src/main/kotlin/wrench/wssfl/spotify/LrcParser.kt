package wrench.wssfl.spotify

/**
 * One timed lyric line.
 */
data class Cue(val time: Double, val text: String)

/**
 * Ordered cues of one song. Immutable, so the render thread can read it without locking.
 */
class TimedLyrics(val cues: List<Cue>) {

    fun isEmpty(): Boolean = cues.isEmpty()

    /**
     * Index of the last cue at or before [time], or -1 before the first cue.
     */
    fun lineAt(time: Double): Int {
        if (cues.isEmpty() || time < cues[0].time) {
            return -1
        }

        var low = 0
        var high = cues.size - 1
        var found = -1

        while (low <= high) {
            val mid = (low + high) ushr 1
            if (cues[mid].time <= time) {
                found = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }

        return found
    }

    /**
     * Text of cue [index] at [time], blank once the cue is older than [STALE_AFTER_SEC] so that long
     * instrumental breaks clear the display instead of leaving a stale line.
     */
    fun textAt(index: Int, time: Double): String {
        val cue = cues.getOrNull(index) ?: return ""
        return if (time - cue.time > STALE_AFTER_SEC) "" else cue.text
    }

    /** Time of the next cue after [index], or [fallback] when there is none. */
    fun nextTime(index: Int, fallback: Double): Double = cues.getOrNull(index + 1)?.time ?: fallback

    companion object {
        const val STALE_AFTER_SEC = 18.0
    }

}

/**
 * Parser for LRC formatted lyrics, as LRCLIB returns them in `syncedLyrics`.
 */
object LrcParser {

    const val MAX_CUES = 4096
    const val MAX_LINE_CHARS = 240
    const val MAX_INPUT_BYTES = 256 * 1024
    private const val MAX_OFFSET_SEC = 60.0

    private val TIMESTAMP = Regex("\\[(\\d{1,3}):(\\d{2})(?:[.:](\\d{1,3}))?]")
    private val WORD_TIMING = Regex("<\\d{1,3}:\\d{2}(?:\\.\\d+)?>")

    /**
     * Parses [syncedLyrics] into ordered cues. Returns an empty timeline when the text holds no usable
     * timestamp, so the caller can fall back to the plain lyrics.
     */
    fun parse(syncedLyrics: String): TimedLyrics {
        if (syncedLyrics.isBlank() || syncedLyrics.length > MAX_INPUT_BYTES) {
            return TimedLyrics(emptyList())
        }

        val offsetSec = parseOffset(syncedLyrics)
        val cues = ArrayList<Cue>()

        for (rawLine in syncedLyrics.lineSequence()) {
            val matches = TIMESTAMP.findAll(rawLine).toList()
            if (matches.isEmpty()) {
                continue
            }

            val text = cleanLine(rawLine.substring(matches.last().range.last + 1))
            if (text.isEmpty()) {
                continue
            }

            for (match in matches) {
                val minutes = match.groupValues[1].toIntOrNull() ?: continue
                val seconds = match.groupValues[2].toIntOrNull() ?: continue
                if (seconds >= 60) {
                    continue
                }

                val fraction = fractionSeconds(match.groupValues[3])
                val time = (minutes * 60 + seconds + fraction - offsetSec).coerceAtLeast(0.0)
                cues.add(Cue(time, text))

                if (cues.size >= MAX_CUES) {
                    break
                }
            }

            if (cues.size >= MAX_CUES) {
                break
            }
        }

        if (cues.isEmpty()) {
            return TimedLyrics(emptyList())
        }

        cues.sortBy { it.time }

        return TimedLyrics(mergeSameTime(cues))
    }

    /**
     * Turns untimed lyrics into one short static line.
     */
    fun firstPlainLine(plainLyrics: String): String {
        if (plainLyrics.isBlank() || plainLyrics.length > MAX_INPUT_BYTES) {
            return ""
        }

        var count = 0
        for (rawLine in plainLyrics.lineSequence()) {
            if (count++ >= 512) {
                break
            }

            val line = cleanLine(rawLine, 96)
            if (line.isNotEmpty()) {
                return line
            }
        }

        return ""
    }

    private fun parseOffset(text: String): Double {
        var offset = 0.0

        for (match in Regex("\\[offset:\\s*([+-]?\\d+)\\s*]", RegexOption.IGNORE_CASE).findAll(text)) {
            val millis = match.groupValues[1].toDoubleOrNull() ?: continue
            offset = (millis / 1000.0).coerceIn(-MAX_OFFSET_SEC, MAX_OFFSET_SEC)
        }

        return offset
    }

    private fun fractionSeconds(digits: String): Double = when (digits.length) {
        1 -> digits.toDoubleOrNull()?.div(10.0) ?: 0.0
        2 -> digits.toDoubleOrNull()?.div(100.0) ?: 0.0
        3 -> digits.toDoubleOrNull()?.div(1000.0) ?: 0.0
        else -> 0.0
    }

    private fun cleanLine(rawLine: String, limit: Int = MAX_LINE_CHARS): String {
        val withoutTimings = WORD_TIMING.replace(rawLine, "")
        val builder = StringBuilder(withoutTimings.length)

        for (char in withoutTimings) {
            if (char == '§' || char.code < 0x20 || char.code == 0x7F) {
                continue
            }

            builder.append(char)
            if (builder.length >= limit) {
                break
            }
        }

        return builder.toString().trim()
    }

    private fun mergeSameTime(cues: List<Cue>): List<Cue> {
        val merged = ArrayList<Cue>(cues.size)
        var pending: Cue? = null

        for (cue in cues) {
            val current = pending
            if (current != null && current.time == cue.time) {
                val text = current.text + " / " + cue.text
                pending = Cue(current.time, text.take(MAX_LINE_CHARS))
            } else {
                if (current != null) {
                    merged.add(current)
                }
                pending = cue
            }
        }

        if (pending != null) {
            merged.add(pending)
        }

        return merged
    }

}
