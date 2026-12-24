package dev.dominiklol.brokenportals.impl.mixin.compat.simulated.staff;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.simulated_team.simulated.content.physics_staff.PhysicsStaffServerHandler;
import dev.simulated_team.simulated.network.packets.physics_staff.PhysicsStaffDragPacket;
import foundry.veil.api.network.handler.ServerPacketContext;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import dev.dominiklol.brokenportals.impl.compat.sable.StaffDims;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

import org.joml.Quaterniondc;
import org.joml.Vector3dc;

import java.util.UUID;

@Mixin(value = PhysicsStaffDragPacket.class, remap = false)
public abstract class SimulatedStaffDragRouteMixin {
    @Shadow
    @Final
    private UUID subLevel;

    @WrapOperation(
        method = "handle",
        at = @At(value = "INVOKE", target = "Ldev/simulated_team/simulated/content/physics_staff/PhysicsStaffServerHandler;get(Lnet/minecraft/server/level/ServerLevel;)Ldev/simulated_team/simulated/content/physics_staff/PhysicsStaffServerHandler;")
    )
    private PhysicsStaffServerHandler bp$handlerOfShipLevel(ServerLevel level, Operation<PhysicsStaffServerHandler> original,
                                                             @Local(argsOnly = true) ServerPacketContext ctx) {
        ServerPlayer player = ctx.player();
        ServerLevel target = StaffDims.levelOf(player, level, this.subLevel);
        for (ServerLevel other : StaffDims.allLevels(player)) {
            if (other != target) original.call(other).stopDragging(player.getUUID());
        }
        return original.call(target);
    }

    @WrapOperation(
        method = "handle",
        at = @At(value = "INVOKE", target = "Ldev/simulated_team/simulated/content/physics_staff/PhysicsStaffServerHandler;drag(Ljava/util/UUID;Ljava/util/UUID;Lorg/joml/Vector3dc;Lorg/joml/Vector3dc;Lorg/joml/Quaterniondc;)V")
    )
    private void bp$dropStaleAnchor(PhysicsStaffServerHandler handler, UUID playerUUID, UUID subLevelUUID, Vector3dc globalAnchor, Vector3dc localAnchor,
                                     Quaterniondc orientation, Operation<Void> original, @Local(argsOnly = true) ServerPacketContext ctx) {
        ServerPlayer p = ctx.player();
        ServerLevel target = StaffDims.levelOf(p, p.serverLevel(), subLevelUUID);
        if (!StaffDims.anchorOnShip(target, subLevelUUID, localAnchor)) {
            handler.stopDragging(playerUUID);
            return;
        }
        original.call(handler, playerUUID, subLevelUUID, globalAnchor, localAnchor, orientation);
    }
}
