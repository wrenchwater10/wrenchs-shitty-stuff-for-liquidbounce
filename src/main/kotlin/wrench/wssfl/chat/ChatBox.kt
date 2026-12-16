package wrench.wssfl.chat

import net.ccbluex.liquidbounce.injection.mixins.minecraft.gui.MixinChatComponentAccessor
import net.ccbluex.liquidbounce.render.drawRoundedRect
import net.ccbluex.liquidbounce.render.engine.type.Color4b
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.multiplayer.chat.GuiMessage
import net.minecraft.network.chat.Style
import net.minecraft.util.FormattedCharSequence
import wrench.wssfl.hud.ChatHudComponent
import wrench.wssfl.modules.ModuleWrenchChat
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The one chat box: the history, the background, the scroll bar and the input line.
 *
 * Both the HUD and the chat screen draw this same box. Closed it is the history only; open it is the
 * same box grown by one input line at the bottom. The input line eases open and shut, and the box
 * fades away when the chat is empty or idle. A new message takes its row at once, so the history is
 * never cut at the bottom edge and no empty space is left under it.
 *
 * The box goes away when the history is empty, or when no message arrived for [HIDE_SECONDS]. It
 * fades out where it is. The row count eases too, so the small chat after a while slides in and out
 * instead of jumping.
 *
 * The screen is the only part that can take typing, so it calls [setOpen] with true while it is up
 * and false when it closes. Whoever draws the box first calls [advance] once for that frame.
 */
object ChatBox {

    /** One drawn history row, kept so a link or a message under the cursor can be found. */
    data class Row(
        val sequence: FormattedCharSequence,
        val x: Float,
        val y: Float,
        val message: GuiMessage,
    )

    /** The chat row under the mouse, for the right click menu. */
    data class Hit(
        val message: GuiMessage,
        val text: String,
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float,
    )

    /** Where the box sits and how tall it is this frame. */
    data class Layout(
        val left: Float,
        val top: Float,
        val right: Float,
        val rowHeight: Float,
        val padding: Float,
        val lines: Int,
        val totalLines: Int,
        val scroll: Float,
        val maxScroll: Int,
        val historyBottom: Float,
        val inputTop: Float,
        val height: Float,
        val expansion: Float,
        val alpha: Float,
    ) {
        val bottom: Float get() = top + height
        val textLeft: Float get() = left + padding
        val innerWidth: Float get() = max(1f, right - left - padding * 2f)
        val inputBottom: Float get() = inputTop + rowHeight

        /** True once the box has room to show the input line. */
        val showsInput: Boolean get() = expansion > 0.01f
    }

    /** 0 when the input line is shut, 1 when it is fully open. */
    @Volatile
    private var progress = 0f

    private var target = 0f
    private var lastNanos = 0L
    private var rows: List<Row> = emptyList()

    private var lastInput = ""
    private var lastCursor = 0
    private var lastHighlight = 0

    /** 0 when the box is gone, 1 when it is fully there. Only the fade changes, not the size. */
    @Volatile
    private var presence = 0f

    private var presenceTarget = 0f

    /** Where the smooth scroll is going, in rows back from the newest line. */
    private var scrollTarget = 0f

    /** Where the bar was held, from the top of the thumb, while it is dragged. */
    private var grabOffset = 0f

    /** Where the smooth scroll is now, in rows back from the newest line. */
    @Volatile
    private var scrollShown = 0f

    /** The shown scroll in whole rows, for `.copy chat`. */
    val scroll: Int get() = scrollShown.roundToInt()

    /**
     * The row at the top of the history while it is scrolled up. New chat is measured against this
     * row, so lines that arrive push the history up and not the reader down.
     */
    private var scrollAnchor: GuiMessage.Line? = null

    /** How many rows back from the newest line [scrollAnchor] was, the last time it was checked. */
    private var scrollAnchorOffset = 0

    private var lastActivity = 0L
    private var lastMessage: GuiMessage? = null
    private var lastCount = 0

    /** The rows the box shows this frame. It eases from one count to the next. */
    private var rowsEase = 0f

    private var rowsEased = false

    /** When the chat was last opened or shut. */
    @Volatile
    private var lastUseNanos = System.nanoTime()

    private var wasOpen = false

    private val component: ChatHudComponent?
        get() = ModuleWrenchChat.box

    val expansion: Float get() = smoothstep(progress)

