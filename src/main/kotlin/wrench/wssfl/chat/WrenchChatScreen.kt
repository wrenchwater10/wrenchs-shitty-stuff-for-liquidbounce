package wrench.wssfl.chat

import com.mojang.blaze3d.platform.InputConstants
import net.ccbluex.liquidbounce.event.EventManager
import net.ccbluex.liquidbounce.event.events.ChatSendEvent
import net.ccbluex.liquidbounce.features.command.CommandManager
import net.ccbluex.liquidbounce.render.drawRoundedRect
import net.ccbluex.liquidbounce.render.engine.type.Color4b
import net.ccbluex.liquidbounce.utils.client.chat
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.AbstractWidget
import net.minecraft.client.gui.components.EditBox
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.client.multiplayer.chat.GuiMessage
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.HoverEvent
import net.minecraft.network.chat.Style
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket
import wrench.wssfl.modules.ModuleWrenchChat
import wrench.wssfl.spec.Spectate
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The chat the module opens instead of the vanilla chat screen.
 *
 * It is the same box [ChatBox] draws on the HUD, grown by one input line at the bottom. The size eases
 * from the closed height to the open height, so the history never moves, and closing eases it back to
 * the HUD box instead of swapping to a second one.
 *
 * Enter sends what you typed, so `/` commands and LiquidBounce `.` commands work like they always do.
 * A list of suggestions opens under the box while you type, and clicking a link in the history does
 * what clicking it in the vanilla chat does. A right click on a message opens a small menu next to
 * the mouse: copy that message, or whisper the player who wrote it.
 */
class WrenchChatScreen(initialText: String = "", private val bed: Boolean = false) : Screen(Component.literal("Chat")) {

    private lateinit var input: EditBox
    private val startText = initialText
    private val menu = ChatMenu()

    /** True after Leave Bed was pressed, until the server wakes the player up. */
    private var leavingBed = false

    @Volatile
    private var suggestions: List<String> = emptyList()

    @Volatile
    private var suggestionRequest = 0

    private var historySteps = 0
    private var historyDraft = ""

    private var hoverX = Int.MIN_VALUE
    private var hoverY = Int.MIN_VALUE
    private var hoverStyle: Style? = null

    /** The line the open menu points at, outlined while the menu shows. */
    private var selected: ChatBox.Hit? = null

    /** True while the mouse drags a selection in the input line. */
    private var selecting = false

    /** Where the list of suggestions is scrolled to, and where the wheel is taking it. */
    private var suggestionScroll = 0f
    private var suggestionTarget = 0
    private var suggestionNanos = 0L

    /** Where the rows of the list were last drawn, so the mouse can find the row under it. */
    private data class SuggestionList(
        val left: Float,
        val right: Float,
        val top: Float,
        val bottom: Float,
        val rowHeight: Float,
        val first: Int,
        val part: Float,
    )

    private var suggestionList: SuggestionList? = null

    /** The row under the mouse, and how lit up each row is while that eases. */
    private var suggestionHover = -1

    /** The row the hover sound last played for, so one row plays it once. */
    private var hoverSoundRow = -1
    private val hoverEase = HashMap<Int, Float>()
    private var hoverNanos = 0L

    /** The bar of the list as it was last drawn, so the mouse can hold and drag it. */
    private var suggestionBar: SuggestionBar? = null
    private var suggestionGrab = 0f
    private var draggingListBar = false
    private var draggingScrollBar = false

    /** Where the bar of the list sits, and how tall its thumb is. */
    private data class SuggestionBar(
        val left: Float,
        val right: Float,
        val top: Float,
        val bottom: Float,
        val thumb: Float,
        val thumbTop: Float,
    ) {
        val room: Float get() = (bottom - top) - thumb
    }

    override fun init() {
        super.init()
        ChatText.prepare()

        // The box eases open from wherever it is, closed or half shut.
        ChatBox.setOpen(true)
        ChatBox.scrollToNewest()

        val layout = ChatBox.layout()
        val width = layout.innerWidth.roundToInt().coerceAtLeast(MIN_INPUT_WIDTH)

        input = EditBox(
            font,
            (layout.left + layout.padding).roundToInt(),
            layout.inputTop.roundToInt(),
            width,
            layout.rowHeight.roundToInt().coerceAtLeast(ROW_MIN_HEIGHT),
            Component.literal("Chat"),
        )
        input.setBordered(false)
        input.setMaxLength(MAX_LENGTH)
        input.setValue(startText)
        input.setCursorPosition(startText.length)
        input.setResponder { updateSuggestions() }

        addWidget(input)
        setInitialFocus(input)
        ChatBox.rememberInput(input.value, input.cursorPosition, highlightOf())
        updateSuggestions()

        leavingBed = false
    }

    override fun isPauseScreen(): Boolean = false

