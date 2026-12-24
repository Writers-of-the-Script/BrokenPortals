package dev.dominiklol.brokenportals.impl.mixin.compat.simulated.staff;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.simulated_team.simulated.content.physics_staff.PhysicsStaffRenderHandler;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.HitResult;
import dev.dominiklol.brokenportals.impl.client.compat.simulated.StaffPortalClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = PhysicsStaffRenderHandler.class, remap = false)
public abstract class SimulatedStaffHoverMixin {
    @WrapOperation(
        method = "updateHoverPos",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/player/LocalPlayer;pick(DFZ)Lnet/minecraft/world/phys/HitResult;")
    )
    private static HitResult bp$hoverThroughPortals(LocalPlayer player, double range, float partial, boolean fluids, Operation<HitResult> original) {
        HitResult vanilla = original.call(player, range, partial, fluids);
        return StaffPortalClient.pickForHover(player, range, partial, fluids, vanilla);
    }
}
