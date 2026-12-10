package wrench.wssfl.hud

import com.mojang.blaze3d.platform.NativeImage
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.renderpearl.api.textures.FilterMode
import com.mojang.renderpearl.api.textures.GpuSampler
import net.ccbluex.liquidbounce.event.events.OverlayRenderEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.integration.theme.component.components.NativeHudComponent
import net.ccbluex.liquidbounce.render.FontManager
import net.ccbluex.liquidbounce.render.drawRoundedRect
import net.ccbluex.liquidbounce.render.drawTexQuad
import net.ccbluex.liquidbounce.render.engine.font.HorizontalAnchor
import net.ccbluex.liquidbounce.render.engine.font.VerticalAnchor
import net.ccbluex.liquidbounce.render.engine.type.Color4b
import net.ccbluex.liquidbounce.render.withScissor
import net.ccbluex.liquidbounce.utils.render.Alignment
import net.minecraft.client.gui.render.TextureSetup
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.client.renderer.texture.DynamicTexture
import net.minecraft.network.chat.Component
import wrench.wssfl.modules.ModuleNowPlaying
import wrench.wssfl.spotify.LyricsService
import wrench.wssfl.spotify.NowPlayingStrings
import wrench.wssfl.spotify.Track
import java.util.function.Supplier
import kotlin.math.max

/**
 * The Now Playing card: album cover, title, artist, live time and a scrubber bar, in a vertical card.
 *
 * It reads an immutable snapshot of the shared worker only - no IO, no HTTP and no sleeping happens on
 * the render thread. Covers are decoded once per song into a texture and kept in a small cache that
 * closes the texture it drops.
 */
