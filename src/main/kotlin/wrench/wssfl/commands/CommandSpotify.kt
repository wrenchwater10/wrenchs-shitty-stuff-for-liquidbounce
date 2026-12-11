package wrench.wssfl.commands

import com.mojang.brigadier.CommandDispatcher
import net.ccbluex.liquidbounce.features.command.CommandRegistrar
import net.ccbluex.liquidbounce.features.command.brigadier.ClientCommandSource
import net.ccbluex.liquidbounce.features.command.brigadier.literal
import net.ccbluex.liquidbounce.features.command.brigadier.register
import net.ccbluex.liquidbounce.utils.client.chat
import net.minecraft.ChatFormatting
import net.minecraft.network.chat.ClickEvent
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.Style
import wrench.wssfl.spotify.LyricsService
import wrench.wssfl.spotify.Track
import java.net.URI

/**
 * `.spotify lrclib link` prints the LRCLIB record the lyrics on the HUD come from, so the record can
 * be opened and checked in a browser. It only reads the worker snapshot; nothing is fetched here.
 */
object CommandSpotify : CommandRegistrar {

    override fun register(dispatcher: CommandDispatcher<ClientCommandSource>) {
        dispatcher.register("spotify") {
            exec {
                chat(hint("Usage: .spotify lrclib link"))
                1
            }

            literal("lrclib") {
                exec {
                    chat(hint("Usage: .spotify lrclib link - prints the LRCLIB link of the lyrics that are playing."))
                    1
                }

                literal("link") {
                    exec {
                        showLink()
                        1
                    }
                }
            }
        }
    }

    private fun showLink() {
        val snapshot = LyricsService.snapshot
        val track = snapshot.track

        if (track == null) {
            chat(hint("No Spotify song is playing."))
            return
        }

        val lyrics = snapshot.lyrics
        val link = lyrics?.link

        if (lyrics == null || link == null) {
            chat(hint("No LRCLIB lyrics for this song yet. Turn on SpotifyLyrics and wait a moment."))
            return
        }

        chat(
            Component.literal("LRCLIB for ").withStyle(ChatFormatting.GRAY)
                .append(Component.literal(songName(track)).withStyle(ChatFormatting.WHITE)),
        )
        chat(
            Component.literal(link).withStyle(
                Style.EMPTY
                    .withColor(ChatFormatting.AQUA)
                    .withUnderlined(true)
                    .withClickEvent(ClickEvent.OpenUrl(URI.create(link))),
            ),
        )
    }

    private fun songName(track: Track): String =
        if (track.artist.isBlank()) track.title else "${track.title} - ${track.artist}"

    private fun hint(text: String): Component = Component.literal(text).withStyle(ChatFormatting.GRAY)

}
