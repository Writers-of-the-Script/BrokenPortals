package dev.dominiklol.brokenportals.impl.mixin.compat.sable;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.ryanhcode.sable.ActiveSableCompanion;
import dev.ryanhcode.sable.api.math.LevelReusedVectors;
import dev.ryanhcode.sable.companion.math.BoundingBox3dc;
import dev.ryanhcode.sable.companion.math.Pose3d;
import dev.ryanhcode.sable.companion.math.Pose3dc;
import dev.ryanhcode.sable.sublevel.SubLevel;
import dev.ryanhcode.sable.sublevel.entity_collision.SubLevelEntityCollision;
import dev.ryanhcode.sable.util.LevelAccelerator;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import dev.dominiklol.brokenportals.impl.compat.sable.StraddleEntities;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = SubLevelEntityCollision.class, remap = false)
public abstract class SubLevelEntityCollisionStraddleMixin {
    @WrapMethod(method = "collide")
    private static SubLevelEntityCollision.CollisionInfo bp$twoRuns(
        Entity entity, Vec3 collisionMotionMoj, Vec3 velocityMotionMoj, LevelReusedVectors sink,
        Operation<SubLevelEntityCollision.CollisionInfo> original
    ) {
        return StraddleEntities.collide(entity, collisionMotionMoj, velocityMotionMoj, (m, v) -> original.call(entity, m, v, sink));
    }

    @WrapOperation(
        method = "collide",
        at = @At(value = "INVOKE", target = "Ldev/ryanhcode/sable/ActiveSableCompanion;getAllIntersecting(Lnet/minecraft/world/level/Level;Ldev/ryanhcode/sable/companion/math/BoundingBox3dc;)Ljava/lang/Iterable;")
    )
    private static Iterable<SubLevel> bp$imagesOnly(ActiveSableCompanion helper, Level level, BoundingBox3dc bounds, Operation<Iterable<SubLevel>> original) {
        return StraddleEntities.intersecting(original.call(helper, level, bounds));
    }

    @WrapOperation(
        method = "collide",
        at = @At(value = "INVOKE", target = "Ldev/ryanhcode/sable/sublevel/SubLevel;logicalPose()Ldev/ryanhcode/sable/companion/math/Pose3d;")
    )
    private static Pose3d bp$imagePose(SubLevel sub, Operation<Pose3d> original) {
        return StraddleEntities.passPose(sub, original.call(sub));
    }

    @WrapOperation(
        method = "collide",
        at = @At(value = "INVOKE", target = "Ldev/ryanhcode/sable/sublevel/SubLevel;lastPose()Ldev/ryanhcode/sable/companion/math/Pose3dc;")
    )
    private static Pose3dc bp$imageLastPose(SubLevel sub, Operation<Pose3dc> original) {
        return StraddleEntities.passPose(sub, original.call(sub));
    }

    @WrapOperation(
        method = {"collide", "hasCollision"},
        at = @At(value = "INVOKE", target = "Ldev/ryanhcode/sable/util/LevelAccelerator;getBlockState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/state/BlockState;")
    )
    private static BlockState bp$thisSideOnly(LevelAccelerator accel, BlockPos pos, Operation<BlockState> original) {
        return StraddleEntities.filterBlock(pos, original.call(accel, pos));
    }
}
