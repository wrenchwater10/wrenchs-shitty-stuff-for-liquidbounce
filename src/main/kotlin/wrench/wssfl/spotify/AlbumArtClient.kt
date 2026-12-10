package wrench.wssfl.spotify

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder

/**
 * Album cover lookup for songs Windows has no thumbnail for.
 *
 * No account and no token: the public iTunes Search API answers with a cover URL, and that image is
 * downloaded once. Blocking, so it belongs on the worker thread only.
 */
object AlbumArtClient {

    sealed class Result {
        data class Found(val bytes: ByteArray) : Result()
        data object Missing : Result()
        data object Busy : Result()
    }

    private const val SEARCH_URL = "https://itunes.apple.com/search"
    private const val USER_AGENT = "WSSFL/1.0.0 (NowPlaying)"
    private const val CONNECT_TIMEOUT_MILLIS = 4_000
    private const val READ_TIMEOUT_MILLIS = 8_000
    private const val DEADLINE_NANOS = 10_000_000_000L
    private const val MAX_SEARCH_BYTES = 256 * 1024
    private const val MAX_IMAGE_BYTES = 3 * 1024 * 1024
    private const val MAX_RESULTS = 10
    private const val SMALL_ART = "100x100bb"
    private const val LARGE_ART = "600x600bb"

    /**
     * Looks the cover of [track] up and downloads it, or null when there is none.
     */
    fun fetch(track: Track): Result {
        val artUrl = when (val search = request(searchUrl(track), MAX_SEARCH_BYTES, "application/json")) {
            is Response.Ok -> pickArtwork(search.body, track)
            Response.Busy -> return Result.Busy
            else -> null
        } ?: return Result.Missing

        val image = when (val response = request(artUrl, MAX_IMAGE_BYTES, "image/*")) {
            is Response.Ok -> response.body
            Response.Busy -> return Result.Busy
            else -> return Result.Missing
        }

        return if (looksLikeImage(image)) Result.Found(image) else Result.Missing
    }

    private fun searchUrl(track: Track): String {
        val term = encode("${track.title} ${track.artist}")

        return "$SEARCH_URL?term=$term&media=music&entity=song&limit=$MAX_RESULTS"
    }

    /**
     * Picks the cover of the entry with the same title, preferring the one by the same artist.
     */
    private fun pickArtwork(body: ByteArray, track: Track): String? {
        val results = try {
            val root = JsonParser.parseString(String(body, Charsets.UTF_8))
            if (!root.isJsonObject) return null
            root.asJsonObject.getAsJsonArray("results") ?: return null
        } catch (error: Exception) {
            return null
        }

        val wantedTitle = LrclibClient.normalise(track.title)
        val wantedArtist = LrclibClient.normalise(track.artist)
        var fallback: String? = null

        for (element in results) {
            if (!element.isJsonObject) {
                continue
            }

            val entry = element.asJsonObject
            val title = entry.string("trackName") ?: continue
            val art = entry.string("artworkUrl100") ?: continue

            if (LrclibClient.normalise(title) != wantedTitle) {
                continue
            }

            if (fallback == null) {
                fallback = art
            }

            val artist = LrclibClient.normalise(entry.string("artistName").orEmpty())
            if (artist == wantedArtist) {
                return large(art)
            }
        }

        return fallback?.let(::large)
    }

    private fun large(url: String): String = url.replace(SMALL_ART, LARGE_ART)

    private fun encode(value: String): String =
        URLEncoder.encode(value, Charsets.UTF_8).replace("+", "%20")

    private fun looksLikeImage(bytes: ByteArray): Boolean {
        if (bytes.size < 4) {
            return false
        }

        val jpeg = bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte()
        val png = bytes[0] == 0x89.toByte() && bytes[1] == 'P'.code.toByte() &&
            bytes[2] == 'N'.code.toByte() && bytes[3] == 'G'.code.toByte()

        return jpeg || png
    }

    private fun request(url: String, maxBytes: Int, accept: String): Response {
        var connection: HttpURLConnection? = null

        try {
            connection = (URI.create(url).toURL().openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MILLIS
                readTimeout = READ_TIMEOUT_MILLIS
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept", accept)
            }

            return when (val code = connection.responseCode) {
                200 -> {
                    val body = readBody(connection, maxBytes)
                    if (body == null) Response.Failed else Response.Ok(body)
                }

                429, 503 -> Response.Busy
                404 -> Response.NotFound
                else -> Response.Failed
            }
        } catch (error: IOException) {
            return Response.Failed
        } finally {
            connection?.disconnect()
        }
    }

    private fun readBody(connection: HttpURLConnection, maxBytes: Int): ByteArray? {
        val stream = connection.inputStream
        val buffer = ByteArray(16 * 1024)
        val output = ByteArrayOutputStream(MIN_BODY_BYTES)
        val deadline = System.nanoTime() + DEADLINE_NANOS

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
                if (output.size() > maxBytes) {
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

    private fun JsonObject.string(name: String): String? =
        get(name)?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString

    private const val MIN_BODY_BYTES = 8 * 1024

    private sealed class Response {
        data class Ok(val body: ByteArray) : Response()
        data object NotFound : Response()
        data object Failed : Response()
        data object Busy : Response()
    }

}
