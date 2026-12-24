package dev.dominiklol.brokenportals.impl.mixin.compat.lithium;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.caffeinemc.mods.lithium.common.entity.movement.ChunkAwareBlockCollisionSweeper;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.EntityCollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import dev.dominiklol.brokenportals.impl.phys.PortalCollision;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = ChunkAwareBlockCollisionSweeper.class, remap = false)
public abstract class LithiumCollisionSweeperPortalMixin {
    @Shadow
    @Final
    private AABB box;

    @WrapOperation(
        method = "computeNext()Lnet/minecraft/world/phys/shapes/VoxelShape;",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/level/block/state/BlockState;getCollisionShape(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/phys/shapes/CollisionContext;)Lnet/minecraft/world/phys/shapes/VoxelShape;"
        )
    )
    private VoxelShape bp$portalPassThrough(
        BlockState state, BlockGetter getter, BlockPos pos, CollisionContext context, Operation<VoxelShape> original
    ) {
        VoxelShape shape = original.call(state, getter, pos, context);
        if (shape.isEmpty() || !(context instanceof EntityCollisionContext ec)) return shape;
        Entity entity = ec.getEntity();
        if (entity == null) return shape;
        return PortalCollision.collisionShape(entity, pos, shape, this.box);
    }
}