    fun setOpen(open: Boolean) {
        // The clock for the small box starts when the chat is opened or shut, not while it stays so.
        if (open != wasOpen) {
            wasOpen = open
            lastUseNanos = System.nanoTime()
        }

        target = if (open) 1f else 0f
    }

    /** How long the chat has been shut, in nanoseconds, for the small box after a while. */
    val quietNanos: Long get() = System.nanoTime() - lastUseNanos

    /** Remembers what was typed, so the box keeps showing it while it eases shut. */
    fun rememberInput(text: String, cursor: Int, highlight: Int = cursor) {
        lastInput = text
        lastCursor = cursor.coerceIn(0, text.length)
        lastHighlight = highlight.coerceIn(0, text.length)
    }

    /** Drops the typed text, so a sent message is not drawn twice while the input line closes. */
    fun clearInput() {
        rememberInput("", 0)
    }

    /** Puts the box back to closed, for when the module is turned off. */
    fun reset() {
        progress = 0f
        target = 0f
        lastNanos = 0L
        rows = emptyList()
        lastInput = ""
        lastCursor = 0
        lastHighlight = 0
        presence = 0f
        presenceTarget = 0f
        scrollTarget = 0f
        scrollShown = 0f
        scrollAnchor = null
        scrollAnchorOffset = 0
        lastActivity = 0L
        lastMessage = null
        lastCount = 0
        rowsEase = 0f
        rowsEased = false
        wasOpen = false
        lastUseNanos = System.nanoTime()
    }

    /** Steps the history [steps] rows away from the newest line. */
    fun scrollBy(steps: Float) {
        scrollTarget = (scrollTarget + steps).coerceIn(0f, maxScroll().toFloat())
        scrollAnchor = null
    }

    /** Puts the history back on the newest line. */
    fun scrollToNewest() {
        scrollTarget = 0f
        scrollShown = 0f
        scrollAnchor = null
    }

    /** True when there is older chat above the newest lines. */
    fun canScroll(): Boolean = maxScroll() > 0

    /**
     * Moves the size and the fade one frame closer to their targets. The step depends on the frame
     * time, so the ease runs at the same speed on any frame rate.
     */
    fun advance() {
        val now = System.nanoTime()
        val first = lastNanos == 0L
        val elapsed = if (first) 0f else (now - lastNanos).coerceIn(0L, MAX_FRAME_NANOS) / 1e9f
        lastNanos = now

        noteActivity(now)

        val rowsNow = WrenchChat.lineCount().coerceAtMost(component?.chatMaxLines ?: 0)

        // The row count eases, so the small chat grows and shrinks instead of jumping.
        val rowsWanted = (component?.chatMaxLines ?: 0).toFloat()

        rowsEase = when {
            !rowsEased -> rowsWanted.also { rowsEased = true }
            first || elapsed <= 0f -> rowsWanted
            else -> {
                val blend = 1f - exp(-elapsed / ROWS_SECONDS)
                val next = rowsEase + (rowsWanted - rowsEase) * blend
                if (abs(rowsWanted - next) < ROWS_SETTLE) rowsWanted else next
            }
        }

        if (progress != target) {
            val blend = 1f - exp(-elapsed / EASE_SECONDS)
            val next = progress + (target - progress) * blend
            progress = if (abs(target - next) < SETTLE) target else next.coerceIn(0f, 1f)
        }

        // Lines that were already there when the box first drew count as the newest message, so the
        // box opens with the chat the client already has.
        if (first && rowsNow > 0 && lastActivity == 0L) {
            lastActivity = now
        }

        // The HUD editor shows the box at full size, so a changed line count is seen there at once.
        val editing = component?.editing == true

        // Gone when the chat is empty, or when no one wrote for a while. Open keeps it there. The
        // height takes the real row count at once: an eased height would clip the newest line while
        // the box grows and leave a gap under the oldest one while it shrinks. A new line fades in
        // instead, so nothing jumps.
        val wanted = editing || target > 0.5f || (rowsNow > 0 && now - lastActivity < HIDE_NANOS)
        presenceTarget = if (wanted) 1f else 0f

        if (first) {
            presence = presenceTarget
        } else {
            val blend = 1f - exp(-elapsed / FADE_SECONDS)
            val next = presence + (presenceTarget - presence) * blend
            presence = if (abs(presenceTarget - next) < SETTLE) presenceTarget else next.coerceIn(0f, 1f)
        }

        // The wheel glides: the shown scroll eases to its target. A hidden box starts at the newest.
        if (presence == 0f && presenceTarget == 0f) {
            scrollTarget = 0f
            scrollShown = 0f
            scrollAnchor = null
        } else {
            // A scrolled up box holds its place, so new chat does not pull it back to the newest line.
            holdScrollAnchor()

            scrollTarget = scrollTarget.coerceIn(0f, maxScroll().toFloat())

            if (first) {
                scrollShown = scrollTarget
            } else {
                val blend = 1f - exp(-elapsed / SCROLL_SECONDS)
                scrollShown += (scrollTarget - scrollShown) * blend
                if (abs(scrollTarget - scrollShown) < SCROLL_SETTLE) {
                    scrollShown = scrollTarget
                }
            }
        }
    }

