package wrench.wssfl.mixin;

import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import wrench.wssfl.spec.Spectate;

/**
 * Puts the camera around the player `.spec` watches.
 *
 * The injection is right after the camera is lined up with your player and before the culling
 * frustum, the field of view and the projection are built from it, so everything that is drawn
 * uses the new place instead of your own head.
 */
@Mixin(Camera.class)
public abstract class MixinCamera {

    private final double[] wssfl$camera = new double[5];

    @Shadow
    protected abstract void setPosition(double x, double y, double z);

    @Shadow
    protected abstract void setRotation(float yaw, float pitch);

    @Shadow
    public abstract float getCameraEntityPartialTicks(DeltaTracker tracker);

    @Inject(method = "update", at = @At(value = "INVOKE", shift = At.Shift.AFTER,
            target = "Lnet/minecraft/client/Camera;alignWithEntity(F)V"))
    private void wssfl$spectateCamera(DeltaTracker tracker, CallbackInfo callbackInfo) {
        if (Spectate.INSTANCE.moveCamera(this.getCameraEntityPartialTicks(tracker), this.wssfl$camera)) {
            this.setPosition(this.wssfl$camera[0], this.wssfl$camera[1], this.wssfl$camera[2]);
            this.setRotation((float) this.wssfl$camera[3], (float) this.wssfl$camera[4]);
        }
    }

}