class NowPlayingComponent : NativeHudComponent(
    NAME,
    enabled = true,
    alignment = Alignment(Alignment.ScreenAxisX.LEFT, 6, Alignment.ScreenAxisY.TOP, 6),
    description = NowPlayingStrings.HUD_DESCRIPTION,
) {

    private data class View(
        val title: String,
        val artist: String,
        val artKey: String,
        val art: ByteArray?,
        val elapsed: Double,
        val total: Double,
        val showTime: Boolean,
    )

    private val cardWidth by int("CardWidth", 120, 60..400, "px")
    private val textColor by color("TextColor", Color4b(255, 255, 255))
    private val secondaryColor by color("SecondaryColor", Color4b(170, 170, 170))
    private val accentColor by color("AccentColor", Color4b(255, 255, 255))
    private val background by color("BackgroundColor", Color4b(0, 0, 0, 140))
    private val cornerRadius by float("CornerRadius", 6f, 0f..24f, "px")
    private val padding by float("Padding", 5f, 0f..24f, "px")
    private val textScale by float("TextScale", 1f, 0.5f..2f)
    private val showAlbumArt by boolean("ShowAlbumArt", true)
    private val showProgress by boolean("ShowProgress", true)
    private val showWhenPaused by boolean("ShowWhenPaused", true)
    private val showStatus by boolean("ShowStatus", true)

    private val artTextures = object : LinkedHashMap<String, DynamicTexture>(ART_CACHE_SIZE, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, DynamicTexture>?): Boolean {
            if (size <= ART_CACHE_SIZE) {
                return false
            }

            eldest?.value?.let { runCatching { it.close() } }
            return true
        }
    }

    private val failedArt = HashSet<String>()
    private var textureCounter = 0

    init {
        registerComponentListen(this)
    }

    override val guiScaledWidth: Float
        get() = cardWidth.toFloat()

    override val guiScaledHeight: Float
        get() = cardHeight()

    @Suppress("unused")
    private val renderHandler = handler<OverlayRenderEvent> { event ->
        if (!ModuleNowPlaying.enabled) {
            return@handler
        }

        val snapshot = LyricsService.snapshot
        val track = snapshot.track

        when {
            track == null -> if (showStatus) {
                drawCard(event, idleView(snapshot.media))
            }

            !track.playing && !showWhenPaused -> Unit
            else -> drawCard(event, playingView(track, System.nanoTime(), snapshot.art))
        }
    }

    private fun playingView(track: Track, nowNanos: Long, art: ByteArray?): View = View(
        title = track.title,
        artist = track.artist,
        artKey = track.canonicalKey,
        art = art,
        elapsed = track.positionAt(nowNanos),
        total = track.durationSec,
        showTime = true,
    )

    private fun idleView(status: String): View = View(
        title = NowPlayingStrings.PLACEHOLDER_TITLE,
        artist = status.ifBlank { NowPlayingStrings.NO_TRACK },
        artKey = "",
        art = null,
        elapsed = 0.0,
        total = 0.0,
        showTime = false,
    )

    private fun drawCard(event: OverlayRenderEvent, view: View) {
        val bounds = getGuiScaledBounds()
        val inner = innerWidth()
        val left = bounds.xMin + padding
        val right = bounds.xMax - padding

        event.context.drawRoundedRect(
            bounds.xMin,
            bounds.yMin,
            bounds.xMax,
            bounds.yMax,
            cornerRadius,
            fillColor = background,
        )

        event.context.withScissor(bounds.xMin, bounds.yMin, bounds.xMax, bounds.yMax) {
            var y = bounds.yMin + padding

            if (showAlbumArt) {
                drawCover(event, view, left, y, inner)
                y += inner + GAP
            }

            val titleScale = titleScale()
            val artistScale = artistScale()
            val timeScale = timeScale()

            drawCentered(event, ellipsize(view.title, inner, titleScale), left, right, y, titleScale, textColor)
            y += lineHeight(titleScale)

            drawCentered(event, ellipsize(view.artist, inner, artistScale), left, right, y, artistScale, secondaryColor)
            y += lineHeight(artistScale)

            if (view.showTime) {
                drawTimestamp(event, view, left, right, y, timeScale)
            }
            y += lineHeight(timeScale)

            if (showProgress) {
                // Drawn while idle too, an empty bar, so the card never shows a gap where it belongs.
                drawProgress(event, view, left, right, y + BAR_GAP + KNOB_DIAMETER / 2f)
            }
        }
    }

    /**
     * Draws the cover, or a plain square of the same size while there is no cover, so the card never
     * changes its layout.
     */
    private fun drawCover(event: OverlayRenderEvent, view: View, left: Float, top: Float, size: Float) {
        val texture = view.art?.let { textureFor(view.artKey, it) }

        if (texture == null) {
            event.context.drawRoundedRect(
                left,
                top,
                left + size,
                top + size,
                COVER_RADIUS,
                fillColor = secondaryColor.fade(PLACEHOLDER_ALPHA),
            )
            return
        }

        val setup = TextureSetup.singleTexture(texture.textureView, sampler())
        event.context.drawTexQuad(
            setup,
            left,
            top,
            left + size,
            top + size,
            0f,
            0f,
            1f,
            1f,
            -1,
            RenderPipelines.GUI_TEXTURED,
        )
    }

    private fun drawCentered(
        event: OverlayRenderEvent,
        text: String,
        left: Float,
        right: Float,
        y: Float,
        scale: Float,
        color: Color4b,
    ) {
        if (text.isEmpty() || color.a <= 0) {
            return
        }

        FontManager.FONT_RENDERER.draw(
            event.context,
            Component.literal(text),
            (left + right) / 2f,
            y,
            color,
            false,
            scale,
            HorizontalAnchor.CENTER,
            VerticalAnchor.TOP,
        )
    }

    /**
     * "2:11 /" in the bright colour, then the total in the muted one, both centred as one group.
     */
    private fun drawTimestamp(
        event: OverlayRenderEvent,
        view: View,
        left: Float,
        right: Float,
        y: Float,
        scale: Float,
    ) {
        val elapsed = NowPlayingStrings.time(view.elapsed)
        val known = view.total.isFinite() && view.total > 0.0
        val primary = if (known) "$elapsed /" else elapsed
        val secondary = if (known) " ${NowPlayingStrings.time(view.total)}" else ""

        val primaryWidth = measure(primary, scale)
        val totalWidth = primaryWidth + measure(secondary, scale)
        val startX = (left + right) / 2f - totalWidth / 2f

        drawText(event, primary, startX, y, scale, textColor)

        if (secondary.isNotEmpty()) {
            drawText(event, secondary, startX + primaryWidth, y, scale, secondaryColor)
        }
    }

    private fun drawText(event: OverlayRenderEvent, text: String, x: Float, y: Float, scale: Float, color: Color4b) {
        if (text.isEmpty() || color.a <= 0) {
            return
        }

        FontManager.FONT_RENDERER.draw(
            event.context,
            Component.literal(text),
            x,
            y,
            color,
            false,
            scale,
            HorizontalAnchor.START,
            VerticalAnchor.TOP,
        )
    }

    private fun drawProgress(event: OverlayRenderEvent, view: View, left: Float, right: Float, centerY: Float) {
        val top = centerY - BAR_HEIGHT / 2f
        val bottom = centerY + BAR_HEIGHT / 2f
        val radius = BAR_HEIGHT / 2f
        val ratio = progressOf(view)

        event.context.drawRoundedRect(left, top, right, bottom, radius, fillColor = secondaryColor.fade(TRACK_ALPHA))

        val filledRight = left + (right - left) * ratio
        if (ratio > 0f) {
            event.context.drawRoundedRect(left, top, filledRight, bottom, radius, fillColor = accentColor)
        }

        val knobX = filledRight.coerceIn(left, right)
        event.context.drawRoundedRect(
            knobX - KNOB_DIAMETER / 2f,
            centerY - KNOB_DIAMETER / 2f,
            knobX + KNOB_DIAMETER / 2f,
            centerY + KNOB_DIAMETER / 2f,
            KNOB_DIAMETER / 2f,
            fillColor = accentColor,
        )
    }

    /**
     * 0..1, and 0 when the duration is unknown, so a bad reading never draws a broken bar.
     */
    private fun progressOf(view: View): Float {
        if (!view.total.isFinite() || view.total <= 0.0) {
            return 0f
        }

        val ratio = view.elapsed / view.total

        return if (ratio.isFinite()) ratio.coerceIn(0.0, 1.0).toFloat() else 0f
    }

    private fun textureFor(key: String, bytes: ByteArray): DynamicTexture? {
        artTextures[key]?.let { return it }

        if (key.isEmpty() || failedArt.contains(key)) {
            return null
        }

        val texture = try {
            DynamicTexture(Supplier { "wssfl-nowplaying-${textureCounter++}" }, NativeImage.read(bytes))
        } catch (error: Throwable) {
            if (failedArt.size >= MAX_FAILED_ART) {
                failedArt.clear()
            }
            failedArt.add(key)
            return null
        }

        artTextures[key] = texture
        return texture
    }

    private fun sampler(): GpuSampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR)

    private fun cardHeight(): Float {
        var height = padding * 2f

        if (showAlbumArt) {
            height += innerWidth() + GAP
        }

        height += lineHeight(titleScale()) + lineHeight(artistScale()) + lineHeight(timeScale())

        if (showProgress) {
            height += BAR_GAP + max(BAR_HEIGHT, KNOB_DIAMETER)
        }

        return height
    }

    private fun innerWidth(): Float = (cardWidth.toFloat() - padding * 2f).coerceAtLeast(MIN_INNER)

    /**
     * [textScale] is relative to Minecraft's own text size, so 1 draws text as tall as chat text.
     */
    private fun renderScale(): Float {
        val fit = FontManager.FONT_RENDERER.scaleToVanillaFont

        return if (fit.isFinite() && fit > 0f) textScale * fit else textScale * DEFAULT_VANILLA_FIT
    }

    private fun titleScale(): Float = renderScale() * TITLE_FACTOR

    private fun artistScale(): Float = renderScale() * ARTIST_FACTOR

    private fun timeScale(): Float = renderScale() * TIME_FACTOR

    private fun lineHeight(scale: Float): Float = FontManager.FONT_RENDERER.height * scale + LINE_SPACING

    private fun measure(text: String, scale: Float): Float =
        FontManager.FONT_RENDERER.getStringWidth(Component.literal(text), scale)

    private fun ellipsize(text: String, width: Float, scale: Float): String {
        if (text.isEmpty() || measure(text, scale) <= width) {
            return text
        }

        var end = text.length
        while (end > 0 && measure(text.take(end) + ELLIPSIS, scale) > width) {
            end--
        }

        return if (end <= 0) ELLIPSIS else text.take(end).trimEnd() + ELLIPSIS
    }

    companion object {
        const val NAME = "NowPlaying"

        private const val ELLIPSIS = "…"
        private const val MIN_INNER = 24f
        private const val GAP = 4f
        private const val LINE_SPACING = 1f
        private const val BAR_GAP = 4f
        private const val BAR_HEIGHT = 2.5f
        private const val KNOB_DIAMETER = 5f
        private const val COVER_RADIUS = 3f
        private const val TITLE_FACTOR = 1.1f
        private const val ARTIST_FACTOR = 0.95f
        private const val TIME_FACTOR = 1.05f
        private const val TRACK_ALPHA = 0.35f
        private const val PLACEHOLDER_ALPHA = 0.25f
        private const val DEFAULT_VANILLA_FIT = 0.5f
        private const val ART_CACHE_SIZE = 8
        private const val MAX_FAILED_ART = 32
    }

}
