package wrench.wssfl.chat

import org.apache.logging.log4j.LogManager
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.Clip
import javax.sound.sampled.FloatControl

/**
 * The short sound the `/` list plays when the mouse moves onto a command.
 *
 * The sound is the add-on's own WAV, bundled in the jar. Minecraft only plays its own sound files and
 * only from a resource pack, and an add-on cannot count on one, so the sound plays through Java's own
 * audio instead. Java has no MP3 decoder, so the bundled file is the WAV that the MP3 becomes.
 *
 * The clip opens once, off the render thread, and stays open. Playing it again only rewinds it and
 * starts it, which is quick enough for the render thread.
 */
object HoverSound {

    private val logger = LogManager.getLogger("WSSFL/HoverSound")

    private const val RESOURCE = "/wrench/wssfl/sounds/mouse_hover.wav"

    /** How loud the sound plays, where 1 is the file itself. */
    private const val VOLUME = 0.6f

    @Volatile
    private var clip: Clip? = null

    @Volatile
    private var started = false

    private var lastNanos = 0L

    /** Starts the one-time load. Safe to call on every frame. */
    fun prepare() {
        if (started) {
            return
        }

        started = true
        Thread(::load, "WSSFL hover sound").apply { isDaemon = true }.start()
    }

    /**
     * Plays the sound from its start, skipping a request that comes right after the last one, so a
     * fast mouse never stacks the sound on itself.
     */
    fun play() {
        prepare()

        val now = System.nanoTime()
        if (lastNanos != 0L && now - lastNanos < GAP_NANOS) {
            return
        }

        lastNanos = now
        val sound = clip ?: return

        runCatching {
            if (sound.isRunning) {
                sound.stop()
            }

            sound.framePosition = 0
            sound.start()
        }.onFailure { throwable ->
            logger.warn("Could not play the hover sound.", throwable)
        }
    }

    private fun load() {
        val loaded = runCatching {
            val url = HoverSound::class.java.getResource(RESOURCE)
                ?: error("Missing resource $RESOURCE")

            AudioSystem.getAudioInputStream(url).use { audio ->
                val opened = AudioSystem.getClip()
                opened.open(audio)
                opened
            }
        }.getOrElse { throwable ->
            logger.warn("Could not load the hover sound, the list stays silent.", throwable)
            return
        }

        val control = runCatching { loaded.getControl(FloatControl.Type.MASTER_GAIN) as FloatControl }.getOrNull()

        if (control != null) {
            val gain = (20.0 * kotlin.math.log10(VOLUME.toDouble())).toFloat()
                .coerceIn(control.minimum, control.maximum)
            runCatching { control.value = gain }
        }

        clip = loaded
    }

    /** A second request inside this window is a repeat, not a new row under the mouse. */
    private const val GAP_NANOS = 40_000_000L

}
