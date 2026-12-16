package wrench.wssfl.hud

import net.ccbluex.liquidbounce.config.types.list.Tagged
import net.ccbluex.liquidbounce.event.events.OverlayRenderEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.integration.theme.component.components.NativeHudComponent
import net.ccbluex.liquidbounce.render.drawRoundedRect
import net.ccbluex.liquidbounce.render.engine.type.Color4b
import net.ccbluex.liquidbounce.render.withScissor
import net.ccbluex.liquidbounce.utils.render.Alignment
import net.minecraft.network.chat.Component
import wrench.wssfl.modules.ModuleSpotifyLyrics
import wrench.wssfl.spotify.LyricText
import wrench.wssfl.spotify.LyricsResult
import wrench.wssfl.spotify.LyricsService
import wrench.wssfl.spotify.SpotifyStrings
import kotlin.math.abs
import kotlin.math.max

/**
 * The HUD element of the Spotify lyrics.
 *
 * Layout: the first and the last line are shown alone, in between the previous line is dimmed above
 * and the next line dimmed below. Lines longer than Max width wrap over several rows, and every row
 * counts as a line of the box. Size changes are eased, and the box is always exactly as high as the
 * rows it draws.
 *
 * It only reads an immutable snapshot - no IO, no HTTP and no sleeping happens here.
 */
