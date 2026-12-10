package wrench.wssfl.spotify

import org.apache.logging.log4j.LogManager
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToLong
import kotlin.random.Random

/**
 * The one shared Windows media worker.
 *
 * Consumers [acquire] it while they need it and [release] it again; the worker runs while at least one
 * consumer holds it. It owns the media thread, the HTTP thread and the caches, so the render thread only
 * ever reads [snapshot].
 *
 * A consumer says what it needs: the lyrics HUD asks for [lyrics] only, the Now Playing card for [art]
 * only, so neither pays for the other's lookups.
 */
object LyricsService {

    /**
     * One immutable view of the worker, published about every 750 ms.
     */
    data class Snapshot(
        val track: Track?,
        val lyrics: LyricsResult?,
        val status: String,
        val loading: Boolean,
        /** Media only status, without any lyrics wording, for the Now Playing card. */
        val media: String = "",
        /** Encoded album cover of [track], or null when there is none (yet). */
        val art: ByteArray? = null,
    )

    private const val POLL_INTERVAL_MILLIS = 750L
    private const val QUEUE_POLL_MILLIS = 150L
    private const val TRACK_MAX_AGE_NANOS = 4_000_000_000L
    private const val MAX_CACHE_ENTRIES = 16
    private const val MAX_ART_ENTRIES = 16
    private const val MIN_LOOKUP_GAP_NANOS = 1_000_000_000L
    private const val ART_MISS_TTL_NANOS = 600_000_000_000L
    private const val ART_BACKOFF_NANOS = 60_000_000_000L