    /** A new message keeps the box on screen for another [HIDE_SECONDS]. */
    private fun noteActivity(now: Long) {
        val accessor = Minecraft.getInstance().gui.hud.chat as? MixinChatComponentAccessor
        // The client keeps the newest message first in both of its lists.
        val newest = accessor?.trimmedMessages?.firstOrNull()?.parent() ?: accessor?.allMessages?.firstOrNull()
        val count = accessor?.trimmedMessages?.size ?: 0

        if (newest !== lastMessage || count != lastCount) {
            lastMessage = newest
            lastCount = count
            lastActivity = now
        }
    }

    /** The width the box wants: its setting, or the width the client wraps chat lines at. */
    fun width(): Float {
        val component = component ?: return MIN_BOX_WIDTH.toFloat()
        val needed = max(component.chatBoxWidth.toFloat(), WrenchChat.wrapWidth() + component.chatPadding * 2f)
        val window = Minecraft.getInstance().window.guiScaledWidth.toFloat()
        val room = max(MIN_BOX_WIDTH.toFloat(), window - 2f * EDGE_MARGIN)

        return min(needed, room)
    }

    /** The eased height of the box, for the HUD bounds. Zero while the box is gone. */
    fun height(): Float {
        if (!ModuleWrenchChat.enabled) {
            return 0f
        }

        val layout = layout()

        return layout.height * layout.alpha
    }

    fun layout(): Layout {
        val component = component
        val padding = component?.chatPadding ?: 4f
        val rowHeight = ChatText.lineHeight()
        // The shown height eases with the row count, so the box slides to the small chat.
        val rows = if (rowsEased) rowsEase else (component?.chatMaxLines ?: 0).toFloat()
        val total = WrenchChat.lineCount()
        val lines = min(rows, total.toFloat())
        val shown = ceil(lines).toInt()
        val maxScroll = max(0, total - shown)
        val shownScroll = scrollShown.coerceIn(0f, maxScroll.toFloat())
        val expansion = smoothstep(progress)
        val closed = padding * 2f + rowHeight * lines
        val height = closed + (GAP + rowHeight) * expansion
        val width = width()

        // The same alignment the HUD uses, so both boxes sit in the same place.
        val bounds = component?.alignment?.getBounds(width, height)
        val left = bounds?.xMin ?: EDGE_MARGIN
        val top = bounds?.yMin ?: EDGE_MARGIN
        val right = left + width

        return Layout(
            left = left,
            top = top,
            right = right,
            rowHeight = rowHeight,
            padding = padding,
            lines = shown,
            totalLines = total,
            scroll = shownScroll,
            maxScroll = maxScroll,
            historyBottom = top + padding + rowHeight * lines,
            inputTop = top + padding + rowHeight * lines + GAP,
            height = height,
            expansion = expansion,
            alpha = presence,
        )
    }

    /**
     * Draws the box, the history, the scroll bar and, when the box is open, the input line. Every
     * colour fades with the box, and the input line fades while the bottom edge closes over it, so
     * nothing is ever cut with a hard edge.
     */
    fun draw(graphics: GuiGraphicsExtractor, focused: Boolean, delta: Float, layout: Layout = layout()) {
        val component = component ?: return

        if (layout.alpha <= 0.01f) {
            rows = emptyList()
            return
        }

        graphics.drawRoundedRect(
            layout.left,
            layout.top,
            layout.right,
            layout.bottom,
            component.chatRadius,
            fillColor = component.chatBackground.fade(layout.alpha),
        )

        drawHistory(graphics, layout, delta)
        drawScrollBar(graphics, layout)

        drawInput(graphics, layout, focused = focused)
    }

