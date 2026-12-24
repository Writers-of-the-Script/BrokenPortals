package dev.dominiklol.brokenportals.impl.mixin.features.portal;

import dev.dominiklol.brokenportals.impl.crossdim.UntickedChunkBroadcast;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import dev.dominiklol.brokenportals.impl.server.PortalFluids;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Level.class)
public abstract class LevelPortalFluidMixin {
    @Inject(method = "updateNeighborsAt(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/Block;)V", at = @At("HEAD"))
    private void bp$notifyAcrossPortal(BlockPos pos, Block block, CallbackInfo ci) {
        Level self = (Level) (Object) this;
        if (!self.isClientSide()) PortalFluids.notifyAcross(self, pos);
    }

    @Inject(method = "setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;II)Z",
        at = @At("RETURN"))
    private void bp$sendUntickedChange(BlockPos pos, BlockState state, int flags, int recursionLeft,
                                       CallbackInfoReturnable<Boolean> cir) {
        if (!cir.getReturnValueZ() || (flags & 2) == 0) return;
        if ((Object) this instanceof ServerLevel level) UntickedChunkBroadcast.blockSet(level, pos);
    }
}
