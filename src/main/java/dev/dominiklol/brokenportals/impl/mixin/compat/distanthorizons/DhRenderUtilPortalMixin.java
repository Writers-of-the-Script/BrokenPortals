package dev.dominiklol.brokenportals.impl.mixin.compat.distanthorizons;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.dominiklol.brokenportals.impl.client.compat.dh.DhPortalLods;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(targets = "com.seibel.distanthorizons.core.util.RenderUtil", remap = false)
public abstract class DhRenderUtilPortalMixin {

    @ModifyReturnValue(method = "getNearClipPlaneInBlocks", at = @At("RETURN"))
    private static float bp$portalClip(float blocks) {
        return DhPortalLods.isActive() ? blocks * DhPortalLods.clipScale : blocks;
    }
}
