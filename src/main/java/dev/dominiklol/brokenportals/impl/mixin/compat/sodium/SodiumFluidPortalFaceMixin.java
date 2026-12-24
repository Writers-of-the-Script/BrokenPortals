package dev.dominiklol.brokenportals.impl.mixin.compat.sodium;

import net.caffeinemc.mods.sodium.client.render.chunk.compile.pipeline.DefaultFluidRenderer;
import net.caffeinemc.mods.sodium.client.world.LevelSlice;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import dev.dominiklol.brokenportals.impl.client.renderer.PortalFluidsClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = DefaultFluidRenderer.class, remap = false)
public abstract class SodiumFluidPortalFaceMixin {
    @Inject(method = "isFullBlockFluidOccluded", at = @At("HEAD"), cancellable = true)
    private void bp$hidePortalFace(
        BlockAndTintGetter world, BlockPos pos, Direction dir, BlockState blockState, FluidState fluid,
        CallbackInfoReturnable<Boolean> cir
    ) {
        Level level = world instanceof LevelSlice slice ? ((LevelSliceAccessor) (Object) slice).bp$getLevel()
            : world instanceof Level l ? l : null;
        if (PortalFluidsClient.hidesFace(level, pos, dir)) cir.setReturnValue(true);
    }
}
