package dev.dominiklol.brokenportals.impl.mixin.client.features.portal;

import net.minecraft.client.renderer.chunk.RenderChunkRegion;
import net.minecraft.world.level.Level;
import dev.dominiklol.brokenportals.impl.client.light.PortalLightLevel;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

@Mixin(RenderChunkRegion.class)
public abstract class RenderChunkRegionPortalLightMixin implements PortalLightLevel {
    @Shadow
    @Final
    protected Level level;

    @Override
    public Level bp$portalLevel() {
        return level;
    }
}
