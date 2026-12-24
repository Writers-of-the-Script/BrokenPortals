package dev.dominiklol.brokenportals.impl.mixin.compat.simulated.rope;

import dev.ryanhcode.sable.api.physics.object.rope.RopePhysicsObject;
import dev.simulated_team.simulated.content.blocks.rope.strand.server.ServerRopeStrand;
import net.minecraft.server.level.ServerLevel;
import dev.dominiklol.brokenportals.impl.compat.simulated.RopeSeams;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = ServerRopeStrand.class, remap = false)
public abstract class SimulatedRopeDirectLinkMixin {
    @Shadow
    public abstract void removeConstraints();

    @Inject(method = "reattachConstraints", at = @At("HEAD"), cancellable = true)
    private void bp$noDirectLinkWhileSeamed(ServerLevel level, CallbackInfo ci) {
        if (RopeSeams.isSeamed(level, (RopePhysicsObject) (Object) this)) {
            this.removeConstraints();
            ci.cancel();
        }
    }
}
