package dev.dominiklol.brokenportals.impl.mixin.compat.simulated.assembly;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity;
import dev.simulated_team.simulated.index.SimTags;
import dev.simulated_team.simulated.util.assembly.SimAssemblyContraption;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = SimAssemblyContraption.class, remap = false)
public abstract class SimulatedAssemblyControllerMixin {
    @ModifyReturnValue(method = "movementAllowed", at = @At("RETURN"))
    private boolean bp$moveController(boolean allowed, BlockState state, Level world, BlockPos pos) {
        if (allowed || state.is(SimTags.Blocks.NON_MOVABLE)) return allowed;
        return world.getBlockEntity(pos) instanceof PortalControllerBlockEntity portal && !portal.isGunPortal();
    }
}