    /**
     * No dark backdrop and no blur: the box floats over the game like the HUD does.
     */
    override fun extractBackground(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, delta: Float) = Unit

    override fun extractRenderState(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, delta: Float) {
        ChatText.prepare()

        if (!ModuleWrenchChat.enabled) {
            minecraft.gui.setScreen(null)
            return
        }

        // The bed screen closes when the player wakes up, the way the vanilla one does.
        if ((bed || leavingBed) && minecraft.player?.isSleeping != true) {
            minecraft.gui.setScreen(null)
            return
        }

        ChatBox.setOpen(true)
        ChatBox.advance()
        ChatBox.rememberInput(input.value, input.cursorPosition, highlightOf())

        val layout = ChatBox.layout()

        // The input is placed where it is drawn, so clicking it always hits it.
        input.setX((layout.left + layout.padding).roundToInt())
        input.setY(layout.inputTop.roundToInt())
        input.setWidth(layout.innerWidth.roundToInt().coerceAtLeast(MIN_INPUT_WIDTH))

        ChatBox.draw(graphics, focused = true, delta = delta, layout = layout)
        drawSuggestions(graphics, layout, mouseX, mouseY)

        advanceSuggestions()
        advanceHover()

        if (!menu.visible) {
            selected = null
        }

        drawHit(graphics)
        menu.advance()
        menu.draw(graphics, mouseX, mouseY)
        drawLeaveBed(graphics, mouseX, mouseY)
        drawHoverTooltip(graphics, mouseX, mouseY)
    }

    /** Closing eases the box back down to its HUD size; nothing fades out. */
    override fun removed() {
        if (::input.isInitialized) {
            ChatBox.rememberInput(input.value, input.cursorPosition, highlightOf())
        }

        ChatBox.setOpen(false)
        menu.reset()
        selected = null
        selecting = false
        draggingScrollBar = false
        draggingListBar = false
        suggestionBar = null
        suggestionList = null
        suggestionHover = -1
        hoverSoundRow = -1
        hoverEase.clear()
        hoverNanos = 0L
        super.removed()
    }

    override fun keyPressed(event: KeyEvent): Boolean {
        when (event.key()) {
            InputConstants.KEY_RETURN, InputConstants.KEY_NUMPADENTER -> {
                submit()
                return true
            }

            InputConstants.KEY_ESCAPE -> {
                if (menu.visible) {
                    menu.close()
                } else {
                    minecraft.gui.setScreen(null)
                }

                return true
            }

            InputConstants.KEY_TAB -> {
                complete()
                return true
            }

            InputConstants.KEY_UP -> {
                moveHistory(1)
                return true
            }

            InputConstants.KEY_DOWN -> {
                moveHistory(-1)
                return true
            }
        }

        return super.keyPressed(event)
    }

    /**
     * The mouse wheel reads a long list of suggestions, or else through the chat. The list comes
     * first: it is on screen and can be longer than the box, while the chat waits behind it.
     */
    override fun mouseScrolled(x: Double, y: Double, scrollX: Double, scrollY: Double): Boolean {
        if (scrollY == 0.0) {
            return super.mouseScrolled(x, y, scrollX, scrollY)
        }

        if (suggestionsShown() && suggestionMaxScroll() > 0) {
            menu.close()
            suggestionTarget = (suggestionTarget + if (scrollY > 0) -1 else 1)
                .coerceIn(0, suggestionMaxScroll())
            return true
        }

        if (ChatBox.expansion > 0.5f && ChatBox.canScroll()) {
            // The menu points at a line; a moving history would leave it pointing at another.
            menu.close()
            ChatBox.scrollBy(scrollY.toFloat())
            return true
        }

        return super.mouseScrolled(x, y, scrollX, scrollY)
    }

