package wrench.wssfl.chat

import net.ccbluex.liquidbounce.render.AbstractFontRenderer.DrawParameters
import net.ccbluex.liquidbounce.render.engine.font.HorizontalAnchor
import net.ccbluex.liquidbounce.render.engine.font.VerticalAnchor
import net.ccbluex.liquidbounce.render.engine.type.Color4b
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.Style
import net.minecraft.network.chat.TextColor
import net.minecraft.util.FormattedCharSequence
import wrench.wssfl.hud.LyricsFont
import kotlin.math.roundToInt

/**
 * The chat font: the add-on's own Inter Medium, the same face the lyrics draw with.
 *
 * [LyricsFont] loads it once, off the render thread, and falls back to the client font until it is
 * ready, so every measure and every draw stays on the same face.
 */
object ChatText {

    private const val DEFAULT_VANILLA_FIT = 0.5f
    private const val LINE_SPACING = 1f

    /** Starts the one-time font load. Safe to call every frame. */
    fun prepare() {
        LyricsFont.prepare()
    }

    /** True once the bundled Inter is drawn instead of the client font. */
    val ready: Boolean
        get() = LyricsFont.ready

    /**
     * Text size relative to Minecraft's own text, so 1 draws text as tall as chat text.
     */
    fun scale(): Float {
        val fit = LyricsFont.renderer.scaleToVanillaFont

        return if (fit.isFinite() && fit > 0f) fit else DEFAULT_VANILLA_FIT
    }

    fun lineHeight(): Float = LyricsFont.renderer.height * scale() + LINE_SPACING

    fun width(text: String): Float = LyricsFont.renderer.getStringWidth(Component.literal(text), scale())

    /**
     * Draws [sequence] on [graphics], every character with the opacity of [color].
     *
     * The font draws a character that carries a colour of its own in that colour, whatever colour it
     * is given. Chat from a server is mostly coloured, so such a line would stay bright while the box
     * fades away. Every stretch of one style is drawn on its own instead, in its own colour at the
     * opacity of [color], so a whole line fades together.
     */
    fun draw(
        graphics: GuiGraphicsExtractor,
        sequence: FormattedCharSequence,
        x: Float,
        y: Float,
        color: Color4b,
        grow: Float = 1f,
    ) {
        var penX = x
        var style: Style? = null
        val text = StringBuilder()

        sequence.accept { _, charStyle, codePoint ->
            val running = style

            if (running != null && charStyle != running) {
                val run = text.toString()
                penX += drawRun(graphics, run, running, penX, y, color, grow)
                text.setLength(0)
            }

            style = charStyle
            text.appendCodePoint(codePoint)
            true
        }

        val last = style

        if (last != null && text.isNotEmpty()) {
            drawRun(graphics, text.toString(), last, penX, y, color, grow)
        }
    }

    /**
     * Draws one stretch of one style, without its own colour, so [color] gives it the opacity.
     *
     * Returns its width in GUI pixels, which is not the width the font reports from a draw: that one
     * is in font pixels, before the scale, and would push every later stretch too far to the right.
     */
    private fun drawRun(
        graphics: GuiGraphicsExtractor,
        text: String,
        style: Style,
        x: Float,
        y: Float,
        color: Color4b,
        grow: Float,
    ): Float {
        // The colour of the text itself, redrawn at the opacity the caller asked for.
        val own = style.color?.value
        val runColor = if (own == null) color else Color4b((color.a shl 24) or (own and 0xFFFFFF))
        val plain = Component.literal(text).setStyle(style.withColor(null as TextColor?))

        drawPlain(graphics, plain.visualOrderText, x, y, runColor, grow)

        return LyricsFont.renderer.getStringWidth(plain, scale() * grow)
    }

    private fun drawPlain(
        graphics: GuiGraphicsExtractor,
        sequence: FormattedCharSequence,
        x: Float,
        y: Float,
        color: Color4b,
        grow: Float,
    ): Float {
        val parameters = DrawParameters.apply {
            this.x = x
            this.y = y
            this.color = color
            this.scale = scale() * grow
            this.shadow = false
            this.horizontalAnchor = HorizontalAnchor.START
            this.verticalAnchor = VerticalAnchor.TOP
        }

        // The renderer takes the graphics as a context parameter.
        return with(graphics) {
            LyricsFont.renderer.draw(sequence, parameters)
        }
    }

    /**
     * Draws [text] at [grow] times its normal size, for a row that grows a little under the mouse.
     * The row keeps its place: the caller moves the baseline up by half the growth.
     */
    fun draw(
        graphics: GuiGraphicsExtractor,
        text: String,
        x: Float,
        y: Float,
        color: Color4b,
        grow: Float = 1f,
    ) {
        if (text.isEmpty()) {
            return
        }

        draw(graphics, Component.literal(text).visualOrderText, x, y, color, grow)
    }

    /** The plain characters of [sequence], with the colours and the other styles dropped. */
    fun plainText(sequence: FormattedCharSequence): String {
        val builder = StringBuilder()

        sequence.accept { _, _, codePoint ->
            builder.appendCodePoint(codePoint)
            true
        }

        return builder.toString()
    }

    /** White at [alpha], for plain and fading text. */
    fun color(alpha: Float): Color4b = Color4b.WHITE.fade(alpha)

    /** [base] at [alpha] of its own opacity. */
    fun color(alpha: Float, base: Color4b): Color4b = base.fade(alpha)

    /** The packed colour of [base] at [alpha], for plain fills. */
    fun argb(base: Color4b, alpha: Float): Int {
        val a = (base.a * alpha.coerceIn(0f, 1f)).roundToInt().coerceIn(0, 255)

        return (a shl 24) or ((base.r and 0xFF) shl 16) or ((base.g and 0xFF) shl 8) or (base.b and 0xFF)
    }

}
