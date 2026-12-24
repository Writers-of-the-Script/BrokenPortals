package dev.dominiklol.brokenportals.impl.mixin.client.features.portal;

import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.client.renderer.block.LiquidBlockRenderer;
import net.minecraft.client.renderer.chunk.RenderChunkRegion;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.Level;
import dev.dominiklol.brokenportals.impl.client.renderer.PortalFluidsClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(LiquidBlockRenderer.class)
public abstract class LiquidBlockRendererPortalMixin {
    @Inject(method = "shouldRenderFace", at = @At("HEAD"), cancellable = true, require = 0)
    private static void bp$hidePortalFace(
        CallbackInfoReturnable<Boolean> cir,
        @Local(argsOnly = true) BlockAndTintGetter world, @Local(argsOnly = true) BlockPos pos, @Local(argsOnly = true) Direction side
    ) {
        Level level = world instanceof RenderChunkRegion region ? ((RenderChunkRegionAccessor) region).bp$getLevel()
            : world instanceof Level l ? l : null;
        if (PortalFluidsClient.hidesFace(level, pos, side)) cir.setReturnValue(false);
    }
}
