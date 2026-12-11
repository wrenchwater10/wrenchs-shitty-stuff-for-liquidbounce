package wrench.wssfl.spotify

/**
 * Makes lyric text drawable with the client font.
 *
 * LRCLIB uses musical note symbols for instrumental breaks. The font the client draws HUD text with
 * has no glyph for them and shows `?` instead, so they are replaced with a tilde, which the font has
 * and which reads as a break in the line.
 */
object LyricText {

    /** Symbols with no glyph in the client font, all replaced with [STAND_IN]. */
    private const val UNSHOWN = "\u2669\u266A\u266B\u266C\u266D\u266E\u266F"

    private const val STAND_IN = '~'

    fun sanitize(text: String): String {
        if (text.none { it in UNSHOWN }) {
            return text
        }

        val builder = StringBuilder(text.length)

        for (character in text) {
            builder.append(if (character in UNSHOWN) STAND_IN else character)
        }

        return builder.toString()
    }

}
