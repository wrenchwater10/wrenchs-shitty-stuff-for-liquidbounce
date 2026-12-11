package wrench.wssfl.spotify

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder
import java.text.Normalizer
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * LRCLIB client. No account, no token, one host.
 */
object LrclibClient {

    private const val BASE = "https://lrclib.net/api"
    private const val USER_AGENT = "WSSFL/1.0.0 (SpotifyLyrics)"
    private const val CONNECT_TIMEOUT_MILLIS = 4_000
    private const val READ_TIMEOUT_MILLIS = 10_000
    private const val DEADLINE_NANOS = 12_000_000_000L
    private const val MAX_BODY_BYTES = 512 * 1024
    private const val SEARCH_DELAY_MILLIS = 300L
    private const val MAX_SEARCH_RESULTS = 100
    private const val MATCH_DURATION_TOLERANCE_SEC = 2.0

    private val RFC_1123: DateTimeFormatter = DateTimeFormatter.RFC_1123_DATE_TIME

    /**
     * Looks up the lyrics of [track]. Blocking; call it on the worker thread only.
     */
    fun fetch(track: Track): LyricsResult {
        val deadline = System.nanoTime() + DEADLINE_NANOS
        var plainFallback: String? = null
        var plainRecordId: Long? = null

        when (val response = request(getUrl(track), deadline)) {
            is Response.Ok -> {
                val body = parseObject(response.body)
                // The record id is kept, so the player can open the record it came from.
                val recordId = body?.long("id")

                if (body?.boolean("instrumental") == true) {
                    return LyricsResult.instrumental()
                }

                val synced = body?.string("syncedLyrics")
                if (!synced.isNullOrBlank()) {
                    val timed = LrcParser.parse(synced)
                    if (!timed.isEmpty()) {
                        return LyricsResult.synced(timed, recordId)
                    }
                }

                val plain = body?.string("plainLyrics")
                if (!plain.isNullOrBlank()) {
                    plainFallback = LrcParser.firstPlainLine(plain).takeIf { it.isNotEmpty() }
                    plainRecordId = recordId
                }
            }

            Response.NotFound -> Unit
            is Response.RateLimited -> return LyricsResult.rateLimited(response.retryAfterSeconds)
            Response.Busy -> return LyricsResult.error(SpotifyStrings.PROVIDER_BUSY, 2)
            is Response.Failed -> return LyricsResult.error(SpotifyStrings.providerUnavailable(response.code), 30)
        }

        Thread.sleep(SEARCH_DELAY_MILLIS)

        val searched = search(track, deadline) ?: plainFallback?.let { LyricsResult.plain(it, plainRecordId) }

        return searched ?: LyricsResult.notFound()
    }

    private fun search(track: Track, deadline: Long): LyricsResult? {
        val response = request(searchUrl(track), deadline)
        if (response !is Response.Ok) {
            return null
        }

        val entries = try {
            val root = JsonParser.parseString(response.body)
            if (!root.isJsonArray) return null
            root.asJsonArray
        } catch (error: Exception) {
            return null
        }

        if (entries.size() > MAX_SEARCH_RESULTS) {
            return null
        }

        var best: JsonObject? = null
        var bestScore = Double.MAX_VALUE

        for (element in entries) {
            if (!element.isJsonObject) {
                continue
            }

            val candidate = element.asJsonObject
            val candidateTitle = candidate.string("trackName") ?: continue
            val candidateArtist = candidate.string("artistName") ?: continue

            if (normalise(candidateTitle) != normalise(track.title) ||
                normalise(candidateArtist) != normalise(track.artist)
            ) {
                continue
            }

            val duration = candidate.double("duration")
            if (duration == null || abs(duration - track.durationSec) > MATCH_DURATION_TOLERANCE_SEC) {
                continue
            }

            val albumDiffers = normalise(candidate.string("albumName").orEmpty()) != normalise(track.album)
            val synced = candidate.string("syncedLyrics")

            val score = abs(duration - track.durationSec) +
                (if (albumDiffers) 10.0 else 0.0) +
                (if (synced.isNullOrBlank()) 100.0 else 0.0)

            if (score < bestScore) {
                bestScore = score
                best = candidate
            }
        }

        val synced = best?.string("syncedLyrics") ?: return null
        val timed = LrcParser.parse(synced)

        return if (timed.isEmpty()) null else LyricsResult.synced(timed, best.long("id"))
    }