    private fun drawHistory(
        graphics: GuiGraphicsExtractor,
        layout: Layout,
        delta: Float,
    ) {
        val all = WrenchChat.allLines()

        if (all.isEmpty() || layout.lines <= 0) {
            rows = emptyList()
            return
        }

        // The history moves by whole and part rows, so the wheel glides instead of stepping.
        val maxTop = (all.size - layout.lines).coerceAtLeast(0)
        val top = (maxTop - layout.scroll).coerceIn(0f, maxTop.toFloat())
        val first = floor(top).toInt()
        val part = top - first
        val count = layout.lines + if (part > 0f) 1 else 0
        val lines = all.subList(first, min(all.size, first + count))

        val guiTicks = Minecraft.getInstance().gui.hud.guiTicks + delta
        val textColor = component?.chatTextColor ?: return
        val drawn = ArrayList<Row>(lines.size)

        graphics.enableScissor(
            layout.left.roundToInt(),
            (layout.top + layout.padding).roundToInt(),
            layout.right.roundToInt(),
            layout.historyBottom.roundToInt(),
        )

        lines.forEachIndexed { index, line ->
            // A new line fades in and slides down into its row, so nothing pops. It starts a little
            // high instead of a little low, so the newest row is never cut at the bottom edge.
            val age = guiTicks - line.addedTime()
            val fade = (if (age < 0f) 1f else ChatHudComponent.fadeOf(age)) * layout.alpha
            // The rows sit on the bottom edge, so a shrinking box hides the oldest line at the top
            // edge and never cuts the newest one.
            val y = layout.historyBottom - layout.rowHeight * (lines.size - index) -
                part * layout.rowHeight - (1f - fade) * SLIDE_PX

            ChatText.draw(graphics, line.content(), layout.textLeft, y, textColor.fade(fade))
            drawn.add(Row(line.content(), layout.textLeft, y, line.parent()))
        }

        graphics.disableScissor()
        rows = drawn
    }

    /** A grey rounded bar on the right edge, only while there is older chat to reach. */
    private fun drawScrollBar(graphics: GuiGraphicsExtractor, layout: Layout) {
        val bar = scrollBar(layout) ?: return
        val radius = BAR_WIDTH / 2f

        graphics.drawRoundedRect(
            bar.left,
            bar.top,
            bar.right,
            bar.bottom,
            radius,
            fillColor = Color4b.WHITE.fade(TRACK_ALPHA * layout.alpha),
        )
        graphics.drawRoundedRect(
            bar.left,
            bar.thumbTop,
            bar.right,
            bar.thumbTop + bar.thumbHeight,
            radius,
            fillColor = SCROLL_THUMB.fade(THUMB_ALPHA * layout.alpha),
        )
    }

    /** Where the scroll bar sits this frame, for the drawing and for the mouse. */
    private data class Bar(
        val left: Float,
        val right: Float,
        val top: Float,
        val bottom: Float,
        val thumbTop: Float,
        val thumbHeight: Float,
    ) {
        val track: Float get() = bottom - top
        val room: Float get() = track - thumbHeight
    }

    private fun scrollBar(layout: Layout): Bar? {
        if (layout.maxScroll <= 0 || layout.lines <= 0) {
            return null
        }

        val trackTop = layout.top + layout.padding
        val trackBottom = layout.historyBottom - 1f
        val track = trackBottom - trackTop

        if (track <= BAR_MIN_TRACK) {
            return null
        }

        val right = layout.right - BAR_MARGIN
        val left = right - BAR_WIDTH
        val thumbHeight = max(BAR_MIN_THUMB, track * layout.lines / layout.totalLines)
        // The newest line is at the bottom of the history, so the thumb is there too.
        val fraction = 1f - layout.scroll / layout.maxScroll.toFloat()

        return Bar(
            left = left,
            right = right,
            top = trackTop,
            bottom = trackBottom,
            thumbTop = trackTop + (track - thumbHeight) * fraction.coerceIn(0f, 1f),
            thumbHeight = thumbHeight,
        )
    }

    /** True when [x], [y] is on the scroll bar, so a press there drags it and not the text. */
    fun onScrollBar(x: Float, y: Float, layout: Layout = layout()): Boolean {
        val bar = scrollBar(layout) ?: return false

        return x >= bar.left - BAR_GRAB && x <= bar.right + BAR_GRAB && y >= bar.top && y <= bar.bottom
    }

