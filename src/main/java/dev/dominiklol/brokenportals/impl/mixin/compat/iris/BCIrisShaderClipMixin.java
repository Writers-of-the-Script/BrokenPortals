package dev.dominiklol.brokenportals.impl.mixin.compat.iris;

import net.thebrokenscript.brokencore.impl.compat.iris.BCIrisShader;
import dev.dominiklol.brokenportals.impl.client.renderer.PortalClip;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = BCIrisShader.class, remap = false)
public abstract class BCIrisShaderClipMixin {
    @Inject(method = "setupState", at = @At("RETURN"))
    private void bp$portalClipOn(CallbackInfo ci) {
        if (PortalClip.isActive()) {
            PortalClip.onProgramBound(GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM));
        }
    }

    @Inject(method = "resetState", at = @At("HEAD"))
    private void bp$portalClipOff(CallbackInfo ci) {
        PortalClip.onProgramUnbound();
    }
}