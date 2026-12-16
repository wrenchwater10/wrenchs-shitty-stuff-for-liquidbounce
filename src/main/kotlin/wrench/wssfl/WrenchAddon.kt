package wrench.wssfl

import net.ccbluex.liquidbounce.config.types.Config
import net.ccbluex.liquidbounce.features.addon.LiquidBounceAddon
import net.ccbluex.liquidbounce.integration.theme.component.HudComponentManager
import wrench.wssfl.commands.CommandCopy
import wrench.wssfl.commands.CommandSpec
import wrench.wssfl.commands.CommandSpotify
import wrench.wssfl.hud.ChatHudComponent
import wrench.wssfl.hud.LyricsComponent
import wrench.wssfl.hud.NowPlayingComponent
import wrench.wssfl.modules.ModuleNowPlaying
import wrench.wssfl.modules.ModulePacketBurst
import wrench.wssfl.modules.ModuleSpotifyLyrics
import wrench.wssfl.modules.ModuleWrenchChat
import wrench.wssfl.spec.Spectate
import wrench.wssfl.spec.SpectateSettings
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

        val chat = ChatHudComponent()
        ModuleWrenchChat.component = chat

        HudComponentManager.register(lyrics)
        HudComponentManager.register(nowPlaying)
        HudComponentManager.register(chat)
        // Makes the elements and their settings survive a restart.
        configTree = config(tree = mutableListOf(lyrics, nowPlaying, chat, SpectateSettings))

        registerModules(ModulePacketBurst, ModuleSpotifyLyrics, ModuleNowPlaying, ModuleWrenchChat)
        registerCommand(CommandSpotify)
        registerCommand(CommandCopy)
        registerCommand(CommandSpec)
    }

    override fun onStopping() {
        // No worker thread may outlive the client.
        LyricsService.shutdown()
        // Puts the view back if the client stops while `.spec` is watching.
        Spectate.stop()
    }

    companion object {
        private var configTree: Config? = null

        /**
         * Writes the add-on settings to their file now. The client reads its files again when you
         * join a world, so a change that is only in memory would go back to its old value there.
         */
        fun saveSettings() {
            val config = configTree ?: return

            runCatching { config.saveToDisk() }
        }
    }

}
