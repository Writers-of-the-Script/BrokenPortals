package dev.dominiklol.brokenportals.impl.mixin.compat.simulated.staff;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.ryanhcode.sable.companion.math.Pose3dc;
import dev.simulated_team.simulated.content.physics_staff.PhysicsStaffItemRenderer;
import net.minecraft.client.Minecraft;
import dev.dominiklol.brokenportals.impl.client.compat.simulated.StaffPortalClient;
import org.joml.Vector3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = PhysicsStaffItemRenderer.class, remap = false)
public abstract class SimulatedStaffAimMixin {
    @WrapOperation(
        method = "render",
        at = @At(value = "INVOKE", target = "Ldev/ryanhcode/sable/companion/math/Pose3dc;transformPosition(Lorg/joml/Vector3d;)Lorg/joml/Vector3d;")
    )
    private Vector3d bp$aimThroughPortals(Pose3dc pose, Vector3d local, Operation<Vector3d> original) {
        Vector3d world = original.call(pose, local);
        var player = Minecraft.getInstance().player;
        return player == null ? world : StaffPortalClient.seenFrom(player.getUUID(), world);
    }
}
