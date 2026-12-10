package wrench.wssfl.spotify

import com.sun.jna.Pointer
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference

/**
 * Reads the Windows media session through WinRT and picks the Spotify one.
 *
 * Not thread safe: one instance belongs to the one platform thread that owns it, see
 * [LyricsService]. Nothing here may run on a virtual thread.
 */
internal class SpotifyMediaReader {

    private var manager: Pointer? = null
    private var started = false

    /** True when the last [read] found a Spotify session, even when it had no song loaded. */
    var sawSpotifySession: Boolean = false
        private set

    /**
     * Encoded album cover of the song [read] found, read from the session thumbnail. It is only filled
     * when the song changed, and it is null when Windows has no thumbnail for it.
     */
    var artwork: ByteArray? = null
        private set

    private var artworkKey: String? = null

    /**
     * Initialises WinRT for the calling thread and activates the session manager statics.
     */
    fun open(): Boolean {
        if (!WinRt.roInitialize()) {
            return false
        }

        started = true
        return true
    }

    fun close() {
        releaseManager()

        if (started) {
            WinRt.roUninitialize()
            started = false
        }
    }

    /**
     * Reads the current Spotify track, or null when Spotify is not running or has nothing loaded.
     */
    fun read(): Track? {
        artwork = null

        val manager = obtainManager() ?: return null
        val sessions = sessions(manager) ?: return null

        try {
            val chosen = pickSpotifySession(sessions)
            sawSpotifySession = chosen != null

            if (chosen == null) {
                return null
            }

            try {
                return readTrack(chosen)
            } finally {
                WinRt.release(chosen)
            }
        } finally {
            WinRt.release(sessions)
        }
    }

    private fun obtainManager(): Pointer? {
        manager?.let { return it }

        val factory = WinRt.activationFactory(CLASS_ID, WinRt.iidSessionManagerStatics) ?: return null

        try {
            val operation = PointerByReference()
            // Slot 6 of the statics interface: RequestAsync.
            if (WinRt.call(factory, 6, operation) < 0) {
                return null
            }

            val request = operation.value ?: return null

            try {
                val obtained = WinRt.await(request) ?: return null
                manager = obtained
                return obtained
            } finally {
                WinRt.release(request)
            }
        } finally {
            WinRt.release(factory)
        }
    }

    private fun sessions(manager: Pointer): Pointer? {
        val out = PointerByReference()

        // Slot 7: GetSessions.
        if (WinRt.call(manager, 7, out) < 0) {
            releaseManager()
            return null
        }

        return out.value
    }

    /**
     * Returns the first playing Spotify session, or else the first Spotify session. All other
     * sessions are released on the way.
     */
    private fun pickSpotifySession(collection: Pointer): Pointer? {
        val countRef = IntByReference()

        // Slot 7: IVectorView.Size.
        if (WinRt.call(collection, 7, countRef) < 0) {
            return null
        }

        var idle: Pointer? = null
        var playing: Pointer? = null

        try {
            for (index in 0 until countRef.value.coerceIn(0, MAX_SESSIONS)) {
                val out = PointerByReference()

                // Slot 6: IVectorView.GetAt.
                if (WinRt.call(collection, 6, index, out) < 0) {
                    continue
                }

                val session = out.value ?: continue
                val id = WinRt.stringProperty(session, 6, MAX_ID_CHARS)?.lowercase()

                if (id == null || !id.contains(SPOTIFY_ID)) {
                    WinRt.release(session)
                    continue
                }

                val isPlaying = isPlaying(session)

                if (isPlaying && playing == null) {
                    playing = session
                } else if (!isPlaying && idle == null) {
                    idle = session
                } else {
                    WinRt.release(session)
                }
            }

            val chosen = playing ?: idle
            if (chosen !== playing) {
                WinRt.release(playing)
            } else {
                WinRt.release(idle)
            }

            return chosen
        } catch (error: Throwable) {
            WinRt.release(playing)
            WinRt.release(idle)
            throw error
        }
    }

