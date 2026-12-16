package wrench.wssfl.chat

import net.ccbluex.liquidbounce.injection.mixins.minecraft.gui.MixinChatComponentAccessor
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.components.ChatComponent
import net.minecraft.client.multiplayer.chat.GuiMessage
import net.minecraft.util.FormattedCharSequence
import kotlin.math.min

/**
 * The one place that reads the chat history.
 *
 * The client keeps every message in its own chat component, including the lines LiquidBounce prints
 * itself, so the add-on reads that list instead of copying messages into a second list. The vanilla
 * box is only hidden from drawing, the component still collects everything.
 */
object WrenchChat {

    /**
     * True while the module owns the chat. The mixin reads this to keep the vanilla box off the screen.
     */
    @Volatile
    private var hiding = false

    @JvmStatic
    fun hidesVanillaChat(): Boolean = hiding

    fun setHiding(value: Boolean) {
        hiding = value
    }

    /**
     * The width the client wraps chat lines at, so the box is wide enough for them.
     */
    fun wrapWidth(): Float {
        val minecraft = Minecraft.getInstance()

        return ChatComponent.getWidth(minecraft.options.chatWidth().get()).toFloat()
    }

    /** Every line the client still has, oldest first. */
    fun allLines(): List<GuiMessage.Line> {
        val chat = Minecraft.getInstance().gui.hud.chat
        val accessor = chat as? MixinChatComponentAccessor ?: return emptyList()

        // Newest row is index 0 in the client's list.
        val trimmed = accessor.trimmedMessages
        val count = trimmed.size

        if (count <= 0) {
            return emptyList()
        }

        val rows = ArrayList<GuiMessage.Line>(count)
        for (index in count - 1 downTo 0) {
            val line = trimmed[index]

            // A message that ends with a line break leaves an empty line behind. It is only a gap
            // in the box, so it is dropped here and the height and the text stay in step.
            if (line.endOfEntry() && isBlank(line.content())) {
                continue
            }

            rows.add(line)
        }

        return rows
    }

    /** True when [sequence] is only spaces, tabs or line breaks. */
    private fun isBlank(sequence: FormattedCharSequence): Boolean {
        var blank = true

        sequence.accept { _, _, codePoint ->
            if (Character.isWhitespace(codePoint)) {
                true
            } else {
                blank = false
                false
            }
        }

        return blank
    }

    /** How many chat lines the box shows. */
    fun lineCount(): Int = allLines().size

    /**
     * The [visible] lines the box shows, oldest first, [scroll] lines up from the newest chat.
     * Scrolling further than the history reaches stops at the oldest line.
     */
    fun window(visible: Int, scroll: Int): List<GuiMessage.Line> {
        if (visible <= 0) {
            return emptyList()
        }

        val all = allLines()
        val total = all.size
        val count = min(visible, total)

        if (count <= 0) {
            return emptyList()
        }

        val offset = scroll.coerceIn(0, total - count)
        val end = total - offset
        val start = end - count

        return all.subList(start, end)
    }

    /**
     * The [visible] rows the box shows as plain lines of text, for `.copy chat`.
     */
    fun visibleText(visible: Int, scroll: Int = 0): String {
        val builder = StringBuilder()

        for (row in window(visible, scroll)) {
            if (builder.isNotEmpty()) {
                builder.append('\n')
            }

            builder.append(ChatText.plainText(row.content()))
        }

        return builder.toString()
    }

}
