package wrench.wssfl.spotify

/**
 * Every user-facing string of the Now Playing card, in one place.
 */
object NowPlayingStrings {

    const val HUD_DESCRIPTION = "Shows the Spotify song that is playing, with its album cover."

    const val PLACEHOLDER_TITLE = "Now Playing"
    const val NO_TRACK = "Open Spotify desktop and play a song"
    const val PAUSED = "Paused"

    /** "2:11", or "0:00" for a missing or broken value. */
    fun time(seconds: Double): String {
        val whole = if (seconds.isFinite() && seconds > 0.0) seconds.toLong() else 0L

        return "${whole / 60}:${(whole % 60).toString().padStart(2, '0')}"
    }

    /** "2:11 / 3:48", or "2:11" when the duration is unknown. */
    fun timestamp(elapsed: Double, total: Double): String {
        val left = time(elapsed)

        return if (total.isFinite() && total > 0.0) "$left / ${time(total)}" else left
    }

}
