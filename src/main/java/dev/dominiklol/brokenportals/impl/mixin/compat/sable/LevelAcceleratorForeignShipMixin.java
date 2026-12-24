package dev.dominiklol.brokenportals.impl.mixin.compat.sable;

import dev.ryanhcode.sable.util.LevelAccelerator;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import dev.dominiklol.brokenportals.impl.compat.sable.StraddleEntities;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = LevelAccelerator.class, remap = false)
public abstract class LevelAcceleratorForeignShipMixin {
    @Inject(method = "getBlockState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/state/BlockState;",
        at = @At("HEAD"), cancellable = true)
    private void bp$foreignShip(BlockPos pos, CallbackInfoReturnable<BlockState> cir) {
        BlockState state = StraddleEntities.foreignBlock(pos);
        if (state != null) cir.setReturnValue(state);
    }
}