    private val logger = LogManager.getLogger("SpotifyLyrics")
    private val windows = System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)

    private val snapshotRef = AtomicReference(Snapshot(null, null, idleStatus(), false))

    /** The latest snapshot. Safe to read from any thread. */
    val snapshot: Snapshot get() = snapshotRef.get()

    private val consumers = AtomicInteger(0)
    private val artConsumers = AtomicInteger(0)
    private val lyricsConsumers = AtomicInteger(0)
    private val lock = Any()
    private var worker: Worker? = null

    private fun idleStatus(): String =
        if (windows) SpotifyStrings.LOOKING_FOR_SPOTIFY else SpotifyStrings.WINDOWS_ONLY

    /**
     * Starts the worker when the first consumer arrives.
     */
    fun acquire(art: Boolean = false, lyrics: Boolean = true) {
        synchronized(lock) {
            if (art) {
                artConsumers.incrementAndGet()
            }
            if (lyrics) {
                lyricsConsumers.incrementAndGet()
            }

            val count = consumers.incrementAndGet()
            if (count > 1 || worker != null) {
                return
            }

            if (!windows) {
                snapshotRef.set(Snapshot(null, null, SpotifyStrings.WINDOWS_ONLY, false, SpotifyStrings.WINDOWS_ONLY))
                return
            }

            worker = Worker({ lyricsConsumers.get() > 0 }, { artConsumers.get() > 0 }).also { it.start() }
        }
    }

    /**
     * Stops the worker when the last consumer leaves.
     */
    fun release(art: Boolean = false, lyrics: Boolean = true) {
        synchronized(lock) {
            if (consumers.get() == 0) {
                return
            }

            if (art && artConsumers.get() > 0) {
                artConsumers.decrementAndGet()
            }
            if (lyrics && lyricsConsumers.get() > 0) {
                lyricsConsumers.decrementAndGet()
            }

            if (consumers.decrementAndGet() > 0) {
                return
            }

            worker?.stop()
            worker = null
            snapshotRef.set(Snapshot(null, null, idleStatus(), false))
        }
    }

    /**
     * Stops the worker whatever the consumer count says, for client shutdown.
     */
    fun shutdown() {
        synchronized(lock) {
            consumers.set(0)
            artConsumers.set(0)
            lyricsConsumers.set(0)
            worker?.stop()
            worker = null
            snapshotRef.set(Snapshot(null, null, idleStatus(), false))
        }
    }

    /**
     * The worker itself: a media thread and a lookup thread, both plain daemon threads.
     */
    private class Worker(
        private val wantsLyrics: () -> Boolean,
        private val wantsArt: () -> Boolean,
    ) {

        private val running = AtomicBoolean(true)
        private val trackRef = AtomicReference<Track?>(null)
        private val lyricsKeyRef = AtomicReference<String?>(null)
        private val lyricsRef = AtomicReference<LyricsResult?>(null)
        private val loadingRef = AtomicBoolean(false)
        private val lookupInFlight = AtomicBoolean(false)
        private val lastLookupNanos = AtomicLong(0L)
        private val lookupBlockedUntil = AtomicLong(0L)
        private val queue = LinkedBlockingQueue<Track>(1)
        private val sawSession = AtomicBoolean(false)

        private val artKeyRef = AtomicReference<String?>(null)
        private val artRef = AtomicReference<ByteArray?>(null)
        private val artQueue = LinkedBlockingQueue<Track>(1)
        private val artInFlight = AtomicBoolean(false)
        private val artBlockedUntil = AtomicLong(0L)

        private val cache = object : LinkedHashMap<String, CacheEntry>(MAX_CACHE_ENTRIES, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CacheEntry>?): Boolean =
                size > MAX_CACHE_ENTRIES
        }

        private val artCache = object : LinkedHashMap<String, ArtEntry>(MAX_ART_ENTRIES, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ArtEntry>?): Boolean =
                size > MAX_ART_ENTRIES
        }

        private var lastStatus = ""
        private val mediaThread = Thread(::mediaLoop, "WSSFL-Spotify-Media").apply { isDaemon = true }
        private val lookupThread = Thread(::lookupLoop, "WSSFL-Spotify-Lookup").apply { isDaemon = true }

        fun start() {
            mediaThread.start()
            lookupThread.start()
        }

        fun stop() {
            running.set(false)
            queue.clear()
            artQueue.clear()
            mediaThread.interrupt()
            lookupThread.interrupt()

            runCatching { mediaThread.join(2_000) }
            runCatching { lookupThread.join(2_000) }
        }

        /**
         * Polls the media session. This is the only thread that touches WinRT, and it is a plain thread,
         * never a virtual one - WinRT does not work on virtual threads.
         */
        private fun mediaLoop() {
            val reader = SpotifyMediaReader()

            try {
                if (!reader.open()) {
                    publish(SpotifyStrings.LOOKING_FOR_SPOTIFY)
                    return
                }

                while (running.get()) {
                    val track = runCatching { reader.read() }.getOrNull()
                    sawSession.set(reader.sawSpotifySession)

                    if (track != null) {
                        trackRef.set(track)

                        if (wantsLyrics()) {
                            considerLookup(track)
                        }
                        if (wantsArt()) {
                            considerArt(track, reader.artwork)
                        } else {
                            clearArt()
                        }
                    } else {
                        dropStaleTrack()
                    }

                    publish()
                    Thread.sleep(POLL_INTERVAL_MILLIS)
                }
            } catch (interrupted: InterruptedException) {
                // Stopping.
            } catch (error: Throwable) {
                logger.warn("Spotify media reader stopped: {}", error.message)
                publish(SpotifyStrings.PLAY_A_SONG)
            } finally {
                runCatching { reader.close() }
            }
        }

        private fun lookupLoop() {
            while (running.get()) {
                val artTrack = try {
                    artQueue.poll(QUEUE_POLL_MILLIS, TimeUnit.MILLISECONDS)
                } catch (interrupted: InterruptedException) {
                    return
                }

                if (artTrack != null) {
                    fetchArt(artTrack)
                    continue
                }

                val track = try {
                    queue.poll(QUEUE_POLL_MILLIS, TimeUnit.MILLISECONDS) ?: continue
                } catch (interrupted: InterruptedException) {
                    return
                }

                val waitNanos = lastLookupNanos.get() + MIN_LOOKUP_GAP_NANOS - System.nanoTime()
                if (waitNanos > 0) {
                    try {
                        Thread.sleep((waitNanos / 1_000_000.0).roundToLong().coerceAtLeast(1))
                    } catch (interrupted: InterruptedException) {
                        return
                    }
                }

                loadingRef.set(true)
                publish()

                val result = try {
                    LrclibClient.fetch(track)
                } catch (error: Throwable) {
                    LyricsResult.error(SpotifyStrings.PROVIDER_BUSY, 30)
                }

                lastLookupNanos.set(System.nanoTime())
                result.retryHintSeconds()?.let { hint ->
                    if (result.kind == LyricsResult.Kind.RATE_LIMITED) {
                        lookupBlockedUntil.set(System.nanoTime() + hint * 1_000_000_000L)
                    }
                }
                store(track.canonicalKey, result)

                if (trackRef.get()?.canonicalKey == track.canonicalKey) {
                    lyricsKeyRef.set(track.canonicalKey)
                    lyricsRef.set(result)
                }

                loadingRef.set(false)
                lookupInFlight.set(false)
                publish()
            }
        }

        /**
         * Queues a lyrics lookup when the song is not cached, none is running, and the provider did not
         * ask us to wait.
         */
        private fun considerLookup(track: Track) {
            // The provider asked us to wait, so do not send another lookup yet.
            if (System.nanoTime() < lookupBlockedUntil.get()) {
                return
            }

            val cached = lookup(track.canonicalKey)
            if (cached != null) {
                if (lyricsKeyRef.get() != track.canonicalKey) {
                    lyricsKeyRef.set(track.canonicalKey)
                    lyricsRef.set(cached)
                }
                return
            }

            if (queue.any { it.canonicalKey == track.canonicalKey }) {
                return
            }

            if (!lookupInFlight.compareAndSet(false, true)) {
                return
            }

            if (!queue.offer(track)) {
                lookupInFlight.set(false)
            }
        }

        /**
         * Takes the cover Windows gave us, or queues the art lookup fallback for this song.
         */
        private fun considerArt(track: Track, direct: ByteArray?) {
            val key = track.canonicalKey

            if (direct != null) {
                storeArt(key, direct, Long.MAX_VALUE)
                artKeyRef.set(key)
                artRef.set(direct)
                return
            }

            // Already resolved for this song, either to bytes or to nothing.
            if (artKeyRef.get() == key) {
                return
            }

            val entry = artEntry(key)
            if (entry != null) {
                artKeyRef.set(key)
                artRef.set(entry.bytes)
                return
            }

            if (System.nanoTime() < artBlockedUntil.get()) {
                return
            }

            if (artQueue.any { it.canonicalKey == key } || !artInFlight.compareAndSet(false, true)) {
                return
            }

            if (!artQueue.offer(track)) {
                artInFlight.set(false)
            }
        }

        private fun fetchArt(track: Track) {
            if (!wantsArt()) {
                artInFlight.set(false)
                return
            }

            val result = try {
                AlbumArtClient.fetch(track)
            } catch (error: Throwable) {
                AlbumArtClient.Result.Missing
            }

            val bytes = when (result) {
                is AlbumArtClient.Result.Found -> result.bytes
                AlbumArtClient.Result.Missing -> null
                AlbumArtClient.Result.Busy -> {
                    artBlockedUntil.set(System.nanoTime() + ART_BACKOFF_NANOS)
                    null
                }
            }

            // A miss is remembered for a while, so a song without a cover is not looked up every tick.
            storeArt(track.canonicalKey, bytes, System.nanoTime() + ART_MISS_TTL_NANOS)

            if (trackRef.get()?.canonicalKey == track.canonicalKey) {
                artKeyRef.set(track.canonicalKey)
                artRef.set(bytes)
            }

            artInFlight.set(false)
            publish()
        }

        private fun dropStaleTrack() {
            val track = trackRef.get() ?: return
            if (System.nanoTime() - track.observedAtNanos > TRACK_MAX_AGE_NANOS) {
                trackRef.set(null)
                lyricsKeyRef.set(null)
                lyricsRef.set(null)
                clearArt()
            }
        }

        private fun clearArt() {
            artKeyRef.set(null)
            artRef.set(null)
        }

        private fun lookup(key: String): LyricsResult? {
            synchronized(cache) {
                val entry = cache[key] ?: return null
                if (System.nanoTime() > entry.expiresAtNanos) {
                    cache.remove(key)
                    return null
                }
                return entry.result
            }
        }

        private fun store(key: String, result: LyricsResult) {
            synchronized(cache) {
                cache[key] = CacheEntry(result, expiryFor(result))
            }
        }

        private fun artEntry(key: String): ArtEntry? {
            synchronized(artCache) {
                val entry = artCache[key] ?: return null
                if (System.nanoTime() > entry.expiresAtNanos) {
                    artCache.remove(key)
                    return null
                }
                return entry
            }
        }

        private fun storeArt(key: String, bytes: ByteArray?, expiresAtNanos: Long) {
            synchronized(artCache) {
                artCache[key] = ArtEntry(bytes, expiresAtNanos)
            }
        }

        /**
         * Success is kept for the whole session, everything else carries the provider's hint plus up to
         * 25 % jitter so that retries of different songs do not line up.
         */
        private fun expiryFor(result: LyricsResult): Long {
            val hint = result.retryHintSeconds() ?: return Long.MAX_VALUE
            val jitter = 1.0 + Random.nextDouble() * 0.25
            return System.nanoTime() + (hint * jitter * 1e9).toLong()
        }

        private fun publish(forcedStatus: String? = null) {
            val track = trackRef.get()
            val lyrics = track?.let { current -> lyricsRef.get().takeIf { lyricsKeyRef.get() == current.canonicalKey } }
            val art = track?.let { current -> artRef.get().takeIf { artKeyRef.get() == current.canonicalKey } }
            val status = forcedStatus ?: statusFor(track, lyrics, sawSession.get())
            val media = mediaStatus(track, sawSession.get())

            snapshotRef.set(Snapshot(track, lyrics, status, loadingRef.get(), media, art))

            if (status != lastStatus) {
                lastStatus = status
                logger.info("Spotify lyrics: {}", status)
            }
        }

        private fun statusFor(track: Track?, lyrics: LyricsResult?, hasSession: Boolean): String = when {
            loadingRef.get() -> SpotifyStrings.LOOKING_UP_LYRICS
            track == null -> if (hasSession) SpotifyStrings.PLAY_A_SONG else SpotifyStrings.LOOKING_FOR_SPOTIFY
            !track.playing -> SpotifyStrings.paused(NowPlayingStrings.PAUSED)
            lyrics == null -> SpotifyStrings.LOOKING_UP_LYRICS
            else -> lyrics.status
        }

        private fun mediaStatus(track: Track?, hasSession: Boolean): String = when {
            track == null -> if (hasSession) NowPlayingStrings.NO_TRACK else SpotifyStrings.LOOKING_FOR_SPOTIFY
            !track.playing -> NowPlayingStrings.PAUSED
            else -> ""
        }

        private data class CacheEntry(val result: LyricsResult, val expiresAtNanos: Long)

        private data class ArtEntry(val bytes: ByteArray?, val expiresAtNanos: Long)

    }

}
