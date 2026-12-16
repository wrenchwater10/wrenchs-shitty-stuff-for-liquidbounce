package wrench.wssfl.mixin;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.ChatComponent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import wrench.wssfl.chat.WrenchChat;

/**
 * Keeps the vanilla chat box off the screen while the WrenchChat module draws its own.
 *
 * Only drawing is cancelled. The chat component still collects every message, which is where the
 * add-on reads the history from.
 */
@Mixin(ChatComponent.class)
public class MixinChatComponent {

    @Inject(method = "extractRenderState", at = @At("HEAD"), cancellable = true)
    private void wssfl$hideVanillaChat(GuiGraphicsExtractor graphics, Font font, int tickCount, int mouseX,
                                       int mouseY, ChatComponent.DisplayMode mode, boolean focused,
                                       CallbackInfo callbackInfo) {
        if (WrenchChat.hidesVanillaChat()) {
            callbackInfo.cancel();
        }
    }

}
