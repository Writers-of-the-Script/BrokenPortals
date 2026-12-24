package dev.dominiklol.brokenportals.impl.mixin.client.features.portal;

import com.mojang.blaze3d.platform.GlStateManager;
import dev.dominiklol.brokenportals.impl.client.compat.iris.IrisPassScissor;
import dev.dominiklol.brokenportals.impl.client.renderer.PortalClip;
import dev.dominiklol.brokenportals.impl.client.renderer.PortalGeometryInterpolation;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import java.util.List;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GlStateManager.class)
public abstract class GlStateManagerPortalClipMixin {

    @ModifyVariable(method = "glShaderSource", at = @At("HEAD"), argsOnly = true, ordinal = 0, remap = false)
    private static List<String> bp$interpolateTerrain(List<String> source) {
        return PortalGeometryInterpolation.patchTerrain(source);
    }

    @Inject(method = "_viewport", at = @At("TAIL"), remap = false)
    private static void bp$portalPassScissor(int x, int y, int width, int height, CallbackInfo ci) {
        IrisPassScissor.onViewport(x, y, width, height);
    }

    @Inject(method = "_glUseProgram", at = @At("TAIL"), remap = false)
    private static void bp$portalClip(int program, CallbackInfo ci) {
        PortalClip.onProgramBound(program);
    }
}