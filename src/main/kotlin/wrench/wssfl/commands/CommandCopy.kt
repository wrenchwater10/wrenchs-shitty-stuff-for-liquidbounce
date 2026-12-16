package wrench.wssfl.commands

import com.mojang.brigadier.CommandDispatcher
import net.ccbluex.liquidbounce.features.command.CommandRegistrar
import net.ccbluex.liquidbounce.features.command.brigadier.ClientCommandSource
import net.ccbluex.liquidbounce.features.command.brigadier.literal
import net.ccbluex.liquidbounce.features.command.brigadier.register
import net.ccbluex.liquidbounce.utils.client.chat
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.network.chat.Component
import wrench.wssfl.chat.ChatBox
import wrench.wssfl.chat.WrenchChat
import wrench.wssfl.modules.ModuleWrenchChat

/**
 * `.copy chat` puts the chat lines the WrenchChat box shows on the clipboard.
 *
 * It reads the same history the box draws, so what you copy is what you see.
 */
object CommandCopy : CommandRegistrar {

    override fun register(dispatcher: CommandDispatcher<ClientCommandSource>) {
        dispatcher.register("copy") {
            exec {
                chat(hint("Usage: .copy chat - copies the chat lines that are on screen."))
                1
            }

            literal("chat") {
                exec {
                    copyChat()
                    1
                }
            }
        }
    }

    private fun copyChat() {
        val text = WrenchChat.visibleText(ModuleWrenchChat.component.chatMaxLines, ChatBox.scroll)

        if (text.isEmpty()) {
            chat(hint("The chat is empty, there is nothing to copy."))
            return
        }

        Minecraft.getInstance().keyboardHandler.setClipboard(text)

        val lines = text.count { it == '\n' } + 1
        chat(hint("Copied $lines chat line${if (lines == 1) "" else "s"} to the clipboard."))
    }

    private fun hint(text: String): Component = Component.literal(text).withStyle(ChatFormatting.GRAY)

}
