package dev.dominiklol.brokenportals.impl.mixin.client.features.portal;

import net.minecraft.client.renderer.RenderStateShard;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(RenderStateShard.class)
public interface RenderStateShardAccessor {
    @Accessor("PARTICLES_TARGET")
    static RenderStateShard.OutputStateShard bp$particlesTarget() {
        throw new AssertionError("implemented by mixin");
    }

    @Accessor("WEATHER_TARGET")
    static RenderStateShard.OutputStateShard bp$weatherTarget() {
        throw new AssertionError("implemented by mixin");
    }
}
