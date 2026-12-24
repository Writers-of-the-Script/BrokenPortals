package dev.dominiklol.brokenportals.impl.mixin.compat.iris;

import net.irisshaders.iris.uniforms.SystemTimeUniforms;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(value = SystemTimeUniforms.FrameCounter.class, remap = false)
public interface IrisFrameCounterAccessor {
    @Accessor("count")
    int bp$getCount();

    @Accessor("count")
    void bp$setCount(int count);
}
