package dev.dominiklol.brokenportals.impl.mixin.compat.sable;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.dominiklol.brokenportals.impl.far.FarChunkSender;
import dev.ryanhcode.sable.sublevel.system.SubLevelTrackingSystem;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import org.joml.Vector3dc;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = SubLevelTrackingSystem.class, remap = false)
public abstract class SubLevelTrackingRangeMixin {
    @ModifyReturnValue(method = "shouldLoad", at = @At("RETURN"))
    private boolean bp$seenThroughPortal(boolean inRange, Player player, Vector3dc entityPosition) {
        return inRange || player instanceof ServerPlayer viewer &&
            FarChunkSender.isWanted(viewer, Mth.floor(entityPosition.x()) >> 4, Mth.floor(entityPosition.z()) >> 4);
    }
}
