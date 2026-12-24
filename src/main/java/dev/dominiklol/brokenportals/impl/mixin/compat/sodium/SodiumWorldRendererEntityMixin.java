package dev.dominiklol.brokenportals.impl.mixin.compat.sodium;

import net.caffeinemc.mods.sodium.client.render.SodiumWorldRenderer;
import dev.dominiklol.brokenportals.api.client.surface.PortalClientApi;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = SodiumWorldRenderer.class, remap = false)
public abstract class SodiumWorldRendererEntityMixin {
    @Inject(method = "isEntityVisible", at = @At("HEAD"), cancellable = true)
    private void bp$portalEntities(CallbackInfoReturnable<Boolean> cir) {
        if (PortalClientApi.isRenderingPortal()) cir.setReturnValue(true);
    }
}
