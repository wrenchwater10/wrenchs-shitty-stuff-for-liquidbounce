package wrench.wssfl.spotify

import kotlin.math.roundToLong

/**
 * One reading of the Windows media session, normalised and validated.
 *
 * [positionSec] is the position the media API reported, [observedAtNanos] is when it was read.
 * The API updates lazily, so never use [positionSec] as it is - call [positionAt].
 */
data class Track(
    val title: String,
    val artist: String,
    val album: String,
    val durationSec: Double,
    val positionSec: Double,
    val playing: Boolean,
    val observedAtNanos: Long,
) {

    /** Identity of the song, used as the lyrics cache key. */
    val canonicalKey: String =
        title + SEPARATOR + artist + SEPARATOR + album + SEPARATOR + durationSec.roundToLong()

    /**
     * Position at [nowNanos], extrapolated from the last reading but never by more than
     * [MAX_EXTRAPOLATION_SEC].
     */
    fun positionAt(nowNanos: Long): Double {
        val base = positionSec.coerceIn(0.0, durationSec)
        if (!playing) {
            return base
        }

        val elapsed = (nowNanos - observedAtNanos) / 1e9
        return (base + elapsed.coerceIn(0.0, MAX_EXTRAPOLATION_SEC)).coerceIn(0.0, durationSec)
    }

    /** Seconds left of the extrapolation window, used to tell a stale reading. */
    fun ageNanos(nowNanos: Long): Long = nowNanos - observedAtNanos

    companion object {

        const val SEPARATOR = '\u001f'
        const val MAX_TEXT_LENGTH = 512
        const val MAX_EXTRAPOLATION_SEC = 3.0

        /**
         * Builds a track from raw session values, or null when the values do not describe a playable song.
         */
        fun of(
            title: String?,
            artist: String?,
            album: String?,
            durationSec: Double,
            positionSec: Double,
            playing: Boolean,
            observedAtNanos: Long,
        ): Track? {
            val safeTitle = title?.trim().orEmpty()
            val safeArtist = artist?.trim().orEmpty()
            val safeAlbum = album?.trim().orEmpty()

            if (safeTitle.isEmpty() || safeArtist.isEmpty()) {
                return null
            }

            if (safeTitle.length > MAX_TEXT_LENGTH ||
                safeArtist.length > MAX_TEXT_LENGTH ||
                safeAlbum.length > MAX_TEXT_LENGTH
            ) {
                return null
            }

            if (!durationSec.isFinite() || !positionSec.isFinite() || durationSec < 0.0 || positionSec < 0.0) {
                return null
            }

            return Track(
                title = safeTitle,
                artist = safeArtist,
                album = safeAlbum,
                durationSec = durationSec,
                positionSec = positionSec.coerceAtMost(durationSec),
                playing = playing,
                observedAtNanos = observedAtNanos,
            )
        }

    }

}
