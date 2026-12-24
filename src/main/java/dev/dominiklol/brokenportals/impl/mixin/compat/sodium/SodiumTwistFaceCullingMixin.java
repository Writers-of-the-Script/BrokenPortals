package dev.dominiklol.brokenportals.impl.mixin.compat.sodium;

import dev.dominiklol.brokenportals.impl.client.renderer.PortalGeometryInterpolation;
import net.caffeinemc.mods.sodium.client.model.quad.properties.ModelQuadFacing;
import net.caffeinemc.mods.sodium.client.render.chunk.DefaultChunkRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = DefaultChunkRenderer.class, remap = false)
public abstract class SodiumTwistFaceCullingMixin {
    @Inject(method = "getVisibleFaces", at = @At("HEAD"), cancellable = true)
    private static void bp$twistedFaces(int originX, int originY, int originZ, int chunkX, int chunkY, int chunkZ,
                                        CallbackInfoReturnable<Integer> cir) {
        if (PortalGeometryInterpolation.intersectsSection(chunkX, chunkY, chunkZ)) {
            cir.setReturnValue(ModelQuadFacing.ALL);
        }
    }
}
