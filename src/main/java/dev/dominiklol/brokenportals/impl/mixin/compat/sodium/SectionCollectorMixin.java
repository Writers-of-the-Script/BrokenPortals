package dev.dominiklol.brokenportals.impl.mixin.compat.sodium;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.caffeinemc.mods.sodium.client.render.chunk.lists.ChunkRenderList;
import net.caffeinemc.mods.sodium.client.render.chunk.lists.SectionCollector;
import net.caffeinemc.mods.sodium.client.render.chunk.region.RenderRegion;
import dev.dominiklol.brokenportals.impl.client.compat.sodium.PortalCollectorFlag;
import dev.dominiklol.brokenportals.impl.client.compat.sodium.SodiumPortalLists;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = SectionCollector.class, remap = false)
public abstract class SectionCollectorMixin implements PortalCollectorFlag {
    @Unique
    private volatile boolean bp$portal;

    @Override
    public void bp$setPortal(boolean portal) {
        this.bp$portal = portal;
    }

    @Override
    public boolean bp$isPortal() {
        return this.bp$portal;
    }

    @WrapOperation(
        method = "*",
        at = @At(
            value = "INVOKE",
            target = "Lnet/caffeinemc/mods/sodium/client/render/chunk/region/RenderRegion;getRenderList()Lnet/caffeinemc/mods/sodium/client/render/chunk/lists/ChunkRenderList;"
        ),
        require = 1
    )
    private ChunkRenderList bp$portalRenderList(RenderRegion region, Operation<ChunkRenderList> original) {
        if (!this.bp$portal) return original.call(region);
        return SodiumPortalLists.listFor(region);
    }
}