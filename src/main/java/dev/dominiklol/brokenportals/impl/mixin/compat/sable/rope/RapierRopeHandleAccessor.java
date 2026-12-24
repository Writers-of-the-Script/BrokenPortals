package dev.dominiklol.brokenportals.impl.mixin.compat.sable.rope;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(targets = "dev.ryanhcode.sable.physics.impl.rapier.rope.RapierRopeHandle", remap = false)
public interface RapierRopeHandleAccessor {
    @Accessor("handle")
    long bp$id();
}