    private fun isPlaying(session: Pointer): Boolean {
        val info = playbackInfo(session) ?: return false

        try {
            return WinRt.intProperty(info, PLAYBACK_STATUS_SLOT) == STATUS_PLAYING
        } finally {
            WinRt.release(info)
        }
    }

    private fun playbackInfo(session: Pointer): Pointer? {
        val out = PointerByReference()

        // Slot 9: GetPlaybackInfo.
        if (WinRt.call(session, 9, out) < 0) {
            return null
        }

        return out.value
    }

    private fun readTrack(session: Pointer): Track? {
        val playing = isPlaying(session)

        val properties = mediaProperties(session) ?: return null
        var thumbnail: Pointer? = null

        try {
            val title = WinRt.stringProperty(properties, 6, MAX_TEXT_CHARS)
            val artist = WinRt.stringProperty(properties, 9, MAX_TEXT_CHARS)
            val album = WinRt.stringProperty(properties, 10, MAX_TEXT_CHARS)
            thumbnail = WinRt.objectProperty(properties, THUMBNAIL_SLOT)

            val timelineRef = PointerByReference()

            // Slot 8: GetTimelineProperties.
            if (WinRt.call(session, 8, timelineRef) < 0) {
                return null
            }

            val timeline = timelineRef.value ?: return null
            val durationTicks: Long?
            val positionTicks: Long?
            val lastUpdatedTicks: Long?

            try {
                durationTicks = WinRt.longProperty(timeline, 7)
                positionTicks = WinRt.longProperty(timeline, 10)
                lastUpdatedTicks = WinRt.longProperty(timeline, 11)
            } finally {
                WinRt.release(timeline)
            }

            if (durationTicks == null || positionTicks == null) {
                return null
            }

            var positionSec = positionTicks / TICKS_PER_SECOND

            // The media API updates the position lazily, so add the time since it last did while playing.
            if (playing && lastUpdatedTicks != null && lastUpdatedTicks > 0L) {
                val elapsed = (WinRt.nowTicks() - lastUpdatedTicks).coerceIn(0L, MAX_CATCH_UP_TICKS)
                positionSec += elapsed / TICKS_PER_SECOND
            }

            val track = Track.of(
                title = title,
                artist = artist,
                album = album,
                durationSec = durationTicks / TICKS_PER_SECOND,
                positionSec = positionSec,
                playing = playing,
                observedAtNanos = System.nanoTime(),
            ) ?: return null

            readArtwork(track, thumbnail)
            return track
        } finally {
            WinRt.release(thumbnail)
            WinRt.release(properties)
        }
    }

    /**
     * Reads the cover of [track] once per song. A failure is not retried for that song, the art lookup
     * fallback takes over instead.
     */
    private fun readArtwork(track: Track, thumbnail: Pointer?) {
        if (artworkKey == track.canonicalKey) {
            return
        }

        artworkKey = track.canonicalKey
        artwork = if (thumbnail == null) null else runCatching { WinRt.readStream(thumbnail, MAX_ART_BYTES) }.getOrNull()
    }

    private fun mediaProperties(session: Pointer): Pointer? {
        val operationRef = PointerByReference()

        // Slot 7: TryGetMediaPropertiesAsync.
        if (WinRt.call(session, 7, operationRef) < 0) {
            return null
        }

        val operation = operationRef.value ?: return null

        try {
            return WinRt.await(operation)
        } finally {
            WinRt.release(operation)
        }
    }

    private fun releaseManager() {
        WinRt.release(manager)
        manager = null
    }

    companion object {
        private const val CLASS_ID = "Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager"
        private const val SPOTIFY_ID = "spotify"
        private const val MAX_SESSIONS = 256
        private const val MAX_ID_CHARS = 1024
        private const val MAX_TEXT_CHARS = 512
        private const val PLAYBACK_STATUS_SLOT = 7
        private const val STATUS_PLAYING = 4
        private const val THUMBNAIL_SLOT = 15
        private const val MAX_ART_BYTES = 3 * 1024 * 1024
        private const val TICKS_PER_SECOND = 10_000_000.0
        private const val MAX_CATCH_UP_TICKS = 36_000_000_000L
    }

}