    override fun mouseClicked(event: MouseButtonEvent, doubled: Boolean): Boolean {
        val x = event.x().toFloat()
        val y = event.y().toFloat()
        val left = event.button() == LEFT_BUTTON
        val right = event.button() == RIGHT_BUTTON

        // An open menu takes the click first, with either button.
        if (menu.visible) {
            if (menu.click(x, y)) {
                return true
            }

            // Any other click puts the menu away and still works in the chat.
            menu.close()

            if (right) {
                return true
            }
        }

        // The Leave Bed button sits on top of the box, so it takes its click first.
        if (left && minecraft.player?.isSleeping == true && onLeaveBed(x, y)) {
            AbstractWidget.playButtonClickSound(minecraft.soundManager)
            leaveBed()
            return true
        }

        // A press on a scroll bar holds it and drags it: the list first, then the chat behind it.
        if (ChatBox.expansion > 0.5f) {
            if (suggestionsShown() && onSuggestionBar(x, y)) {
                draggingListBar = true
                suggestionGrab = grabSuggestionBar(y)
                dragSuggestionBar(y)
                return true
            }

            if (ChatBox.onScrollBar(x, y)) {
                draggingScrollBar = true
                ChatBox.grabScrollBar(y)
                return true
            }
        }

        // A click on a row of the list puts that command in the input line.
        if (left && suggestionsShown()) {
            val index = suggestionAt(x, y)

            if (index != null) {
                pickSuggestion(index)
                return true
            }
        }

        // A right click on a chat line opens the menu next to the mouse.
        if (right && ChatBox.expansion > 0.5f) {
            val hit = ChatBox.hitAt(x, y)

            if (hit != null) {
                openMenu(hit, x, y)
                return true
            }
        }

        // A click in the input line moves the caret, or selects the text when dragged.
        if (left && inputRowHit(x, y)) {
            clickInput(x, doubled, event.hasShiftDown())
            return true
        }

        if (left && ChatBox.expansion > 0.5f) {
            val style = styleAt(x, y)
            val clickEvent = style?.clickEvent

            if (clickEvent != null) {
                // The same action a click in the vanilla chat runs. This is the game handler and not
                // the screen one: a server button that opens a dialog, or one that asks the server
                // for something, only works through it.
                defaultHandleGameClickEvent(clickEvent, minecraft, this)
                return true
            }

            // Shift and a click puts the text the line offers into the input line, as vanilla does.
            if (event.hasShiftDown()) {
                val insertion = style?.insertion

                if (insertion != null) {
                    input.insertText(insertion)
                    return true
                }
            }
        }

        val handled = super.mouseClicked(event, doubled)

        // Clicking the box or the history must not stop the typing.
        setFocused(input)

        return handled
    }

    override fun mouseDragged(event: MouseButtonEvent, dragX: Double, dragY: Double): Boolean {
        if (draggingScrollBar) {
            ChatBox.dragScrollBar(event.y().toFloat())
            return true
        }

        if (draggingListBar) {
            dragSuggestionBar(event.y().toFloat())
            return true
        }

        if (selecting && event.button() == LEFT_BUTTON) {
            input.setCursorPosition(ChatBox.inputIndexAt(event.x().toFloat()))
            return true
        }

        return super.mouseDragged(event, dragX, dragY)
    }

    override fun mouseReleased(event: MouseButtonEvent): Boolean {
        selecting = false
        draggingScrollBar = false
        draggingListBar = false

        return super.mouseReleased(event)
    }

    /**
     * Sends the same wake up the vanilla bed screen sends. The screen closes when the server wakes
     * the player, so a refused wake up keeps the chat open.
     */
    private fun leaveBed() {
        val player = minecraft.player ?: return
        leavingBed = true
        player.connection.send(
            ServerboundPlayerCommandPacket(player, ServerboundPlayerCommandPacket.Action.STOP_SLEEPING),
        )
    }

    /** True when [x], [y] is on the Leave Bed button, at the bottom center of the screen. */
    private fun onLeaveBed(x: Float, y: Float): Boolean {
        val left = (width - BED_BUTTON_WIDTH) / 2f
        val top = (height - BED_BUTTON_TOP).toFloat()

        return x >= left && x <= left + BED_BUTTON_WIDTH && y >= top && y <= top + BED_BUTTON_HEIGHT
    }

    /**
     * Draws the Leave Bed button at the bottom center while the player sleeps, in the same style as
     * the right click menu: a solid black rounded box with the chat text colour, and a lit row under
     * the mouse. It is drawn by the chat itself, so nothing of the client's screen widgets shows.
     */
    private fun drawLeaveBed(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        if (minecraft.player?.isSleeping != true) {
            return
        }

        val component = ModuleWrenchChat.box ?: return
        val left = (width - BED_BUTTON_WIDTH) / 2f
        val top = (height - BED_BUTTON_TOP).toFloat()
        val right = left + BED_BUTTON_WIDTH
        val bottom = top + BED_BUTTON_HEIGHT
        val hovered = mouseX >= left && mouseX <= right && mouseY >= top && mouseY <= bottom

        graphics.drawRoundedRect(
            left,
            top,
            right,
            bottom,
            component.chatRadius,
            fillColor = MENU_BACKGROUND,
        )

        if (hovered) {
            graphics.drawRoundedRect(
                left + MENU_HOVER_INSET,
                top + MENU_HOVER_INSET,
                right - MENU_HOVER_INSET,
                bottom - MENU_HOVER_INSET,
                MENU_HOVER_RADIUS,
                fillColor = Color4b.WHITE.fade(MENU_HOVER_ALPHA),
            )
        }

        val label = Component.translatable("multiplayer.stopSleeping").string
        val labelWidth = ChatText.width(label)
        val lineHeight = ChatText.lineHeight()

        ChatText.draw(
            graphics,
            label,
            left + (BED_BUTTON_WIDTH - labelWidth) / 2f,
            top + (BED_BUTTON_HEIGHT - lineHeight) / 2f,
            component.chatTextColor,
        )
    }