    /**
     * Starts a drag of the bar at [y]. Where the thumb was held is kept, so the thumb does not jump
     * under the mouse.
     */
    fun grabScrollBar(y: Float, layout: Layout = layout()) {
        val bar = scrollBar(layout) ?: return

        grabOffset = (y - bar.thumbTop).coerceIn(0f, bar.thumbHeight)
    }

    /** Puts the history where the dragged bar points, so the text follows the mouse at once. */
    fun dragScrollBar(y: Float, layout: Layout = layout()) {
        val bar = scrollBar(layout) ?: return

        if (bar.room <= 0f) {
            return
        }

        val fraction = ((y - grabOffset - bar.top) / bar.room).coerceIn(0f, 1f)
        val target = ((1f - fraction) * layout.maxScroll).coerceIn(0f, maxScroll().toFloat())

        scrollTarget = target
        scrollShown = target
        scrollAnchor = null
    }

    /**
     * Keeps the row at the top of a scrolled up history on the same spot while lines arrive. The row
     * is found again in the client's list and the scroll moves by how far it went down, so new chat
     * slides in under the reader instead of the history sliding back to the newest line.
     */
    private fun holdScrollAnchor() {
        if (scrollTarget < 0.5f) {
            scrollAnchor = null
            return
        }

        val all = WrenchChat.allLines()
        val total = all.size
        val offset = scrollTarget.roundToInt()
        val anchor = scrollAnchor

        if (anchor != null) {
            val index = all.indexOfLast { it === anchor }

            if (index >= 0) {
                val wanted = total - 1 - index

                if (wanted != scrollAnchorOffset) {
                    val shift = (wanted - scrollAnchorOffset).toFloat()
                    scrollTarget = (scrollTarget + shift).coerceAtLeast(0f)
                    scrollShown = (scrollShown + shift).coerceAtLeast(0f)
                    scrollAnchorOffset = wanted
                }

                return
            }
        }

        // The row is gone, or the wheel just moved: take the row that is on top now.
        val index = total - 1 - offset
        scrollAnchor = if (index in 0 until total) all[index] else null
        scrollAnchorOffset = offset
    }

    private fun drawInput(graphics: GuiGraphicsExtractor, layout: Layout, focused: Boolean) {
        if (!layout.showsInput) {
            return
        }

        val component = component ?: return
        val alpha = layout.alpha * layout.expansion
        val value = lastInput
        val caret = lastCursor.coerceIn(0, value.length)
        val before = ChatText.width(value.substring(0, caret))
        // A long line scrolls so the caret stays in view.
        val offset = max(0f, before - layout.innerWidth + 2f)
        val clipLeft = max(layout.left, layout.textLeft)
        val clipRight = min(layout.right, layout.textLeft + layout.innerWidth)
        val clipTop = layout.inputTop.roundToInt()
        val clipBottom = min(layout.bottom, layout.inputBottom).roundToInt()

        if (clipBottom <= clipTop) {
            return
        }

        graphics.enableScissor(clipLeft.roundToInt(), clipTop, clipRight.roundToInt(), clipBottom)

        // The selected text, drawn behind the text like the vanilla chat input does.
        val selectionStart = min(caret, lastHighlight.coerceIn(0, value.length))
        val selectionEnd = max(caret, lastHighlight.coerceIn(0, value.length))

        if (selectionEnd > selectionStart) {
            val from = layout.textLeft + ChatText.width(value.substring(0, selectionStart)) - offset
            val to = layout.textLeft + ChatText.width(value.substring(0, selectionEnd)) - offset

            graphics.fill(
                from.roundToInt(),
                clipTop,
                to.roundToInt(),
                clipBottom,
                ChatText.argb(SELECTION_COLOR, SELECTION_ALPHA * alpha),
            )
        }

        if (value.isEmpty()) {
            if (focused) {
                ChatText.draw(
                    graphics,
                    HINT,
                    layout.textLeft,
                    layout.inputTop,
                    ChatText.color(HINT_ALPHA * alpha),
                )
            }
        } else {
            ChatText.draw(graphics, value, layout.textLeft - offset, layout.inputTop, component.chatTextColor.fade(alpha))
        }

        graphics.disableScissor()

        if (focused && layout.expansion > 0.5f && System.currentTimeMillis() % BLINK_MS < BLINK_MS / 2) {
            val caretX = (layout.textLeft + before - offset).roundToInt()
            graphics.fill(
                caretX,
                clipTop,
                caretX + 1,
                (layout.inputTop + layout.rowHeight).roundToInt().coerceAtMost(clipBottom),
                ChatText.argb(component.chatTextColor, alpha),
            )
        }
    }

