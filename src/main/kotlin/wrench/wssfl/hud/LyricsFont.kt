package wrench.wssfl.hud

import kotlinx.coroutines.runBlocking
import net.ccbluex.liquidbounce.render.FontFace
import net.ccbluex.liquidbounce.render.FontManager
import net.ccbluex.liquidbounce.render.engine.font.FontRenderer
import net.minecraft.client.Minecraft
import org.apache.logging.log4j.LogManager

/**
 * The font the lyrics box draws with.
 *
 * It is the add-on's own Inter Medium, which has the musical note glyphs that the theme font lacks.
 * It is bundled in the add-on, so nobody has to change the client to get the notes.
 *
 * It loads once, off the render thread, under its own family name, so it never replaces the client's
 * face. Until it is ready - or if it cannot load - the lyrics fall back to the client font, and
 * [LyricText] then swaps the notes for a tilde.
 */
object LyricsFont {

    private val logger = LogManager.getLogger("WSSFL/LyricsFont")

    private const val RESOURCE = "/wrench/wssfl/fonts/Inter-Medium.ttf"

    /** Unique family name, so the client's own Inter face stays untouched. */
    private const val FAMILY = "WSSFL Lyrics"

    @Volatile
    private var face: FontFace? = null

    @Volatile
    private var started = false

    /** True once [renderer] draws with the bundled font. */
    val ready: Boolean
        get() = face != null

    /**
     * The bundled face when it is ready, else the client font. Every measure and every draw goes
     * through this, so wrapping, box size and text always agree.
     */
    val renderer: FontRenderer
        get() = face?.renderer ?: FontManager.FONT_RENDERER

    /** Starts the one-time load. Safe to call on every frame. */
    fun prepare() {
        if (started) {
            return
        }

        started = true
        Thread(::load, "WSSFL lyrics font").apply { isDaemon = true }.start()
    }

    private fun load() {
        val loaded = runCatching {
            val stream = LyricsFont::class.java.getResourceAsStream(RESOURCE)
                ?: error("Missing resource $RESOURCE")

            runBlocking { FontManager.queueFontFromStream(stream) }

            FontManager.fontFace(FAMILY) ?: error("Font $FAMILY was not registered")
        }.getOrElse { throwable ->
            logger.warn("Could not load the lyrics font, the client font is used instead.", throwable)
            return
        }

        Minecraft.getInstance().execute { activate(loaded) }
    }

    /**
     * Must run on the client thread: the glyph pages are OpenGL resources.
     */
    private fun activate(loaded: FontFace) {
        if (!isRegistered(loaded)) {
            rebuildGlyphManager()
        }

        face = loaded
    }

    /**
     * The glyph manager only knows the faces it was built with. A font queued later is missing from
     * that set and would throw on its first glyph, so ask it for one cheap glyph once.
     */
    private fun isRegistered(font: FontFace): Boolean =
        runCatching { FontManager.glyphManager.requestGlyph(font, 0, 'A'.code) }.isSuccess

    /**
     * Rebuilds the glyph pages the same way the client does after a theme change, so the bundled
     * face becomes a normal face. It is internal to the client, hence the lookup by name.
     */
    private fun rebuildGlyphManager() {
        val rebuild = FontManager::class.java.methods
            .firstOrNull { it.name.startsWith("createGlyphManager") && it.parameterCount == 0 }

        if (rebuild == null) {
            logger.warn("This client has no way to rebuild the glyph manager.")
            return
        }

        runCatching { rebuild.invoke(FontManager) }.onFailure { throwable ->
            logger.warn("Rebuilding the glyph manager failed.", throwable)
        }
    }

}
