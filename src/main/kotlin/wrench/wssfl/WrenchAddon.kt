package wrench.wssfl

import net.ccbluex.liquidbounce.features.addon.LiquidBounceAddon
import net.ccbluex.liquidbounce.integration.theme.component.HudComponentManager
import wrench.wssfl.commands.CommandSpotify
import wrench.wssfl.hud.LyricsComponent
import wrench.wssfl.hud.NowPlayingComponent
import wrench.wssfl.modules.ModuleNowPlaying
import wrench.wssfl.modules.ModulePacketBurst
import wrench.wssfl.modules.ModuleSpotifyLyrics
import wrench.wssfl.spotify.LyricsService

/**
 * Entry point of the add-on, named under the `liquidbounce` entrypoint in `fabric.mod.json`.
 *
 * Name, version, authors and description are read from that same file - never declare them twice.
 */
class WrenchAddon : LiquidBounceAddon() {

    override val categories = listOf(WrenchCategories.BULLSHIT)

    override fun onInitialize() {
        logger.info("wrench's shitty stuff starting up")

        val lyrics = LyricsComponent()
        ModuleSpotifyLyrics.component = lyrics

        val nowPlaying = NowPlayingComponent()
        ModuleNowPlaying.component = nowPlaying

        HudComponentManager.register(lyrics)
        HudComponentManager.register(nowPlaying)
        // Makes the elements and their settings survive a restart.
        config(tree = mutableListOf(lyrics, nowPlaying))

        registerModules(ModulePacketBurst, ModuleSpotifyLyrics, ModuleNowPlaying)
        registerCommand(CommandSpotify)
    }

    override fun onStopping() {
        // No worker thread may outlive the client.
        LyricsService.shutdown()
    }

}
