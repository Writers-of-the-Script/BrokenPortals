package dev.dominiklol.brokenportals.impl.mixin.features.portal;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.dominiklol.brokenportals.impl.phys.PortalCollision;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.CollisionGetter;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(CollisionGetter.class)
public interface CollisionGetterPortalMixin {
    @ModifyReturnValue(method = "getBlockCollisions", at = @At("RETURN"))
    private Iterable<VoxelShape> bp$includeDestinationBlocks(
        Iterable<VoxelShape> local, Entity entity, AABB query
    ) {
        CollisionGetter lv = (CollisionGetter) this;
        if (!(entity instanceof Player player) || player.level() != lv) return local;
        return PortalCollision.withDestinationBlocks(player, query, local);
    }
}
