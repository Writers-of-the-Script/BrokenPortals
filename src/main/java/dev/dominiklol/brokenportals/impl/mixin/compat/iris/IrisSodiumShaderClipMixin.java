package dev.dominiklol.brokenportals.impl.mixin.compat.iris;

import net.irisshaders.iris.pipeline.programs.SodiumShader;
import dev.dominiklol.brokenportals.impl.client.renderer.PortalClip;
import dev.dominiklol.brokenportals.impl.client.renderer.PortalGeometryInterpolation;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = SodiumShader.class, remap = false)
public abstract class IrisSodiumShaderClipMixin {

    @Inject(method = "setupState", at = @At("RETURN"))
    private void bp$portalClipOn(CallbackInfo ci) {
        if (!PortalClip.isActive() && !PortalGeometryInterpolation.isActive()) return;
        int program = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        if (PortalClip.isActive()) PortalClip.onProgramBound(program);
        PortalGeometryInterpolation.onShaderApplied(program);
    }

    @Inject(method = "resetState", at = @At("HEAD"))
    private void bp$portalClipOff(CallbackInfo ci) {
        PortalClip.onProgramUnbound();
    }
}
