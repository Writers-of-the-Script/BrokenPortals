package dev.dominiklol.brokenportals.impl.mixin.client.features.portal;

import net.minecraft.client.renderer.ShaderInstance;
import dev.dominiklol.brokenportals.impl.client.renderer.PortalClip;
import dev.dominiklol.brokenportals.impl.client.renderer.PortalGeometryInterpolation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ShaderInstance.class)
public abstract class ShaderInstancePortalClipMixin {
    @Inject(method = "apply", at = @At("TAIL"))
    private void bp$interpolateTerrain(CallbackInfo ci) {
        PortalGeometryInterpolation.onShaderApplied(((ShaderInstance) (Object) this).getId());
    }

    @Inject(method = "clear", at = @At("HEAD"))
    private void bp$portalClipOff(CallbackInfo ci) {
        PortalClip.onProgramUnbound();
    }
}
