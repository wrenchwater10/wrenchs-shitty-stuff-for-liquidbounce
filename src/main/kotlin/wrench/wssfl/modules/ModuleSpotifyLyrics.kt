package wrench.wssfl.modules

import net.ccbluex.liquidbounce.event.EventManager
import net.ccbluex.liquidbounce.event.events.RefreshArrayListEvent
import net.ccbluex.liquidbounce.features.module.ClientModule
import wrench.wssfl.WrenchCategories
import wrench.wssfl.hud.LyricsComponent
import wrench.wssfl.spotify.LyricsService

/**
 * The on/off switch of the Spotify lyrics HUD element.
 *
 * Enabling it starts the shared worker and shows the element, disabling stops both.
 */
object ModuleSpotifyLyrics : ClientModule("SpotifyLyrics", WrenchCategories.BULLSHIT) {

    /**
     * The element, created and registered by the add-on at start up.
     */
    lateinit var component: LyricsComponent

    override val tag: String?
        get() = LyricsService.snapshot.status.takeIf { it.isNotEmpty() }

    override fun onEnabled() {
        component.enabled = true
        LyricsService.acquire()
        EventManager.callEvent(RefreshArrayListEvent)
    }

    override fun onDisabled() {
        component.enabled = false
        LyricsService.release()
        EventManager.callEvent(RefreshArrayListEvent)
    }

}