    /** True when [x], [y] is on the input line of the box. */
    private fun inputRowHit(x: Float, y: Float): Boolean {
        val layout = ChatBox.layout()

        return x >= layout.left && x <= layout.right && y >= layout.inputTop - 1f && y <= layout.inputBottom + 1f
    }

    /**
     * Text that a chat click puts in the input line arrives here: a server button that offers a
     * command, or `Shift` and a click on a line that carries text for the input. The plain screen
     * drops it, so the chat screen has to put it in place itself, the way the vanilla chat does.
     */
    override fun insertText(text: String, overwrite: Boolean) {
        if (!::input.isInitialized) {
            return
        }

        if (overwrite) {
            input.setValue(text)
        } else {
            input.insertText(text)
        }

        input.setCursorPosition(input.value.length)
        setFocused(input)
    }

    /**
     * Places the caret in the input line, or selects the word on a double click. A drag from here on
     * selects from the clicked character.
     */
    private fun clickInput(x: Float, doubled: Boolean, shift: Boolean) {
        val index = ChatBox.inputIndexAt(x)

        when {
            doubled -> selectWord(index)
            shift -> input.setCursorPosition(index)
            else -> {
                input.setHighlightPos(index)
                input.setCursorPosition(index)
            }
        }

        selecting = true
    }

    /** Selects the word that holds [index], the way a double click does. */
    private fun selectWord(index: Int) {
        val value = input.value
        var start = index.coerceIn(0, value.length)
        var end = start

        while (start > 0 && value[start - 1].isWordPart()) {
            start--
        }

        while (end < value.length && value[end].isWordPart()) {
            end++
        }

        input.setHighlightPos(start)
        input.setCursorPosition(end)
    }

    /** Opens the menu for [hit], next to the mouse at [x], [y]. */
    private fun openMenu(hit: ChatBox.Hit, x: Float, y: Float) {
        selected = hit
        menu.openAt(
            x,
            y,
            senderOf(hit),
            ChatText.plainText(hit.message.content().visualOrderText),
            spectate = { name -> spectate(name) },
            whisper = { name -> whisper(name) },
            friend = { name -> friend(name) },
        )
    }

    /**
     * Watches the player who wrote the message. The chat closes, so the view is seen at once, and the
     * answer of the watch is printed in the chat.
     */
    private fun spectate(name: String) {
        val answer = Spectate.start(name)

        chat(Component.literal(answer).withStyle(ChatFormatting.GRAY))
        Minecraft.getInstance().gui.setScreen(null)
    }

    /** Adds the player to the client's friend list, through the client's own `.friend add`. */
    private fun friend(name: String) {
        sendLine(".friend add $name")
    }

    /**
     * The name of the player who wrote the message: the part in angle brackets, or a name from the
     * tab list when the server uses its own chat format.
     */
    private fun senderOf(hit: ChatBox.Hit): String? {
        val texts = listOfNotNull(
            hit.text,
            ChatBox.firstRowText(hit.message),
            ChatText.plainText(hit.message.content().visualOrderText),
        )

        for (text in texts) {
            SENDER.find(text)?.groupValues?.get(1)?.let { return it }
        }

        for (text in texts) {
            onlinePlayerIn(text)?.let { return it }
        }

        return null
    }

    /** A player from the tab list whose name is a word of [text]. */
    private fun onlinePlayerIn(text: String): String? {
        val connection = minecraft.player?.connection ?: return null

        return connection.listedOnlinePlayers
            .map { it.profile.name }
            .firstOrNull { name ->
                Regex("(?<![A-Za-z0-9_])" + Regex.escape(name) + "(?![A-Za-z0-9_])").containsMatchIn(text)
            }
    }

    /** A rounded white box around the line the menu points at. */
    private fun drawHit(graphics: GuiGraphicsExtractor) {
        val hit = selected ?: return
        val fade = menu.fade

        if (fade <= 0.01f) {
            return
        }

        graphics.drawRoundedRect(
            hit.left - 2f,
            hit.top - 1.5f,
            hit.right + 2f,
            hit.bottom + 1.5f,
            HIT_RADIUS,
            outlineColor = Color4b.WHITE.fade(0.85f * fade),
        )
    }

    /** Puts a whisper command in the input line, ready to finish and send. */
    private fun whisper(name: String) {
        val text = "/msg $name "

        input.setValue(text)
        input.setCursorPosition(text.length)
    }

