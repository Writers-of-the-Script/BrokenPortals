package dev.dominiklol.brokenportals.impl.mixin.client.features.portal;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.client.Camera;
import net.minecraft.world.phys.Vec3;
import dev.dominiklol.brokenportals.impl.client.camera.PortalCameraClip;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(Camera.class)
public class CameraPortalZoomMixin {
    @Shadow
    private Vec3 position;

    @Shadow
    @Final
    private Vector3f forwards;

    @ModifyReturnValue(method = "getMaxZoom", at = @At("RETURN"))
    private float bp$stopAtPortals(float zoom) {
        return PortalCameraClip.clamp(this.position, this.forwards, zoom);
    }
}
