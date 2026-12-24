package dev.dominiklol.brokenportals.impl.mixin.compat.iris;

import net.irisshaders.iris.targets.RenderTargets;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(value = RenderTargets.class, remap = false)
public interface IrisRenderTargetsAccessor {
    @Accessor("destroyed")
    boolean bp$isDestroyed();
}
