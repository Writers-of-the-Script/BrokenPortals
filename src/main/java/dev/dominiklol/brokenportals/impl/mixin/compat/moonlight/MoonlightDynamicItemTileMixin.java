package dev.dominiklol.brokenportals.impl.mixin.compat.moonlight;

import dev.dominiklol.brokenportals.api.client.surface.PortalClientApi;
import net.mehvahdjukaar.moonlight.api.block.DynamicRenderedItemDisplayTile;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = DynamicRenderedItemDisplayTile.class, remap = false)
public abstract class MoonlightDynamicItemTileMixin {
    @Shadow(remap = false)
    private boolean isFancy;

    @Inject(method = "shouldRenderFancy()Z", at = @At("HEAD"), cancellable = true, remap = false)
    private void bp$keepStateInPortals(CallbackInfoReturnable<Boolean> cir) {
        if (PortalClientApi.isRenderingPortal()) cir.setReturnValue(isFancy);
    }
}