    /**
     * Sends the line the way the vanilla chat screen does, so LiquidBounce commands keep working.
     */
    private fun submit() {
        sendLine(input.value.trim())

        // The message is in the history now; the input line must not draw it a second time.
        input.setValue("")
        ChatBox.clearInput()
        Minecraft.getInstance().gui.setScreen(null)
    }

    /**
     * Sends one line the way the vanilla chat screen does, so LiquidBounce commands keep working.
     */
    private fun sendLine(line: String) {
        val text = line.trim()

        if (text.isEmpty()) {
            return
        }

        val minecraft = Minecraft.getInstance()
        minecraft.gui.hud.chat.addRecentChat(text)

        val sendEvent = ChatSendEvent(text)
        EventManager.callEvent(sendEvent)

        // A listener that handles the line, such as a LiquidBounce command, cancels it. A client
        // command that no listener took must not reach the server either.
        if (sendEvent.isCancelled || text.startsWith(CLIENT_PREFIX)) {
            return
        }

        // Baritone does not listen to this screen, so its `#` lines go to it directly.
        if (BaritoneChat.handle(text)) {
            return
        }

        val connection = minecraft.player?.connection

        if (text.startsWith("/")) {
            connection?.sendCommand(text.substring(1))
        } else {
            connection?.sendChat(text)
        }
    }

    private fun complete() {
        val suggestion = suggestions.firstOrNull() ?: return
        val value = input.value
        val cursor = input.cursorPosition.coerceIn(0, value.length)

        var start = cursor
        while (start > 0 && !value[start - 1].isWhitespace()) {
            start--
        }

        val replaced = withPrefix(value, start, value.substring(0, start) + suggestion + value.substring(cursor))

        input.setValue(replaced)
        // The caret goes after the completed word, and the rest of the line stays after it.
        input.setCursorPosition((replaced.length - (value.length - cursor)).coerceIn(0, replaced.length))
    }

    /**
     * Steps through the lines sent before, newest first, and back to what was typed.
     */
    private fun moveHistory(step: Int) {
        val recent = minecraft.gui.hud.chat.recentChat
        val count = recent.size
        val target = (historySteps + step).coerceIn(0, count)

        if (target == historySteps) {
            return
        }

        if (historySteps == 0) {
            historyDraft = input.value
        }

        historySteps = target

        // 0 is the line being typed, 1 the newest sent line.
        val text = if (target == 0) historyDraft else recent[count - target]
        input.setValue(text)
        input.setCursorPosition(text.length)
    }

    /**
     * Suggests server commands for `/` and LiquidBounce commands for its prefix.
     */
    private fun updateSuggestions() {
        val value = input.value
        val cursor = input.cursorPosition
        val request = ++suggestionRequest
        suggestionScroll = 0f
        suggestionTarget = 0
        suggestionNanos = 0L

        if (value.isEmpty()) {
            suggestions = emptyList()
            return
        }

        if (value.startsWith("/")) {
            val connection = minecraft.player?.connection
            val dispatcher = connection?.commands
            val provider = connection?.suggestionsProvider

            if (dispatcher == null || provider == null || cursor < 1) {
                suggestions = emptyList()
                return
            }

            // The client asks the server for these, so the answer arrives later, or never. Waiting
            // for it here stopped the whole game when the server gave no answer, so the list fills
            // in when the answer comes instead.
            val future = runCatching {
                val parsed = dispatcher.parse(value.substring(1), provider)
                dispatcher.getCompletionSuggestions(parsed, cursor - 1)
            }.getOrNull()

            if (future == null) {
                suggestions = emptyList()
                return
            }

            future.whenComplete { results, _ ->
                if (request == suggestionRequest) {
                    suggestions = results?.list?.map { it.text }.orEmpty()
                }
            }

            return
        }

        if (value.startsWith(BaritoneChat.PREFIX)) {
            suggestions = BaritoneChat.suggestions(value.substring(BaritoneChat.PREFIX.length))
            return
        }

        val prefix = CommandManager.GlobalSettings.prefix

        if (!value.startsWith(prefix)) {
            suggestions = emptyList()
            return
        }

        val future = runCatching { CommandManager.autoComplete(value, cursor) }.getOrNull()
        if (future == null) {
            suggestions = emptyList()
            return
        }

        future.whenComplete { results, _ ->
            if (request == suggestionRequest) {
                suggestions = results?.list?.map { it.text }.orEmpty()
            }
        }
    }

    /** True while the list of suggestions is on screen. */
    private fun suggestionsShown(): Boolean = ChatBox.expansion >= SUGGESTION_OPEN && suggestions.isNotEmpty()

    /** How many suggestions fit in the list at once. */
    private fun suggestionWindow(): Int = min(suggestions.size, MAX_SUGGESTIONS)

    /** How far the list can scroll down. */
    private fun suggestionMaxScroll(): Int = max(0, suggestions.size - suggestionWindow())

