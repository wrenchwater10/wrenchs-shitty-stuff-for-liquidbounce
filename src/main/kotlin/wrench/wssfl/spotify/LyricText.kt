package wrench.wssfl.spotify

/**
 * Makes lyric text drawable with the font that draws it.
 *
 * LRCLIB uses musical note symbols for instrumental breaks. The font the client draws HUD text with
 * has no glyph for them and shows `?` instead, so they are replaced with a tilde, which the font has
 * and which reads as a break in the line.
 *
 * The add-on usually draws with its own font, which has `♪` but not the other note symbols, so
 * [sanitize] can keep the note it can draw and only replace the rest.
 */
object LyricText {

    /** Symbols with no glyph in the client font, all replaced with [STAND_IN]. */
    private const val UNSHOWN = "\u2669\u266A\u266B\u266C\u266D\u266E\u266F"

    /** The one note the bundled lyrics font has a glyph for. */
    private const val DRAWN_NOTE = '\u266A'

    private const val STAND_IN = '~'

    fun sanitize(text: String, keepDrawnNote: Boolean = false): String {
        if (text.none { it in UNSHOWN }) {
            return text
        }

        val builder = StringBuilder(text.length)

        for (character in text) {
            val replacement = when {
                keepDrawnNote && character == DRAWN_NOTE -> character
                character in UNSHOWN -> STAND_IN
                else -> character
            }

            builder.append(replacement)
        }

        return builder.toString()
    }

}
