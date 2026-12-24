package dev.dominiklol.brokenportals.impl.mixin.compat.iris;

import net.irisshaders.iris.shadows.ShadowRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(value = ShadowRenderer.class, remap = false)
public interface IrisShadowRendererAccessor {
    @Accessor("intervalSize")
    float bp$getIntervalSize();

    @Accessor("packHasVoxelization")
    boolean bp$packHasVoxelization();
}
