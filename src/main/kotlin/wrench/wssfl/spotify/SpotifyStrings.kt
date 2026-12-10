package wrench.wssfl.spotify

/**
 * Every user-facing string of the Spotify lyrics feature, in one place.
 */
object SpotifyStrings {

    const val WINDOWS_ONLY = "Spotify lyrics need Windows"

    const val LOOKING_FOR_SPOTIFY = "Looking for Spotify…"
    const val PLAY_A_SONG = "Open Spotify desktop and play a song"
    const val LOOKING_UP_LYRICS = "Looking up lyrics…"
    const val NO_LYRICS = "No lyrics found for this song"
    const val INSTRUMENTAL = "Instrumental track"
    const val RATE_LIMITED = "Lyrics service is busy, retrying later"
    const val PROVIDER_BUSY = "Lyrics service is busy, retrying"
    const val PLAIN_HINT = "No timed lyrics for this song"

    const val PAUSED_PREFIX = "Spotify paused: "
    const val PLACEHOLDER = "Spotify Lyrics"
    const val PLACEHOLDER_HINT = "Open Spotify desktop and play a song"

    const val HUD_DESCRIPTION = "Shows the current Spotify lyric line."

    fun paused(status: String): String = PAUSED_PREFIX + status

    fun providerUnavailable(code: Int): String = "Lyrics service unavailable (HTTP $code)"

}