    private fun getUrl(track: Track): String {
        val builder = StringBuilder("$BASE/get?track_name=").append(encode(track.title))
            .append("&artist_name=").append(encode(track.artist))

        if (track.album.isNotBlank()) {
            builder.append("&album_name=").append(encode(track.album))
        }
        if (track.durationSec > 0) {
            builder.append("&duration=").append(track.durationSec.roundToLong())
        }

        return builder.toString()
    }

    private fun searchUrl(track: Track): String =
        "$BASE/search?track_name=${encode(track.title)}&artist_name=${encode(track.artist)}"

    private fun encode(value: String): String =
        URLEncoder.encode(value, Charsets.UTF_8).replace("+", "%20")

    /**
     * NFKC, lower case, curly quotes to ', dashes to -, whitespace collapsed.
     */
    fun normalise(value: String): String {
        val folded = Normalizer.normalize(value, Normalizer.Form.NFKC)
            .lowercase(Locale.ROOT)
            .replace('\u2018', '\'')
            .replace('\u2019', '\'')
            .replace('\u201C', '"')
            .replace('\u201D', '"')
            .replace('\u2013', '-')
            .replace('\u2014', '-')

        return folded.replace(Regex("\\s+"), " ").trim()
    }

    private fun request(url: String, deadline: Long): Response {
        var connection: HttpURLConnection? = null

        try {
            connection = (URI.create(url).toURL().openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MILLIS
                readTimeout = READ_TIMEOUT_MILLIS
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept", "application/json")
            }

            return when (val code = connection.responseCode) {
                200 -> {
                    val body = readBody(connection, deadline)
                    if (body == null) Response.Failed(code) else Response.Ok(String(body, Charsets.UTF_8))
                }

                404 -> Response.NotFound
                429 -> Response.RateLimited(retryAfterSeconds(connection))
                503 -> Response.Busy
                else -> Response.Failed(code)
            }
        } catch (error: IOException) {
            return Response.Failed(0)
        } finally {
            connection?.disconnect()
        }
    }

    private fun readBody(connection: HttpURLConnection, deadline: Long): ByteArray? {
        val stream = connection.inputStream
        val buffer = ByteArray(8 * 1024)
        val output = ByteArrayOutputStream(MIN_BODY_BYTES)

        try {
            while (true) {
                if (System.nanoTime() > deadline) {
                    return null
                }

                val read = stream.read(buffer)
                if (read < 0) {
                    break
                }

                output.write(buffer, 0, read)
                if (output.size() > MAX_BODY_BYTES) {
                    return null
                }
            }
        } catch (error: IOException) {
            return null
        } finally {
            runCatching { stream.close() }
        }

        return output.toByteArray()
    }

    private fun retryAfterSeconds(connection: HttpURLConnection): Int {
        val header = connection.getHeaderField("Retry-After") ?: return DEFAULT_RETRY_SECONDS

        header.trim().toIntOrNull()?.let { return it.coerceAtLeast(1) }

        return runCatching {
            val date = ZonedDateTime.parse(header, RFC_1123)
            val seconds = date.toEpochSecond() - ZonedDateTime.now().toEpochSecond()
            seconds.toInt().coerceAtLeast(1)
        }.getOrDefault(DEFAULT_RETRY_SECONDS)
    }

    private fun parseObject(body: String): JsonObject? = try {
        val root = JsonParser.parseString(body)
        if (root.isJsonObject) root.asJsonObject else null
    } catch (error: Exception) {
        null
    }

    private fun JsonObject.string(name: String): String? =
        get(name)?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString

    private fun JsonObject.boolean(name: String): Boolean =
        get(name)?.takeIf { it.isJsonPrimitive }?.asBoolean ?: false

    private fun JsonObject.double(name: String): Double? =
        get(name)?.takeIf { it.isJsonPrimitive }?.asDouble

    private fun JsonObject.long(name: String): Long? =
        get(name)?.takeIf { it.isJsonPrimitive }?.asLong

    private const val DEFAULT_RETRY_SECONDS = 60
    private const val MIN_BODY_BYTES = 8 * 1024

    private sealed class Response {
        data class Ok(val body: String) : Response()
        data class RateLimited(val retryAfterSeconds: Int) : Response()
        data class Failed(val code: Int) : Response()
        data object NotFound : Response()
        data object Busy : Response()
    }

}
