package dev.dominiklol.brokenportals.impl.mixin.compat.sable.rope;

import dev.ryanhcode.sable.api.physics.object.rope.RopeHandle;
import dev.ryanhcode.sable.api.physics.object.rope.RopePhysicsObject;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(value = RopePhysicsObject.class, remap = false)
public interface RopePhysicsObjectAccessor {
    @Accessor("handle")
    RopeHandle bp$getHandle();
}
