package dev.dominiklol.brokenportals.impl.mixin.compat.simulated.rope;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.simulated_team.simulated.content.blocks.rope.rope_connector.RopeConnectorBlockEntity;
import dev.simulated_team.simulated.content.blocks.rope.rope_winch.RopeWinchBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.AABB;
import dev.dominiklol.brokenportals.impl.client.compat.simulated.RopeSeamBounds;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = {RopeConnectorBlockEntity.class, RopeWinchBlockEntity.class}, remap = false)
public abstract class SimulatedRopeBoundsMixin {
    @ModifyReturnValue(method = "getRenderBoundingBox", at = @At("RETURN"))
    private AABB bp$portalExits(AABB box) {
        return RopeSeamBounds.extend((BlockEntity) (Object) this, box);
    }
}
