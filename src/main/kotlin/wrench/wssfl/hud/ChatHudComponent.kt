package wrench.wssfl.hud

import net.ccbluex.liquidbounce.event.events.OverlayRenderEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.features.module.modules.render.ModuleHud
import net.ccbluex.liquidbounce.integration.theme.component.components.NativeHudComponent
import net.ccbluex.liquidbounce.render.engine.type.Color4b
import net.ccbluex.liquidbounce.utils.render.Alignment
import net.minecraft.client.Minecraft
import wrench.wssfl.chat.ChatBox
import wrench.wssfl.chat.ChatStrings
import wrench.wssfl.chat.ChatText
import wrench.wssfl.chat.WrenchChatScreen
import wrench.wssfl.modules.ModuleWrenchChat
import kotlin.math.min

/**
 * The chat box of the WrenchChat module, in the top left corner.
 *
 * It draws the same box the chat screen draws, through [ChatBox], with the same settings, the same
 * Inter Medium text and the same place. Opening the chat only grows one input line at the bottom of
 * this box; the screen draws that grown box. When the screen closes, this one takes over at the size
 * the box had and eases it shut, so there are never two different boxes on screen, and the history
 * never moves. With no chat at all, or after half a minute without a message, the box fades away.
 */
class ChatHudComponent : NativeHudComponent(
    NAME,
    enabled = false,
    alignment = Alignment(Alignment.ScreenAxisX.LEFT, 4, Alignment.ScreenAxisY.TOP, 4),
    description = ChatStrings.HUD_DESCRIPTION,
) {

    private val boxWidth by int("BoxWidth", 320, 100..800, "px")
    private val maxLines by int("MaxLines", 18, 1..30)
    private val textColor by color("TextColor", Color4b(255, 255, 255))
    private val background by color("Background", Color4b(0, 0, 0, 255))
    private val cornerRadius by float("CornerRadius", 5f, 0f..16f, "px")
    private val padding by float("Padding", 4f, 0f..12f, "px")

    /** The settings both the HUD box and the chat screen use. */
    val chatBackground: Color4b get() = background
    val chatTextColor: Color4b get() = textColor
    val chatRadius: Float get() = cornerRadius
    val chatPadding: Float get() = padding
    /**
     * The rows the box shows: [MaxLines], or the small count once the chat has been shut a while.
     * The small count can only shorten the box, so [MaxLines] is always the most rows it shows.
     */
    val chatMaxLines: Int get() = if (quiet) min(maxLines, ModuleWrenchChat.compactLineCount) else maxLines

    /**
     * True while the HUD editor is open. The box then shows the full line count and never fades, so
     * a changed setting is seen at once instead of on the next message.
     */
    val editing: Boolean get() = ModuleHud.hudEditorSelected

    /**
     * True when the chat has been shut for [QUIET_SECONDS]. New messages do not change it: the box
     * goes back to the full line count only when you open the chat again.
     */
    private val quiet: Boolean
        get() = !editing && Minecraft.getInstance().gui.screen() !is WrenchChatScreen &&
            ChatBox.quietNanos > QUIET_NANOS
    val chatBoxWidth: Int get() = boxWidth

    /** A number that changes when a box setting changes, so the change can be written to the file. */
    fun settingsSignature(): Int =
        listOf(boxWidth, maxLines, textColor, background, cornerRadius, padding).hashCode()

    init {
        registerComponentListen(this)
    }

    /** The box grows and shrinks, so its bounds follow the eased size. */
    override val guiScaledWidth: Float
        get() = ChatBox.width()

    override val guiScaledHeight: Float
        get() = ChatBox.height()

    @Suppress("unused")
    private val renderHandler = handler<OverlayRenderEvent> { event ->
        if (!ModuleWrenchChat.enabled) {
            return@handler
        }

        // The chat screen draws the same box, with the input line, so this one stays out of the way.
        if (Minecraft.getInstance().gui.screen() is WrenchChatScreen) {
            return@handler
        }

        ChatText.prepare()

        // Closed, or easing shut after the screen went away: the same single box.
        ChatBox.setOpen(false)
        ChatBox.advance()
        ChatBox.draw(event.context, focused = false, delta = event.tickDelta)
    }

    companion object {
        const val NAME = "Chat"

        private const val FADE_TICKS = 5f

        /** How long the chat stays shut before the box shows the small line count. */
        private const val QUIET_SECONDS = 20L

        private const val QUIET_NANOS = QUIET_SECONDS * 1_000_000_000L

        /**
         * 0 right after a line arrives, 1 once it is fully there, eased so the rise is smooth.
         */
        fun fadeOf(ageTicks: Float): Float {
            val linear = (ageTicks / FADE_TICKS).coerceIn(0f, 1f)

            return linear * linear * (3f - 2f * linear)
        }
    }

}
