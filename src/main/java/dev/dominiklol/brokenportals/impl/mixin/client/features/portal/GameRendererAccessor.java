package dev.dominiklol.brokenportals.impl.mixin.client.features.portal;

import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(GameRenderer.class)
public interface GameRendererAccessor {
    @Accessor("renderDistance")
    float bp$getRenderDistance();

    @Accessor("renderDistance")
    void bp$setRenderDistance(float value);

    @Accessor("renderHand")
    boolean bp$getRenderHand();

    @Accessor("renderHand")
    void bp$setRenderHand(boolean value);
}
