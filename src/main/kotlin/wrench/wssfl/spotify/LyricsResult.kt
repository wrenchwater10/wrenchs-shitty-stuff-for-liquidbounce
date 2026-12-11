package wrench.wssfl.spotify

/**
 * One lyrics lookup result. Immutable, so it can be handed to the render thread as it is.
 */
data class LyricsResult(
    val kind: Kind,
    val timed: TimedLyrics? = null,
    val plainLine: String? = null,
    val status: String = "",
    val retryAfterSeconds: Int = 0,
    /** LRCLIB record this result came from, when it came from a record. */
    val recordId: Long? = null,
) {

    /** Link of the record, for `.spotify lrclib link`, or null when there is no record. */
    val link: String? get() = recordId?.let { "$RECORD_URL$it" }

    enum class Kind {
        SYNCED,
        PLAIN,
        INSTRUMENTAL,
        NOT_FOUND,
        RATE_LIMITED,
        ERROR,
    }

    /** True when a retry makes sense later, with the provider's hint. */
    fun retryHintSeconds(): Int? = when (kind) {
        Kind.RATE_LIMITED -> retryAfterSeconds.coerceAtLeast(1)
        Kind.ERROR -> retryAfterSeconds.coerceAtLeast(1)
        Kind.NOT_FOUND -> 600
        Kind.INSTRUMENTAL -> 600
        else -> null
    }

    companion object {

        fun synced(timed: TimedLyrics, recordId: Long? = null) =
            LyricsResult(Kind.SYNCED, timed = timed, recordId = recordId)

        fun plain(line: String, recordId: Long? = null) =
            LyricsResult(Kind.PLAIN, plainLine = line, status = SpotifyStrings.PLAIN_HINT, recordId = recordId)

        fun instrumental() = LyricsResult(Kind.INSTRUMENTAL, status = SpotifyStrings.INSTRUMENTAL)

        fun notFound() = LyricsResult(Kind.NOT_FOUND, status = SpotifyStrings.NO_LYRICS)

        fun rateLimited(seconds: Int) =
            LyricsResult(Kind.RATE_LIMITED, status = SpotifyStrings.RATE_LIMITED, retryAfterSeconds = seconds)

        fun error(status: String, retryAfterSeconds: Int) =
            LyricsResult(Kind.ERROR, status = status, retryAfterSeconds = retryAfterSeconds)

        private const val RECORD_URL = "https://lrclib.net/api/get/"

    }

}
