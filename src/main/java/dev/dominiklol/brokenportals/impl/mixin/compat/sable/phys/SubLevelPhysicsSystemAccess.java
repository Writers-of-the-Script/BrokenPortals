package dev.dominiklol.brokenportals.impl.mixin.compat.sable.phys;

import dev.ryanhcode.sable.api.physics.object.ArbitraryPhysicsObject;
import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;
import dev.ryanhcode.sable.sublevel.system.SubLevelPhysicsSystem;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

import java.util.Collection;

@Mixin(value = SubLevelPhysicsSystem.class, remap = false)
public interface SubLevelPhysicsSystemAccess {
    @Accessor(value = "currentSubstep", remap = false)
    void bp$setCurrentSubstep(int substep);

    @Accessor(value = "queuedWakeUps", remap = false)
    Collection<ArbitraryPhysicsObject> bp$queuedWakeUps();

    @Invoker(value = "updateAllPoses", remap = false)
    void bp$updateAllPoses(ServerSubLevelContainer container);
}
