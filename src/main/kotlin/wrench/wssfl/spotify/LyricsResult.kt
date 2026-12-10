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
) {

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

        fun synced(timed: TimedLyrics) = LyricsResult(Kind.SYNCED, timed = timed)

        fun plain(line: String) = LyricsResult(Kind.PLAIN, plainLine = line, status = SpotifyStrings.PLAIN_HINT)

        fun instrumental() = LyricsResult(Kind.INSTRUMENTAL, status = SpotifyStrings.INSTRUMENTAL)

        fun notFound() = LyricsResult(Kind.NOT_FOUND, status = SpotifyStrings.NO_LYRICS)

        fun rateLimited(seconds: Int) =
            LyricsResult(Kind.RATE_LIMITED, status = SpotifyStrings.RATE_LIMITED, retryAfterSeconds = seconds)

        fun error(status: String, retryAfterSeconds: Int) =
            LyricsResult(Kind.ERROR, status = status, retryAfterSeconds = retryAfterSeconds)

    }

}
