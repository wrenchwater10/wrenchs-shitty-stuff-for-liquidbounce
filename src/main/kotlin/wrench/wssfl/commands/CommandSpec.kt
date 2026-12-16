package wrench.wssfl.commands

import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.arguments.StringArgumentType
import net.ccbluex.liquidbounce.features.command.CommandRegistrar
import net.ccbluex.liquidbounce.features.command.brigadier.ClientCommandSource
import net.ccbluex.liquidbounce.features.command.brigadier.argument
import net.ccbluex.liquidbounce.features.command.brigadier.literal
import net.ccbluex.liquidbounce.features.command.brigadier.register
import net.ccbluex.liquidbounce.features.command.brigadier.suggestions
import net.ccbluex.liquidbounce.utils.client.chat
import net.minecraft.ChatFormatting
import net.minecraft.network.chat.ClickEvent
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.Style
import wrench.wssfl.WrenchAddon
import wrench.wssfl.spec.Spectate
import wrench.wssfl.spec.SpectateSettings

/**
 * `.spec <player>` watches a player from the outside, a few blocks behind their eyes.
 *
 * The list that opens after `.spec ` holds the players close enough to watch, nearest first.
 */
object CommandSpec : CommandRegistrar {

    override fun register(dispatcher: CommandDispatcher<ClientCommandSource>) {
        val node = dispatcher.register("spec") {
            exec {
                hint("Usage: .spec <player> - watch a player from the outside.")
                1
            }

            literal("stop") {
                exec {
                    val name = Spectate.stop()

                    if (name == null) {
                        hint("You are not watching anyone.")
                    } else {
                        hint("Stopped watching $name.")
                    }

                    1
                }
            }

            literal("settings") {
                exec {
                    showSettings()
                    1
                }

                literal("stopnear") {
                    exec {
                        SpectateSettings.toggleStopNear()
                        WrenchAddon.saveSettings()
                        showSettings()
                        1
                    }
                }
            }
        }

        node.addChild(
            argument("player", StringArgumentType.word())
                .suggests(suggestions { Spectate.nearbyNames() })
                .executes {
                    hint(Spectate.start(it.getArgument("player", String::class.java)))
                    1
                }
                .build(),
        )
    }

    private fun showSettings() {
        chat(hint("Spectate settings:"))
        chat(
            Component.literal("StopNear: ").withStyle(ChatFormatting.GRAY)
                .append(
                    Component.literal(if (SpectateSettings.stopNear) "on" else "off").withStyle(
                        Style.EMPTY
                            .withColor(if (SpectateSettings.stopNear) ChatFormatting.GREEN else ChatFormatting.RED)
                            .withClickEvent(ClickEvent.RunCommand(".spec settings stopnear")),
                    ),
                )
                .append(Component.literal(" (click to change)").withStyle(ChatFormatting.DARK_GRAY)),
        )
        chat(
            hint(
                "When it is on, spectating stops as soon as another player comes within " +
                    "${SpectateSettings.CLOSE_RANGE.toInt()} blocks of you.",
            ),
        )
    }

    private fun hint(text: String): Component = Component.literal(text).withStyle(ChatFormatting.GRAY)

}
