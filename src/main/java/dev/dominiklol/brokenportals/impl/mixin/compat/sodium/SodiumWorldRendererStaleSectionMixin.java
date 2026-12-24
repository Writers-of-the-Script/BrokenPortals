package dev.dominiklol.brokenportals.impl.mixin.compat.sodium;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.logging.LogUtils;
import net.caffeinemc.mods.sodium.client.render.SodiumWorldRenderer;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSection;
import net.minecraft.world.level.block.entity.BlockEntity;
import dev.dominiklol.brokenportals.api.client.surface.PortalClientApi;
import dev.dominiklol.brokenportals.impl.client.crossdim.ClientDimensions;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = SodiumWorldRenderer.class, remap = false)
public abstract class SodiumWorldRendererStaleSectionMixin {
    @Unique
    private static boolean bp$logged = false;

    @WrapOperation(
        method = "renderBlockEntities*",
        at = @At(value = "INVOKE",
            target = "Lnet/caffeinemc/mods/sodium/client/render/chunk/RenderSection;getCulledBlockEntities()[Lnet/minecraft/world/level/block/entity/BlockEntity;")
    )
    private BlockEntity[] bp$skipStaleSection(RenderSection section, Operation<BlockEntity[]> original) {
        if (section != null) return original.call(section);
        if (!bp$logged) {
            bp$logged = true;
            LogUtils.getLogger().warn(
                "[portal] Sodium render list points at a removed section (renderingPortal={}, swapped={}, otherDim={})",
                PortalClientApi.isRenderingPortal(), ClientDimensions.isSwapped(), ClientDimensions.getInOtherDimension(),
                new Throwable("where"));
        }
        return null;
    }
}
