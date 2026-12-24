package dev.dominiklol.brokenportals.impl.mixin.compat.simulated.staff;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import dev.ryanhcode.sable.api.physics.PhysicsPipeline;
import dev.ryanhcode.sable.api.physics.PhysicsPipelineBody;
import dev.ryanhcode.sable.api.physics.constraint.PhysicsConstraintConfiguration;
import dev.ryanhcode.sable.api.physics.constraint.PhysicsConstraintHandle;
import dev.dominiklol.brokenportals.impl.compat.sable.StaffDims;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

import java.util.UUID;

@Mixin(targets = "dev.simulated_team.simulated.content.physics_staff.PhysicsStaffServerHandler$DragSession", remap = false)
public abstract class SimulatedStaffSessionPlayerMixin {
    @WrapOperation(
        method = "physicsTick",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerLevel;getPlayerByUUID(Ljava/util/UUID;)Lnet/minecraft/world/entity/player/Player;")
    )
    private Player bp$playerAnywhere(ServerLevel level, UUID id, Operation<Player> original) {
        Player p = original.call(level, id);
        return p != null ? p : StaffDims.player(level, id);
    }

    @Shadow
    public abstract void markForRemoval();

    @Unique
    private static boolean bp$warned;

    @WrapOperation(
        method = "attachConstraint",
        at = @At(value = "INVOKE", target = "Ldev/ryanhcode/sable/api/physics/PhysicsPipeline;addConstraint(Ldev/ryanhcode/sable/api/physics/PhysicsPipelineBody;Ldev/ryanhcode/sable/api/physics/PhysicsPipelineBody;Ldev/ryanhcode/sable/api/physics/constraint/PhysicsConstraintConfiguration;)Ldev/ryanhcode/sable/api/physics/constraint/PhysicsConstraintHandle;")
    )
    private PhysicsConstraintHandle bp$dropInvalidDrag(PhysicsPipeline pipeline, PhysicsPipelineBody bodyA, PhysicsPipelineBody bodyB,
                                                        PhysicsConstraintConfiguration<?> configuration, Operation<PhysicsConstraintHandle> original) {
        try {
            return original.call(pipeline, bodyA, bodyB, configuration);
        } catch (IllegalArgumentException e) {
            if (!bp$warned) {
                bp$warned = true;
                LoggerFactory.getLogger("Portal/StaffCarry").warn("Dropped a physics staff drag Sable refused (grab point off the ship's plot)", e);
            }
            this.markForRemoval();
            return null;
        }
    }
}
