package wrench.wssfl.mixin;

import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import wrench.wssfl.spec.Spectate;

/**
 * Gives the mouse movement to the `.spec` camera instead of your head.
 *
 * The game collects the movement of the mouse and turns your player with it. While a player is
 * watched, that turn is cancelled and the same movement turns the camera, so other players see your
 * head stay still. With a screen open the mouse is not grabbed, so the game keeps the movement.
 */
@Mixin(MouseHandler.class)
public class MixinMouseHandler {

    @Shadow
    private double accumulatedDX;

    @Shadow
    private double accumulatedDY;

    @Inject(method = "handleAccumulatedMovement", at = @At("HEAD"), cancellable = true)
    private void wssfl$spectateLook(CallbackInfo callbackInfo) {
        if (!Spectate.INSTANCE.getActive()) {
            return;
        }

        if (!Minecraft.getInstance().mouseHandler.isMouseGrabbed()) {
            return;
        }

        double dx = this.accumulatedDX;
        double dy = this.accumulatedDY;

        if (dx == 0.0 && dy == 0.0) {
            return;
        }

        // The game clears these at the end of the method, which the cancel skips.
        this.accumulatedDX = 0.0;
        this.accumulatedDY = 0.0;

        Spectate.INSTANCE.turn(dx, dy);
        callbackInfo.cancel();
    }

}