    /**
     * The row of the list under [x], [y], or null when the mouse is off the list. The rows move
     * while the list glides, so the same offsets the draw uses find the row.
     */
    private fun suggestionAt(x: Float, y: Float): Int? {
        val list = suggestionList ?: return null

        if (x < list.left || x > list.right || y < list.top || y > list.bottom) {
            return null
        }

        val flat = (y - list.top) / list.rowHeight + list.part
        val index = list.first + floor(flat).toInt()

        return index.takeIf { it in suggestions.indices }
    }

    /**
     * A suggestion is the command alone: it carries neither `/` nor the client prefix. When the line
     * starts with one of them and the first word is the one replaced, the prefix goes back in front.
     */
    private fun withPrefix(value: String, start: Int, replaced: String): String {
        if (start != 0) {
            return replaced
        }

        val clientPrefix = CommandManager.GlobalSettings.prefix
        val kept = when {
            value.startsWith("/") -> "/"
            clientPrefix.isNotEmpty() && value.startsWith(clientPrefix) -> clientPrefix
            else -> return replaced
        }

        return if (replaced.startsWith(kept)) replaced else kept + replaced
    }

    /**
     * Puts a suggestion in the input line, ready to finish and send.
     *
     * A server suggestion is the command alone, without the `/` that starts the line, so the word
     * under the caret is replaced and a `/.` at the start of the line stays there.
     */
    private fun pickSuggestion(index: Int) {
        val suggestion = suggestions.getOrNull(index) ?: return
        val value = input.value
        val cursor = input.cursorPosition.coerceIn(0, value.length)

        var start = cursor
        while (start > 0 && !value[start - 1].isWhitespace()) {
            start--
        }

        val replaced = withPrefix(value, start, value.substring(0, start) + suggestion + value.substring(cursor))

        input.setValue(replaced)
        input.setCursorPosition(replaced.length)
        setFocused(input)
        ChatBox.rememberInput(input.value, input.cursorPosition, highlightOf())
    }

    /** True when [x], [y] is on the bar of the list, so a press there holds and drags it. */
    private fun onSuggestionBar(x: Float, y: Float): Boolean {
        val bar = suggestionBar ?: return false

        return x >= bar.left - SUGGESTION_BAR_GRAB && x <= bar.right + SUGGESTION_BAR_GRAB &&
            y >= bar.top && y <= bar.bottom
    }

    /** Where the bar was held, from the top of its thumb, so the thumb does not jump. */
    private fun grabSuggestionBar(y: Float): Float {
        val bar = suggestionBar ?: return 0f

        return (y - bar.thumbTop).coerceIn(0f, bar.thumb)
    }

    /** Puts the list where the dragged bar points, so the rows follow the mouse at once. */
    private fun dragSuggestionBar(y: Float) {
        val bar = suggestionBar ?: return

        if (bar.room <= 0f) {
            return
        }

        val fraction = ((y - suggestionGrab - bar.top) / bar.room).coerceIn(0f, 1f)
        val target = (fraction * suggestionMaxScroll()).roundToInt().coerceIn(0, suggestionMaxScroll())

        suggestionTarget = target
        suggestionScroll = target.toFloat()
    }

    /** Eases the list one frame closer to where the wheel took it, the way the chat scrolls. */
    private fun advanceSuggestions() {
        val now = System.nanoTime()
        val elapsed = if (suggestionNanos == 0L) 0f else (now - suggestionNanos).coerceIn(0L, MAX_FRAME_NANOS) / 1e9f
        suggestionNanos = now

        val target = suggestionTarget.coerceIn(0, suggestionMaxScroll()).toFloat()

        if (suggestionScroll == target) {
            return
        }

        val blend = 1f - exp(-elapsed / SUGGESTION_SCROLL_SECONDS)
        val next = suggestionScroll + (target - suggestionScroll) * blend
        suggestionScroll = if (abs(target - next) < SUGGESTION_SCROLL_SETTLE) target else next
    }

    /** Eases every row toward lit up or not, so the mouse lights a row up instead of snapping it. */
    private fun advanceHover() {
        val now = System.nanoTime()
        val elapsed = if (hoverNanos == 0L) 0f else (now - hoverNanos).coerceIn(0L, MAX_FRAME_NANOS) / 1e9f
        hoverNanos = now

        val hovered = suggestionHover

        if (hoverEase.isEmpty()) {
            if (hovered >= 0) {
                hoverEase[hovered] = 0f
            }

            return
        }

        val blend = 1f - exp(-elapsed / HOVER_SECONDS)
        val entries = hoverEase.entries.iterator()

        while (entries.hasNext()) {
            val entry = entries.next()
            val target = if (entry.key == hovered) 1f else 0f
            val next = entry.value + (target - entry.value) * blend
            entry.setValue(if (abs(target - next) < HOVER_SETTLE) target else next)

            if (target == 0f && entry.value == 0f) {
                entries.remove()
            }
        }

        if (hovered >= 0 && hoverEase[hovered] == null) {
            hoverEase[hovered] = 0f
        }
    }

