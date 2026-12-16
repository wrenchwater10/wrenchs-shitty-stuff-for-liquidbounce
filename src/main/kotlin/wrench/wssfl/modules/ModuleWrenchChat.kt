package wrench.wssfl.modules

import net.ccbluex.liquidbounce.event.EventManager
import net.ccbluex.liquidbounce.event.events.GameTickEvent
import net.ccbluex.liquidbounce.event.events.RefreshArrayListEvent
import net.ccbluex.liquidbounce.event.events.ScreenEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.ChatScreen
import net.minecraft.client.gui.screens.InBedChatScreen
import wrench.wssfl.WrenchAddon
import wrench.wssfl.WrenchCategories
import wrench.wssfl.chat.ChatBox
import wrench.wssfl.chat.WrenchChat
import wrench.wssfl.chat.WrenchChatScreen
import wrench.wssfl.hud.ChatHudComponent

/**
 * Replaces the vanilla chat with the add-on's own chat: a rounded box in the top left corner.
 *
 * Every chat screen the client tries to open is swapped for [WrenchChatScreen], so the chat key, the
 * slash key and click-to-chat all land in the same box. While the module is on, the mixin hides the
 * vanilla chat box and [ChatHudComponent] shows the history instead.
 */
object ModuleWrenchChat : ClientModule("Chat", WrenchCategories.BULLSHIT) {

    /** The rows the box falls back to after 20 seconds without the chat. */
    private val compactLines by int("CompactLines", 5, 1..30, "lines")

    /** The row count the small box shows. */
    val compactLineCount: Int get() = compactLines

    /**
     * The one chat box, created and registered by the add-on at start up.
     */
    lateinit var component: ChatHudComponent

    /** The box, or null for the short moment before the add-on builds it. */
    val box: ChatHudComponent?
        get() = if (::component.isInitialized) component else null

    /** The last settings of the box that were written to the file, and when that was. */
    private var savedSignature = 0
    private var savedNanos = 0L

    /**
     * The box settings are changed in the HUD editor, so a change is written to the file a moment
     * after it is made instead of on the next game exit.
     */
    @Suppress("unused")
    private val tickHandler = handler<GameTickEvent> {
        val chat = box ?: return@handler
        val signature = chat.settingsSignature()

        if (savedSignature == 0) {
            savedSignature = signature
            return@handler
        }

        if (signature == savedSignature) {
            return@handler
        }

        val now = System.nanoTime()

        // A slider sends a value for every pixel: one write a second is enough.
        if (savedNanos != 0L && now - savedNanos < SAVE_NANOS) {
            return@handler
        }

        savedSignature = signature
        savedNanos = now
        WrenchAddon.saveSettings()
    }

    @Suppress("unused")
    private val screenHandler = handler<ScreenEvent> { event ->
        if (!enabled) {
            return@handler
        }

        val screen = event.screen
        if (screen !is ChatScreen) {
            return@handler
        }

        // Keeps the draft or the slash the vanilla screen was opened with. Its input is not built
        // yet, so the field the text is stored in is read instead.
        val initial = initialText(screen)

        event.cancelEvent()
        // The bed screen of the client is swapped too, so it keeps its "Leave Bed" button.
        Minecraft.getInstance().gui.setScreen(WrenchChatScreen(initial, bed = screen is InBedChatScreen))
    }

    private fun initialText(screen: ChatScreen): String = runCatching {
        val field = ChatScreen::class.java.getDeclaredField("initial")
        field.isAccessible = true
        field.get(screen) as? String ?: ""
    }.getOrDefault("")

    override fun onEnabled() {
        component.enabled = true
        WrenchChat.setHiding(true)
        EventManager.callEvent(RefreshArrayListEvent)
    }

    override fun onDisabled() {
        component.enabled = false
        WrenchChat.setHiding(false)
        ChatBox.reset()

        if (Minecraft.getInstance().gui.screen() is WrenchChatScreen) {
            Minecraft.getInstance().gui.setScreen(null)
        }

        EventManager.callEvent(RefreshArrayListEvent)
    }

}

/** How long a changed setting waits before it is written, while a slider is still moving. */
private const val SAVE_NANOS = 1_000_000_000L
