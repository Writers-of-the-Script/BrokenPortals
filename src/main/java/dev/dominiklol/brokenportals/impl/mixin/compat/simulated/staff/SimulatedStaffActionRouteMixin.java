package dev.dominiklol.brokenportals.impl.mixin.compat.simulated.staff;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.simulated_team.simulated.content.physics_staff.PhysicsStaffServerHandler;
import dev.simulated_team.simulated.network.packets.physics_staff.PhysicsStaffActionPacket;
import foundry.veil.api.network.handler.PacketContext;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import dev.dominiklol.brokenportals.impl.compat.sable.StaffDims;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.UUID;

@Mixin(value = PhysicsStaffActionPacket.class, remap = false)
public abstract class SimulatedStaffActionRouteMixin {
    @WrapOperation(
        method = "handle",
        at = @At(value = "INVOKE", target = "Ldev/simulated_team/simulated/content/physics_staff/PhysicsStaffServerHandler;toggleLock(Ljava/util/UUID;)V")
    )
    private void bp$lockInShipLevel(PhysicsStaffServerHandler handler, UUID uuid, Operation<Void> original,
                                     @Local(argsOnly = true) PacketContext ctx) {
        if (ctx.player() instanceof ServerPlayer player && ctx.level() instanceof ServerLevel level) {
            ServerLevel target = StaffDims.levelOf(player, level, uuid);
            if (target != level) {
                original.call(PhysicsStaffServerHandler.get(target), uuid);
                return;
            }
        }
        original.call(handler, uuid);
    }

    @WrapOperation(
        method = "handle",
        at = @At(value = "INVOKE", target = "Ldev/simulated_team/simulated/content/physics_staff/PhysicsStaffServerHandler;stopDragging(Ljava/util/UUID;)V")
    )
    private void bp$stopEverywhere(PhysicsStaffServerHandler handler, UUID player, Operation<Void> original,
                                    @Local(argsOnly = true) PacketContext ctx) {
        original.call(handler, player);
        if (!(ctx.player() instanceof ServerPlayer sp)) return;
        for (ServerLevel level : StaffDims.allLevels(sp)) {
            PhysicsStaffServerHandler other = PhysicsStaffServerHandler.get(level);
            if (other != handler) original.call(other, player);
        }
    }
}
