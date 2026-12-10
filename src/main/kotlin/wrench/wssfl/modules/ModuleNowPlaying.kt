package wrench.wssfl.modules

import net.ccbluex.liquidbounce.event.EventManager
import net.ccbluex.liquidbounce.event.events.RefreshArrayListEvent
import net.ccbluex.liquidbounce.features.module.ClientModule
import wrench.wssfl.WrenchCategories
import wrench.wssfl.hud.NowPlayingComponent
import wrench.wssfl.spotify.LyricsService

/**
 * The on/off switch of the Now Playing card.
 *
 * Enabling it shows the card and asks the shared worker for album covers, disabling hides it and
 * releases the worker again. The lyrics HUD keeps its own reference, so the worker stops only when
 * both are off.
 */
object ModuleNowPlaying : ClientModule("NowPlaying", WrenchCategories.BULLSHIT) {

    /**
     * The card, created and registered by the add-on at start up.
     */
    lateinit var component: NowPlayingComponent

    override fun onEnabled() {
        component.enabled = true
        LyricsService.acquire(art = true, lyrics = false)
        EventManager.callEvent(RefreshArrayListEvent)
    }

    override fun onDisabled() {
        component.enabled = false
        LyricsService.release(art = true, lyrics = false)
        EventManager.callEvent(RefreshArrayListEvent)
    }

}