class LyricsComponent : NativeHudComponent(
    NAME,
    enabled = true,
    alignment = Alignment(Alignment.ScreenAxisX.CENTER, 0, Alignment.ScreenAxisY.BOTTOM, 60),
    description = SpotifyStrings.HUD_DESCRIPTION,
) {

    enum class LineLayout(override val tag: String) : Tagged {
        SINGLE("1"),
        TRIPLE("3"),
    }

    private enum class Role {
        PREVIOUS,
        CURRENT,
        NEXT,
    }

    private data class Line(val text: String, val role: Role)

    private data class Row(val text: String, val role: Role, val width: Float)

    private data class View(
        val lines: List<Line>,
        val progress: Double,
        val lineDuration: Double,
        val paused: Boolean,
    )

    private val lines by enumChoice("Lines", LineLayout.SINGLE)
    private val textColor by color("TextColor", Color4b(255, 255, 255))
    private val accentColor by color("AccentColor", Color4b(90, 200, 255))
    private val background by color("BackgroundColor", Color4b(0, 0, 0, 120))
    private val cornerRadius by float("CornerRadius", 4f, 0f..16f, "px")
    private val textScale by float("TextScale", 1f, 0.5f..2f)
    private val padding by float("Padding", 4f, 0f..16f, "px")
    private val maxWidth by int("MaxWidth", 220, 80..800, "px")
    private val karaoke by boolean("Karaoke", true)
    private val showWhenPaused by boolean("ShowWhenPaused", true)
    private val showStatus by boolean("ShowStatus", true)

    private var animatedSlots = 1f
    private var animatedWidth = 0f
    private var lastEaseNanos = 0L
    private var animationStartNanos = 0L
    private var lastLine = ""
    private var lastLineIndex = -1
    private var lastPosition = 0.0
    private var lastSongKey: String? = null
    private var lastLyrics: Any? = null

    init {
        registerComponentListen(this)
    }

    /**
     * Never narrower than the longest row it has to draw, so no row is ever clipped or shortened.
     */
    override val guiScaledWidth: Float
        get() {
            val needed = widestRow(buildRows(viewAt(System.nanoTime(), mutate = false))) + padding * 2f + WIDTH_SLACK

            return max(animatedWidth.coerceAtLeast(MIN_WIDTH), needed)
        }

    override val guiScaledHeight: Float
        get() = lineHeight() * animatedSlots + padding * 2f

    @Suppress("unused")
    private val renderHandler = handler<OverlayRenderEvent> { event ->
        if (!ModuleSpotifyLyrics.enabled) {
            return@handler
        }

        // One-time: the bundled font loads off this thread and is picked up on a later frame.
        LyricsFont.prepare()

        val now = System.nanoTime()
        val view = viewAt(now)
        val rows = buildRows(view)
        updateEasing(rows, now)

        val bounds = getGuiScaledBounds()
        event.context.drawRoundedRect(
            bounds.xMin,
            bounds.yMin,
            bounds.xMax,
            bounds.yMax,
            cornerRadius,
            fillColor = background,
        )

        val step = lineHeight()
        val startX = bounds.xMin + padding
        val animation = animationProgress(now)
        val contentBottom = bounds.yMax - padding

        // Karaoke progress runs over all rows of the current line, measured by width.
        val prefixes = FloatArray(rows.size) { -1f }
        var currentWidth = 0f
        rows.forEachIndexed { index, row ->
            if (row.role == Role.CURRENT) {
                prefixes[index] = currentWidth
                currentWidth += row.width
            }
        }

        // Rows are placed from the bottom of the box, so the last row always sits on the bottom edge
        // and a growing or shrinking box never leaves a gap. The clip hides the part of a row that the
        // eased height has not reached yet.
        event.context.withScissor(bounds.xMin, bounds.yMin, bounds.xMax, bounds.yMax) {
            var fromBottom = rows.lastIndex

            rows.forEachIndexed { index, row ->
                val roleAlpha = if (row.role == Role.CURRENT) animation else DIM_FACTOR
                val pausedAlpha = if (view.paused) PAUSED_FACTOR else 1f
                val color = textColor.fade(roleAlpha * pausedAlpha)
                val slide = if (row.role == Role.CURRENT) (1f - animation) * SLIDE_PX else 0f
                // Rows are already wrapped to Max width and the box is as wide as the widest row, so
                // the text is drawn as it is. Cutting it here would shorten a row that fits.
                val text = row.text
                val y = contentBottom - (fromBottom + 1) * step + slide

                drawLine(event, text, startX, y, color)

                if (row.role == Role.CURRENT && karaoke && view.progress > 0.0 && view.lineDuration > 0.0) {
                    drawKaraoke(event, text, startX, y, step, view, prefixes[index], currentWidth)
                }

                fromBottom--
            }
        }
    }

    private fun drawKaraoke(
        event: OverlayRenderEvent,
        text: String,
        x: Float,
        y: Float,
        step: Float,
        view: View,
        prefixWidth: Float,
        totalWidth: Float,
    ) {
        if (totalWidth <= 0f) {
            return
        }

        val scale = renderScale()
        val fraction = (view.progress / view.lineDuration).coerceIn(0.0, 1.0).toFloat()
        val filled = fraction * totalWidth - prefixWidth
        val rowWidth = LyricsFont.renderer.getStringWidth(Component.literal(text), scale)
        val clipRight = x + filled.coerceIn(0f, rowWidth)

        if (clipRight <= x) {
            return
        }

        event.context.withScissor(x, y, clipRight, y + step) {
            LyricsFont.renderer.draw(event.context, Component.literal(text), x, y, accentColor, false, scale)
        }
    }

    private fun drawLine(event: OverlayRenderEvent, text: String, x: Float, y: Float, color: Color4b) {
        if (text.isEmpty() || color.a <= 0) {
            return
        }

        LyricsFont.renderer.draw(event.context, Component.literal(text), x, y, color, false, renderScale())
    }

    /**
     * Wraps the lines of [view] into rows that fit Max width.
     */
    private fun buildRows(view: View): List<Row> {
        val scale = renderScale()
        val wrapWidth = maxWidth.toFloat().coerceAtLeast(MIN_WRAP_WIDTH)
        val rows = ArrayList<Row>(view.lines.size)

        for (line in view.lines) {
            // Keeps `♪` when the bundled font draws it. The other notes are replaced before
            // wrapping, so the wrap and the box are measured on the text that is drawn.
            val text = LyricText.sanitize(line.text, keepDrawnNote = LyricsFont.ready)

            for (part in wrap(text, wrapWidth, scale)) {
                rows.add(Row(part, line.role, measure(part, scale)))
            }
        }

        if (rows.isEmpty()) {
            rows.add(Row(SpotifyStrings.PLACEHOLDER, Role.CURRENT, 0f))
        }

        return rows
    }

    /**
     * Splits [text] into rows no wider than [width]. Very long words are split by character, and at
     * most [MAX_ROWS_PER_LINE] rows are used; the rest of a longer line is cut with "…".
     */
    private fun wrap(text: String, width: Float, scale: Float): List<String> {
        if (text.isEmpty()) {
            return emptyList()
        }
        if (measure(text, scale) <= width) {
            return listOf(text)
        }

        val words = text.trim().split(' ').filter { it.isNotEmpty() }
        val rows = ArrayList<String>()
        var line = StringBuilder()
        var consumed = 0
        var capped = false

        for (word in words) {
            val candidate = if (line.isEmpty()) word else "$line $word"

            if (measure(candidate, scale) <= width) {
                line = StringBuilder(candidate)
                consumed++
                continue
            }

            if (line.isNotEmpty()) {
                rows.add(line.toString())
                line = StringBuilder()

                if (rows.size >= MAX_ROWS_PER_LINE) {
                    capped = true
                    break
                }
            }

            var rest = word
            while (measure(rest, scale) > width && rest.length > 1) {
                var take = rest.length
                while (take > 1 && measure(rest.take(take), scale) > width) {
                    take--
                }

                rows.add(rest.take(take))
                rest = rest.substring(take)

                if (rows.size >= MAX_ROWS_PER_LINE) {
                    capped = true
                    break
                }
            }

            if (capped) {
                break
            }

            line = StringBuilder(rest)
            consumed++
        }

        if (!capped && line.isNotEmpty()) {
            rows.add(line.toString())
        }

        if (rows.isEmpty()) {
            return listOf(ellipsize(text, width))
        }

        if (consumed < words.size && !capped) {
            capped = true
        }

        if (capped) {
            rows[rows.lastIndex] = ellipsize(rows.last() + "…", width)
        }

        return rows
    }

    private fun measure(text: String, scale: Float): Float =
        LyricsFont.renderer.getStringWidth(Component.literal(text), scale)

    /**
     * Works out the lines to draw and restarts the line animation when the song or the line changes,
     * or the player seeked.
     */
    private fun viewAt(nowNanos: Long, mutate: Boolean = true): View {
        val snapshot = LyricsService.snapshot
        val track = snapshot.track

        if (track == null || (track.playing.not() && !showWhenPaused)) {
            return idleView(snapshot.status)
        }

        val lyrics = snapshot.lyrics

        if (lyrics?.timed == null || lyrics.kind != LyricsResult.Kind.SYNCED) {
            val plain = lyrics?.plainLine

            if (plain.isNullOrBlank()) {
                return idleView(if (showStatus) snapshot.status else "")
            }

            return View(listOf(Line(plain, Role.CURRENT)), 0.0, 0.0, !track.playing)
        }

        val timed = lyrics.timed
        val position = track.positionAt(nowNanos)
        val index = timed.lineAt(position)
        val lastIndex = timed.cues.size - 1
        val paused = !track.playing

        // Before the first line: show it dimmed instead of a placeholder.
        if (index < 0) {
            val upcoming = timed.cues.firstOrNull()?.text ?: return idleView("")
            return View(listOf(Line(upcoming, Role.NEXT)), 0.0, 0.0, paused)
        }

        val current = timed.textAt(index, position)

        // Inside a long instrumental break the current line is blank: show the next one dimmed.
        if (current.isEmpty()) {
            val upcoming = timed.cues.getOrNull(index + 1)?.text
                ?: timed.cues.getOrNull(index)?.text
                ?: return idleView(SpotifyStrings.LOOKING_UP_LYRICS)

            return View(listOf(Line(upcoming, Role.NEXT)), 0.0, 0.0, paused)
        }

        val seeked = abs(position - lastPosition) > SEEK_THRESHOLD_SEC
        val jumped = lastLineIndex >= 0 && abs(index - lastLineIndex) > 1
        val songChanged = lastSongKey != track.canonicalKey || lastLyrics !== timed

        if (mutate) {
            if (songChanged || jumped || seeked || current != lastLine) {
                animationStartNanos = nowNanos
            }

            lastLine = current
            lastLineIndex = index
            lastPosition = position
            lastSongKey = track.canonicalKey
            lastLyrics = timed
        }

        val cueTime = timed.cues[index].time
        val progress = position - cueTime
        val end = timed.nextTime(index, track.durationSec)
        val lineDuration = (end - cueTime).coerceIn(MIN_LINE_SECONDS, MAX_LINE_SECONDS)

        val layout = when {
            lines == LineLayout.SINGLE -> listOf(Line(current, Role.CURRENT))
            // First and last line: one line only, so the box grows and shrinks with the song.
            index == 0 || index == lastIndex -> listOf(Line(current, Role.CURRENT))
            else -> buildList {
                timed.cues.getOrNull(index - 1)?.let { add(Line(it.text, Role.PREVIOUS)) }
                add(Line(current, Role.CURRENT))
                timed.cues.getOrNull(index + 1)?.let { add(Line(it.text, Role.NEXT)) }
            }
        }

        return View(layout, progress, lineDuration, paused)
    }

    private fun idleView(status: String): View {
        val placeholder = Line(SpotifyStrings.PLACEHOLDER, Role.CURRENT)

        return if (showStatus && status.isNotEmpty()) {
            View(listOf(placeholder, Line(status, Role.NEXT)), 0.0, 0.0, false)
        } else {
            View(listOf(placeholder), 0.0, 0.0, false)
        }
    }

    private fun updateEasing(rows: List<Row>, nowNanos: Long) {
        val targetSlots = rows.size.toFloat()
        // A little slack, so a row never touches the box edge and rounding cannot clip its last glyph.
        val targetWidthValue = (widestRow(rows) + padding * 2f + WIDTH_SLACK)
            .coerceIn(MIN_WIDTH, maxWidth.toFloat() + padding * 2f + WIDTH_SLACK)

        val elapsed = if (lastEaseNanos == 0L) 0.0 else ((nowNanos - lastEaseNanos).coerceIn(0L, MAX_FRAME_NANOS)) / 1e9
        lastEaseNanos = nowNanos

        if (animatedWidth <= 0f) {
            animatedWidth = targetWidthValue
        }

        val step = (elapsed / EASE_SECONDS).coerceIn(0.0, 1.0).toFloat()

        animatedSlots += (targetSlots - animatedSlots) * step
        if (abs(targetSlots - animatedSlots) < SETTLE) {
            animatedSlots = targetSlots
        }

        // Grow at once, so a wrapped line is never cut, but shrink smoothly.
        animatedWidth = if (targetWidthValue >= animatedWidth) {
            targetWidthValue
        } else {
            animatedWidth + (targetWidthValue - animatedWidth) * step
        }

        if (abs(targetWidthValue - animatedWidth) < SETTLE_WIDTH) {
            animatedWidth = targetWidthValue
        }
    }

    private fun widestRow(rows: List<Row>): Float = rows.maxOfOrNull { it.width } ?: 0f

    private fun animationProgress(nowNanos: Long): Float {
        if (animationStartNanos == 0L) {
            return 1f
        }

        val elapsed = (nowNanos - animationStartNanos) / 1e9
        return (elapsed / ANIMATION_SECONDS).coerceIn(0.0, 1.0).toFloat()
    }

    /**
     * [textScale] is relative to Minecraft's own text size, so 1 draws text as tall as chat text.
     */
    private fun renderScale(): Float {
        val fit = LyricsFont.renderer.scaleToVanillaFont

        return if (fit.isFinite() && fit > 0f) textScale * fit else textScale * DEFAULT_VANILLA_FIT
    }

    private fun lineHeight(): Float = LyricsFont.renderer.height * renderScale() + LINE_SPACING

    private fun ellipsize(text: String, width: Float): String {
        if (text.isEmpty()) {
            return ""
        }

        val scale = renderScale()

        if (measure(text, scale) <= width) {
            return text
        }

        val ellipsis = "…"
        var end = text.length

        while (end > 0 && measure(text.take(end) + ellipsis, scale) > width) {
            end--
        }

        return if (end <= 0) ellipsis else text.take(end).trimEnd() + ellipsis
    }

    companion object {
        const val NAME = "SpotifyLyrics"
        private const val MIN_WIDTH = 60f
        private const val MIN_WRAP_WIDTH = 40f
        private const val LINE_SPACING = 1f
        private const val DIM_FACTOR = 0.45f
        private const val PAUSED_FACTOR = 0.6f
        private const val ANIMATION_SECONDS = 0.2
        private const val EASE_SECONDS = 0.18
        private const val SLIDE_PX = 2f
        private const val SEEK_THRESHOLD_SEC = 1.25
        private const val MIN_LINE_SECONDS = 0.2
        private const val MAX_LINE_SECONDS = 18.0
        private const val MAX_FRAME_NANOS = 100_000_000L
        private const val MAX_ROWS_PER_LINE = 3
        private const val SETTLE = 0.01f
        private const val SETTLE_WIDTH = 0.25f
        private const val WIDTH_SLACK = 2f
        private const val DEFAULT_VANILLA_FIT = 0.5f
    }

}
