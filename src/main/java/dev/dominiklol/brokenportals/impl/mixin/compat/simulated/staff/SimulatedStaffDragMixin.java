package dev.dominiklol.brokenportals.impl.mixin.compat.simulated.staff;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.dominiklol.brokenportals.impl.compat.sable.SubLevelStraddle;
import dev.dominiklol.brokenportals.impl.compat.simulated.SubLevelStaffCarry;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Vector3d;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

import java.util.UUID;

@Mixin(targets = "dev.simulated_team.simulated.content.physics_staff.PhysicsStaffServerHandler$DragSession", remap = false)
public abstract class SimulatedStaffDragMixin {
    @Shadow
    @Final
    private UUID playerUUID;

    @Shadow
    @Final
    private ServerSubLevel subLevel;

    @Shadow
    @Final
    private Vector3d playerRelativeGoal;

    @Shadow
    @Final
    private Vector3d plotAnchor;

    @ModifyArg(
        method = "attachConstraint",
        at = @At(
            value = "INVOKE",
            target = "Ldev/ryanhcode/sable/api/physics/constraint/FreeConstraintConfiguration;<init>(Lorg/joml/Vector3dc;Lorg/joml/Vector3dc;Lorg/joml/Quaterniondc;)V"
        ),
        index = 2
    )
    private Quaterniondc bp$orientationThroughPortals(Quaterniondc orientation) {
        SubLevelStraddle.Mapping m = SubLevelStaffCarry.mappingFor(this.playerUUID, this.subLevel, this.playerRelativeGoal, this.plotAnchor);
        return m == null ? orientation : SubLevelStaffCarry.mapOrientation(m, orientation);
    }

    @WrapOperation(
        method = "physicsTick",
        at = @At(value = "INVOKE", target = "Lorg/joml/Quaterniond;transformInverse(Lorg/joml/Vector3d;)Lorg/joml/Vector3d;")
    )
    private Vector3d bp$goalThroughPortals(Quaterniond orientation, Vector3d goal, Operation<Vector3d> original) {
        SubLevelStraddle.Mapping m = SubLevelStaffCarry.mappingFor(this.playerUUID, this.subLevel, this.playerRelativeGoal, this.plotAnchor);
        if (m == null) return original.call(orientation, goal);
        SubLevelStaffCarry.mapPoint(m, goal);
        return original.call(SubLevelStaffCarry.mapOrientation(m, orientation), goal);
    }
}
