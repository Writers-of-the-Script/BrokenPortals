package dev.dominiklol.brokenportals.impl.mixin.compat.moonlight;

import dev.dominiklol.brokenportals.api.client.surface.PortalClientApi;
import net.mehvahdjukaar.moonlight.api.block.DynamicRenderedBlockTile;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = DynamicRenderedBlockTile.class, remap = false)
public abstract class MoonlightDynamicTileMixin {
    @Shadow(remap = false)
    private boolean isFancy;

    @Inject(method = "shouldRenderFancy(Lnet/minecraft/world/phys/Vec3;)Z", at = @At("HEAD"), cancellable = true,
        remap = false)
    private void bp$keepStateInPortals(Vec3 cameraPos, CallbackInfoReturnable<Boolean> cir) {
        if (PortalClientApi.isRenderingPortal()) cir.setReturnValue(isFancy);
    }
}
