package dev.dominiklol.brokenportals.impl.mixin.compat.iris;

import com.mojang.blaze3d.vertex.PoseStack;
import net.irisshaders.iris.shadows.ShadowMatrices;
import dev.dominiklol.brokenportals.impl.client.compat.iris.IrisShadowReuse;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = ShadowMatrices.class, remap = false)
public abstract class IrisShadowMatricesMixin {
    @Inject(method = "createModelViewMatrix", at = @At("TAIL"))
    private static void bp$reusedShadowMap(PoseStack target, float shadowAngle, float shadowIntervalSize,
                                            float sunPathRotation, double cameraX, double cameraY, double cameraZ,
                                            float nearPlane, float farPlane, CallbackInfo ci) {
        IrisShadowReuse.applyOverride(target);
    }
}
