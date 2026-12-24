package dev.dominiklol.brokenportals.impl.mixin.client.features.portal;

import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.culling.Frustum;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(LevelRenderer.class)
public interface LevelRendererFrustumAccessor {
    @Accessor("cullingFrustum")
    Frustum bp$getCullingFrustum();

    @Accessor("cullingFrustum") void bp$setCullingFrustum(Frustum frustum);
}
