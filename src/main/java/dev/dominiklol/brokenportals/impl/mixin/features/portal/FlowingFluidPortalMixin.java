package dev.dominiklol.brokenportals.impl.mixin.features.portal;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import dev.dominiklol.brokenportals.impl.server.PortalFluids;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(FlowingFluid.class)
public abstract class FlowingFluidPortalMixin {
    @Shadow
    protected abstract FluidState getNewLiquid(Level level, BlockPos pos, BlockState blockState);

    @Shadow
    protected abstract boolean canSpreadTo(
        BlockGetter level, BlockPos fromPos, BlockState fromBlockState, Direction direction,
        BlockPos toPos, BlockState toBlockState, FluidState toFluidState, Fluid fluid
    );

    @Shadow
    protected abstract void spreadTo(LevelAccessor level, BlockPos pos, BlockState blockState, Direction direction, FluidState fluidState);

    @Shadow
    protected abstract int getDropOff(LevelReader level);

    @Shadow
    private void spreadToSides(Level level, BlockPos pos, FluidState fluidState, BlockState blockState) {
        throw new AssertionError();
    }

    @Inject(method = "canPassThroughWall", at = @At("HEAD"), cancellable = true)
    private void bp$portalIsWall(
        Direction direction, BlockGetter getter, BlockPos pos, BlockState state, BlockPos spreadPos, BlockState spreadState,
        CallbackInfoReturnable<Boolean> cir
    ) {
        if (PortalFluids.isThrough()) return;
        if (getter instanceof Level level && !level.isClientSide() && PortalFluids.isPortalFace(level, pos, direction)) {
            cir.setReturnValue(false);
        }
    }

    @WrapOperation(
        method = "getNewLiquid",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/level/material/FlowingFluid;canPassThroughWall(Lnet/minecraft/core/Direction;Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;)Z"
        )
    )
    private boolean bp$openForLevel(
        FlowingFluid self, Direction direction, BlockGetter getter, BlockPos pos, BlockState state, BlockPos spreadPos,
        BlockState spreadState, Operation<Boolean> original
    ) {
        PortalFluids.beginThrough();
        try {
            return original.call(self, direction, getter, pos, state, spreadPos, spreadState);
        } finally {
            PortalFluids.endThrough();
        }
    }

    @WrapOperation(
        method = "getNewLiquid",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;getBlockState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/state/BlockState;")
    )
    private BlockState bp$neighbourThroughPortal(Level level, BlockPos at, Operation<BlockState> original, @Local(argsOnly = true) BlockPos pos) {
        if (!level.isClientSide()) {
            BlockState through = PortalFluids.neighborState(level, pos, at);
            if (through != null) return through;
        }
        return original.call(level, at);
    }

    @Inject(method = "spread", at = @At("HEAD"), cancellable = true)
    private void bp$fallThroughPortal(Level level, BlockPos pos, FluidState state, CallbackInfo ci) {
        if (state.isEmpty() || level.isClientSide()) return;
        PortalFluids.Link link = PortalFluids.spreadAcross(level, pos, Direction.DOWN);
        if (link == null) return;
        ci.cancel();
        BlockState here = level.getBlockState(pos);
        if (bp$spreadThrough(link, here)) {
            if (PortalFluids.sourceNeighbors(level, pos, state.getType()) >= 3) spreadToSides(level, pos, state, here);
        } else {
            spreadToSides(level, pos, state, here);
        }
    }

    @Inject(method = "spreadToSides", at = @At("TAIL"))
    private void bp$sideThroughPortal(Level level, BlockPos pos, FluidState fluidState, BlockState blockState, CallbackInfo ci) {
        if (level.isClientSide()) return;
        int amount = fluidState.getAmount() - getDropOff(level);
        if (fluidState.getValue(FlowingFluid.FALLING)) amount = 7;
        if (amount <= 0) return;
        for (Direction d : Direction.Plane.HORIZONTAL) {
            PortalFluids.Link link = PortalFluids.spreadAcross(level, pos, d);
            if (link != null) bp$spreadThrough(link, blockState);
        }
    }

    @Unique
    private boolean bp$spreadThrough(PortalFluids.Link link, BlockState fromState) {
        Level dl = link.level;
        BlockPos to = link.pos;
        Direction dir = link.dir;
        if (!dl.isLoaded(to)) return false;
        BlockState toState = dl.getBlockState(to);
        FluidState fluid = getNewLiquid(dl, to, toState);
        if (fluid.isEmpty()) return false;
        PortalFluids.beginThrough();
        try {
            if (!canSpreadTo(dl, to.relative(dir.getOpposite()), fromState, dir, to, toState, dl.getFluidState(to), fluid.getType())) {
                return false;
            }
            spreadTo(dl, to, toState, dir, fluid);
            return true;
        } finally {
            PortalFluids.endThrough();
        }
    }
}