    /** The chat row drawn at [x], [y] of the last frame, for the right click menu. */
    fun hitAt(x: Float, y: Float): Hit? {
        val rowHeight = ChatText.lineHeight()
        val layout = layout()

        if (x < layout.left || x > layout.right) {
            return null
        }

        // Anywhere on the row counts, so a click right of the text still picks that line.
        val row = rows.firstOrNull { y >= it.y && y < it.y + rowHeight } ?: return null
        val text = ChatText.plainText(row.sequence)

        return Hit(
            message = row.message,
            text = text,
            left = row.x,
            top = row.y,
            right = row.x + ChatText.width(text),
            bottom = row.y + rowHeight,
        )
    }

    /** The text of the first drawn row of [message], if that row is on screen. */
    fun firstRowText(message: GuiMessage): String? =
        rows.firstOrNull { it.message === message }?.let { ChatText.plainText(it.sequence) }

    /** The character index in the input line at [x], for clicking and dragging a selection. */
    fun inputIndexAt(x: Float): Int {
        val layout = layout()
        val value = lastInput
        val caret = lastCursor.coerceIn(0, value.length)
        val before = ChatText.width(value.substring(0, caret))
        val offset = max(0f, before - layout.innerWidth + 2f)
        var local = x - layout.textLeft + offset

        if (local <= 0f) {
            return 0
        }

        var index = 0
        while (index < value.length) {
            val codePoint = value.codePointAt(index)
            val width = ChatText.width(String(Character.toChars(codePoint)))

            if (local < width / 2f) {
                return index
            }

            local -= width
            index += Character.charCount(codePoint)
        }

        return value.length
    }

    /** The style of the character at [x], [y] of the last drawn box, so links can be used. */
    fun styleAt(x: Float, y: Float): Style? {
        if (!ChatText.ready) {
            return null
        }

        val rowHeight = ChatText.lineHeight()
        val row = rows.firstOrNull { y >= it.y && y < it.y + rowHeight } ?: return null

        var left = row.x
        if (x < left) {
            return null
        }

        var found: Style? = null

        row.sequence.accept { _, style, codePoint ->
            val width = ChatText.width(String(Character.toChars(codePoint)))

            if (x <= left + width) {
                found = style
                false
            } else {
                left += width
                true
            }
        }

        return found
    }

    private fun maxScroll(): Int {
        val total = WrenchChat.lineCount()
        val lines = min(component?.chatMaxLines ?: 0, total)

        return max(0, total - lines)
    }

    private fun smoothstep(value: Float): Float {
        val clamped = value.coerceIn(0f, 1f)

        return clamped * clamped * (3f - 2f * clamped)
    }

    private const val EDGE_MARGIN = 4f
    private const val MIN_BOX_WIDTH = 120
    private const val GAP = 3f
    private const val MAX_FRAME_NANOS = 100_000_000L
    private const val SLIDE_PX = 2f
    private const val HINT_ALPHA = 0.5f
    private const val BLINK_MS = 1000L

    private const val EASE_SECONDS = 0.08f
    private const val SETTLE = 0.01f

    /** How long the rows take to ease from one count to the next, for the small chat. */
    private const val ROWS_SECONDS = 0.35f
    private const val ROWS_SETTLE = 0.02f

    /** How long the chat stays after the last message before it fades away. */
    private const val HIDE_SECONDS = 30f
    private const val HIDE_NANOS = (HIDE_SECONDS * 1_000_000_000L).toLong()
    private const val FADE_SECONDS = 0.18f

    /** How fast the wheel glides to its new place. */
    private const val SCROLL_SECONDS = 0.12f
    private const val SCROLL_SETTLE = 0.005f

    private const val BAR_WIDTH = 3f
    private const val BAR_MARGIN = 2f
    private const val BAR_MIN_THUMB = 10f
    private const val BAR_MIN_TRACK = 14f

    /** A few pixels on each side of the bar still take a drag, so the thin bar is easy to grab. */
    private const val BAR_GRAB = 3f
    private const val TRACK_ALPHA = 0.18f
    private const val THUMB_ALPHA = 0.55f
    private val SCROLL_THUMB = Color4b(160, 160, 160)

    private val SELECTION_COLOR = Color4b(190, 205, 255)
    private const val SELECTION_ALPHA = 0.35f

    private const val HINT = "Type a message, / command or .command"

}
