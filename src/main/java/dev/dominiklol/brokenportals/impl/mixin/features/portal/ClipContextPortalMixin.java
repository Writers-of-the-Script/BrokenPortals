package dev.dominiklol.brokenportals.impl.mixin.features.portal;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.EntityCollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import dev.dominiklol.brokenportals.impl.phys.PortalCollision;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ClipContext.class)
public abstract class ClipContextPortalMixin {
    @Shadow @Final private ClipContext.Block block;
    @Shadow @Final private CollisionContext collisionContext;

    @ModifyReturnValue(method = "getBlockShape", at = @At("RETURN"))
    private VoxelShape bp$portalRayHole(VoxelShape shape, BlockState state, BlockGetter level, BlockPos pos) {
        if (shape.isEmpty() || block != ClipContext.Block.COLLIDER) return shape;
        if (!(collisionContext instanceof EntityCollisionContext ecc)) return shape;
        Entity entity = ecc.getEntity();
        if (!(entity instanceof Projectile)) return shape;
        ClipContext self = (ClipContext) (Object) this;
        return PortalCollision.rayShape(entity, pos, shape, self.getFrom(), self.getTo());
    }
}