    private fun drawSuggestions(graphics: GuiGraphicsExtractor, layout: ChatBox.Layout, mouseX: Int, mouseY: Int) {
        val all = suggestions

        if (ChatBox.expansion < SUGGESTION_OPEN || all.isEmpty()) {
            suggestionBar = null
            suggestionList = null
            suggestionHover = -1
            hoverSoundRow = -1
            return
        }

        val component = ModuleWrenchChat.component
        val window = suggestionWindow()
        val maxScroll = suggestionMaxScroll()
        suggestionTarget = suggestionTarget.coerceIn(0, maxScroll)
        suggestionScroll = suggestionScroll.coerceIn(0f, maxScroll.toFloat())

        val height = layout.padding * 2f + window * layout.rowHeight
        val below = layout.bottom + 2
        // No room under the box: the list opens above it instead.
        val top = if (below + height > this.height) max(0f, layout.top - height - 2f) else below
        val bottom = min(top + height, this.height.toFloat())

        graphics.drawRoundedRect(
            layout.left,
            top,
            layout.right,
            bottom,
            component.chatRadius,
            fillColor = component.chatBackground,
        )

        // Part rows are drawn too, so the list glides instead of stepping one row at a time.
        val first = floor(suggestionScroll).toInt()
        val part = suggestionScroll - first
        val rows = min(window + if (part > 0f) 1 else 0, all.size - first)
        val rowTop = top + layout.padding
        val rowBottom = rowTop + window * layout.rowHeight

        suggestionList = SuggestionList(layout.left, layout.right, rowTop, rowBottom, layout.rowHeight, first, part)
        suggestionHover = if (
            mouseX >= layout.left && mouseX <= layout.right &&
            mouseY >= rowTop && mouseY <= rowBottom
        ) {
            val flat = (mouseY - rowTop) / layout.rowHeight + part
            (first + floor(flat).toInt()).coerceIn(0, all.size - 1)
        } else {
            -1
        }

        // One click for every new row under the mouse, not one for every frame.
        if (suggestionHover != hoverSoundRow) {
            hoverSoundRow = suggestionHover

            if (suggestionHover >= 0) {
                HoverSound.play()
            }
        }

        val lineHeight = ChatText.lineHeight()

        // The rows stop at the edge of the list, so a row on its way out never shows outside it.
        graphics.enableScissor(
            layout.left.roundToInt(),
            top.roundToInt(),
            layout.right.roundToInt(),
            bottom.roundToInt(),
        )

        for (index in 0 until rows) {
            val item = first + index
            val y = rowTop + (index - part) * layout.rowHeight
            val ease = hoverEase[item] ?: 0f

            if (ease > 0.01f) {
                // A rounded lit row, the same way the box itself is rounded.
                graphics.drawRoundedRect(
                    layout.left + HOVER_INSET,
                    y,
                    layout.right - HOVER_INSET,
                    y + layout.rowHeight,
                    HOVER_RADIUS,
                    fillColor = Color4b.WHITE.fade(HOVER_ALPHA * ease),
                )
            }

            // The row grows a little and gets brighter, and both ease with the mouse.
            val grow = 1f + HOVER_GROW * ease

            ChatText.draw(
                graphics,
                all[item],
                layout.textLeft,
                y - lineHeight * (grow - 1f) * 0.5f,
                component.chatTextColor.fade(SUGGESTION_ALPHA + (1f - SUGGESTION_ALPHA) * ease),
                grow,
            )
        }

        graphics.disableScissor()

        suggestionBar = if (maxScroll > 0) {
            drawSuggestionBar(graphics, layout, top + layout.padding, bottom - layout.padding, window, all.size)
        } else {
            null
        }
    }

    /** A grey rounded bar on the right edge of the list, when the list is longer than its window. */
    private fun drawSuggestionBar(
        graphics: GuiGraphicsExtractor,
        layout: ChatBox.Layout,
        top: Float,
        bottom: Float,
        window: Int,
        total: Int,
    ): SuggestionBar? {
        val track = bottom - top

        if (track <= SUGGESTION_BAR_MIN_TRACK) {
            return null
        }

        val right = layout.right - SUGGESTION_BAR_MARGIN
        val left = right - SUGGESTION_BAR_WIDTH
        val radius = SUGGESTION_BAR_WIDTH / 2f
        val thumb = max(SUGGESTION_BAR_MIN_THUMB, track * window / total)
        // Row 0 is the top of the list, so the bar sits at the top there and moves down with the list.
        val fraction = suggestionScroll / suggestionMaxScroll().toFloat()
        val thumbTop = top + (track - thumb) * fraction.coerceIn(0f, 1f)

        graphics.drawRoundedRect(
            left,
            thumbTop,
            right,
            thumbTop + thumb,
            radius,
            fillColor = Color4b(160, 160, 160).fade(0.55f),
        )

        return SuggestionBar(left, right, top, bottom, thumb, thumbTop)
    }

