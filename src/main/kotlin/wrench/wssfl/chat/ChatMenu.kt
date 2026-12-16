package wrench.wssfl.chat

import net.ccbluex.liquidbounce.render.drawRoundedRect
import net.ccbluex.liquidbounce.render.engine.type.Color4b
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import wrench.wssfl.modules.ModuleWrenchChat
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * The small menu that opens where the chat was right clicked.
 *
 * It sits next to the mouse, grows open with the same ease as the chat input line, and offers the
 * actions for the clicked message: copy that message, spectate the player who wrote it, whisper that
 * player, or friend that player on the client.
 */
class ChatMenu {

    private data class Entry(val label: String, val run: () -> Unit)

    private data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float)

    private var entries: List<Entry> = emptyList()
    private var anchorX = 0f
    private var anchorY = 0f

    /** 0 when the menu is fully shut, 1 when it is fully open. */
    private var progress = 0f
    private var target = 0f
    private var lastNanos = 0L

    /** True while the menu is drawn, open or still easing shut. */
    val visible: Boolean get() = progress > 0.01f

    /** The entry the mouse is on, so the hover sound plays once for each new entry. */
    private var hoveredEntry = -1

    /** How far the open ease is, so the row it points at can fade with it. */
    val fade: Float get() = progress

    /**
     * Opens the menu at the mouse, for [message] wrote by [player].
     *
     * [spectate], [whisper] and [friend] get the player name when their entry is clicked.
     */
    fun openAt(
        x: Float,
        y: Float,
        player: String?,
        message: String,
        spectate: (String) -> Unit,
        whisper: (String) -> Unit,
        friend: (String) -> Unit,
    ) {
        val entries = ArrayList<Entry>(4)

        entries.add(Entry("Copy message") {
            Minecraft.getInstance().keyboardHandler.setClipboard(message)
        })

        if (player != null) {
            entries.add(Entry("Spectate $player") { spectate(player) })
            entries.add(Entry("Whisper $player") { whisper(player) })
            entries.add(Entry("Friend $player") { friend(player) })
        }

        this.entries = entries
        anchorX = x
        anchorY = y
        target = 1f
        // A new menu starts shut, so it eases open like the chat does.
        progress = 0f
        lastNanos = 0L
    }

    /** Eases the menu shut. */
    fun close() {
        target = 0f
    }

    /** Drops the menu at once, for when the chat closes. */
    fun reset() {
        target = 0f
        progress = 0f
        lastNanos = 0L
        hoveredEntry = -1
        entries = emptyList()
    }

    /** Moves the open ease one frame forward. */
    fun advance() {
        val now = System.nanoTime()
        val elapsed = if (lastNanos == 0L) 0f else (now - lastNanos).coerceIn(0L, MAX_FRAME_NANOS) / 1e9f
        lastNanos = now

        if (progress == target) {
            return
        }

        val blend = 1f - exp(-elapsed / EASE_SECONDS)
        val next = progress + (target - progress) * blend
        progress = if (abs(target - next) < SETTLE) target else next.coerceIn(0f, 1f)
    }

    /** Draws the menu, with the row under the mouse lit up. */
    fun draw(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        if (!visible || entries.isEmpty()) {
            return
        }

        val component = ModuleWrenchChat.box ?: return
        val box = box() ?: return
        val padding = component.chatPadding
        val rowHeight = ChatText.lineHeight()
        val alpha = progress
        val revealed = (box.bottom - box.top) * smoothstep(progress)

        if (revealed < 1f) {
            return
        }

        // Solid black, whatever the chat background setting is, so the rows stay easy to read.
        graphics.drawRoundedRect(
            box.left,
            box.top,
            box.right,
            box.top + revealed,
            component.chatRadius,
            fillColor = MENU_BACKGROUND.fade(alpha),
        )

        val hovered = indexAt(box, mouseX.toFloat(), mouseY.toFloat())

        // The same sound the `/` list plays, once for every new entry under the mouse.
        if (hovered != hoveredEntry) {
            hoveredEntry = hovered

            if (hovered >= 0) {
                HoverSound.play()
            }
        }

        graphics.enableScissor(
            box.left.roundToInt(),
            box.top.roundToInt(),
            box.right.roundToInt(),
            (box.top + revealed).roundToInt(),
        )

        if (hovered >= 0) {
            val rowTop = box.top + padding + hovered * rowHeight

            // A rounded lit row, the same way the box itself is rounded.
            graphics.drawRoundedRect(
                box.left + HOVER_INSET,
                rowTop,
                box.right - HOVER_INSET,
                rowTop + rowHeight,
                HOVER_RADIUS,
                fillColor = Color4b.WHITE.fade(HOVER_ALPHA * alpha),
            )
        }

        entries.forEachIndexed { index, entry ->
            ChatText.draw(
                graphics,
                entry.label,
                box.left + padding,
                box.top + padding + index * rowHeight,
                component.chatTextColor.fade(alpha),
            )
        }

        graphics.disableScissor()
    }

    /**
     * Runs the entry under the mouse. Returns true when the click landed on the menu, so a click on
     * the menu never reaches the chat behind it.
     */
    fun click(mouseX: Float, mouseY: Float): Boolean {
        if (progress <= 0.5f) {
            return false
        }

        val box = box() ?: return false

        if (mouseX < box.left || mouseX > box.right || mouseY < box.top || mouseY > box.bottom) {
            return false
        }

        val index = indexAt(box, mouseX, mouseY)

        if (index >= 0) {
            entries.getOrNull(index)?.run?.invoke()
        }

        close()

        return true
    }

    private fun indexAt(box: Box, mouseX: Float, mouseY: Float): Int {
        if (entries.isEmpty() || mouseX < box.left || mouseX > box.right || mouseY < box.top || mouseY > box.bottom) {
            return -1
        }

        val padding = ModuleWrenchChat.box?.chatPadding ?: 4f
        val index = ((mouseY - box.top - padding) / ChatText.lineHeight()).toInt()

        return index.coerceIn(0, entries.size - 1)
    }

    /** Where the menu sits: next to the mouse, and kept inside the window. */
    private fun box(): Box? {
        val component = ModuleWrenchChat.box ?: return null
        val padding = component.chatPadding
        val width = entries.maxOfOrNull { ChatText.width(it.label) }?.plus(padding * 2f) ?: return null
        val height = padding * 2f + ChatText.lineHeight() * entries.size
        val window = Minecraft.getInstance().window
        val screenWidth = window.guiScaledWidth.toFloat()
        val screenHeight = window.guiScaledHeight.toFloat()

        var left = anchorX + GAP
        var top = anchorY + GAP

        // No room on the right or below: open to the other side instead.
        if (left + width > screenWidth - GAP) {
            left = anchorX - width - GAP
        }
        if (top + height > screenHeight - GAP) {
            top = anchorY - height - GAP
        }

        left = left.coerceIn(GAP, max(GAP, screenWidth - width - GAP))
        top = top.coerceIn(GAP, max(GAP, screenHeight - height - GAP))

        return Box(left, top, left + width, top + height)
    }

    private fun smoothstep(value: Float): Float {
        val clamped = value.coerceIn(0f, 1f)

        return clamped * clamped * (3f - 2f * clamped)
    }

    private companion object {
        val MENU_BACKGROUND = Color4b(0, 0, 0, 255)

        const val GAP = 2f
        const val HOVER_ALPHA = 0.12f
        const val HOVER_INSET = 2f
        const val HOVER_RADIUS = 3f
        const val EASE_SECONDS = 0.08f
        const val SETTLE = 0.01f
        const val MAX_FRAME_NANOS = 100_000_000L
    }

}
