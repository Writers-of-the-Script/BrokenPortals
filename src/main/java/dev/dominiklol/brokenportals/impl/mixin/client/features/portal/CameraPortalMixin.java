package dev.dominiklol.brokenportals.impl.mixin.client.features.portal;

import net.minecraft.client.Camera;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import dev.dominiklol.brokenportals.impl.client.camera.PortalCamera;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Camera.class)
public class CameraPortalMixin {
    @Inject(method = "setup", at = @At("TAIL"))
    private void bp$portalCamera(BlockGetter level, Entity entity, boolean detached, boolean thirdPersonReverse, float partialTick, CallbackInfo ci) {
        PortalCamera.adjust((Camera) (Object) this);
    }
}