    /**
     * Shows the same "click to copy" popup the vanilla chat shows over a link.
     */
    private fun drawHoverTooltip(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        if (ChatBox.expansion < 0.5f || menu.visible) {
            return
        }

        val hover = styleAt(mouseX.toFloat(), mouseY.toFloat())?.hoverEvent

        if (hover is HoverEvent.ShowText) {
            graphics.setTooltipForNextFrame(hover.value(), mouseX, mouseY)
        }
    }

    /**
     * The style of the character under the cursor. Measuring a row costs a glyph width per character,
     * so the result is kept until the pointer moves.
     */
    private fun styleAt(x: Float, y: Float): Style? {
        if (x.toInt() == hoverX && y.toInt() == hoverY) {
            return hoverStyle
        }

        hoverX = x.toInt()
        hoverY = y.toInt()
        hoverStyle = ChatBox.styleAt(x, y)

        return hoverStyle
    }

    private fun Char.isWordPart(): Boolean = isLetterOrDigit() || this == '_'

    /** The other end of the selection. The EditBox keeps it in a private field. */
    private fun highlightOf(): Int {
        if (!::input.isInitialized) {
            return 0
        }

        HIGHLIGHT_POS?.let { field ->
            return (field.get(input) as? Int) ?: input.cursorPosition
        }

        // No field: the caret is at one end of the selected text, so find the end that fits.
        val selected = input.getHighlighted()
        val value = input.value
        val caret = input.cursorPosition.coerceIn(0, value.length)

        if (selected.isEmpty()) {
            return caret
        }

        val behind = caret >= selected.length && value.substring(caret - selected.length, caret) == selected

        return if (behind) caret - selected.length else (caret + selected.length).coerceAtMost(value.length)
    }

    companion object {
        // Minecraft counts mouse buttons from one: 1 left, 2 middle, 3 right.
        private val LEFT_BUTTON = InputConstants.MOUSE_BUTTON_LEFT
        private val RIGHT_BUTTON = InputConstants.MOUSE_BUTTON_RIGHT
        private const val HIT_RADIUS = 3f

        /** A player chat line starts with the name in angle brackets. */
        private val SENDER = Regex("^<([A-Za-z0-9_]{1,16})>")

        private val HIGHLIGHT_POS: java.lang.reflect.Field? = runCatching {
            EditBox::class.java.getDeclaredField("highlightPos").apply { isAccessible = true }
        }.getOrNull()

        private const val MIN_INPUT_WIDTH = 40

        /** The size and place of the Leave Bed button: bottom center, a little above the hotbar. */
        private const val BED_BUTTON_WIDTH = 200f
        private const val BED_BUTTON_HEIGHT = 20f
        private const val BED_BUTTON_TOP = 52

        /** The right click menu's look: solid black, with a lit row under the mouse. */
        private val MENU_BACKGROUND = Color4b(0, 0, 0, 255)
        private const val MENU_HOVER_ALPHA = 0.12f
        private const val MENU_HOVER_INSET = 2f
        private const val MENU_HOVER_RADIUS = 3f
        private const val ROW_MIN_HEIGHT = 9
        private const val MAX_LENGTH = 256
        private const val MAX_SUGGESTIONS = 10
        private const val SUGGESTION_ALPHA = 0.7f
        private const val SUGGESTION_OPEN = 0.8f
        private const val SUGGESTION_BAR_WIDTH = 3f
        private const val SUGGESTION_BAR_MARGIN = 2f
        private const val SUGGESTION_BAR_MIN_TRACK = 14f
        private const val SUGGESTION_BAR_MIN_THUMB = 10f

        /** The lit row under the mouse, and how much bigger its text grows. */
        private const val HOVER_ALPHA = 0.12f
        private const val HOVER_INSET = 2f
        private const val HOVER_RADIUS = 3f
        private const val HOVER_GROW = 0.06f
        private const val HOVER_SECONDS = 0.09f
        private const val HOVER_SETTLE = 0.01f

        /** A few pixels on each side of the bar still take a drag. */
        private const val SUGGESTION_BAR_GRAB = 2f

        /** The prefix of a client command. Such a line never goes to the server. */
        private const val CLIENT_PREFIX = "."
        private const val SUGGESTION_SCROLL_SECONDS = 0.12f
        private const val SUGGESTION_SCROLL_SETTLE = 0.01f
        private const val MAX_FRAME_NANOS = 100_000_000L
    }

}
