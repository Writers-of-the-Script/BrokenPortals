package dev.dominiklol.brokenportals.impl.mixin.compat.sodium;

import net.caffeinemc.mods.sodium.client.gl.GlObject;
import net.caffeinemc.mods.sodium.client.gl.shader.GlProgram;
import dev.dominiklol.brokenportals.impl.client.renderer.PortalClip;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = GlProgram.class, remap = false)
public abstract class GlProgramPortalClipMixin {

    @Inject(method = "bind", at = @At("TAIL"))
    private void bp$portalClip(CallbackInfo ci) {
        PortalClip.onProgramBound(((GlObject) (Object) this).handle());
    }
}