package dev.dominiklol.brokenportals.impl.mixin.compat.sable.phys;

import dev.ryanhcode.sable.physics.impl.rapier.RapierPhysicsPipeline;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(value = RapierPhysicsPipeline.class, remap = false)
public interface RapierPipelineAccess {
    @Invoker(value = "getSceneHandle", remap = false)
    long bp$sceneHandle();
}
