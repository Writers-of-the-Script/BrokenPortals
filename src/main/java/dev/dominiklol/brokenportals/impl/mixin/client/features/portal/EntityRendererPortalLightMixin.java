package dev.dominiklol.brokenportals.impl.mixin.client.features.portal;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import dev.dominiklol.brokenportals.impl.client.light.PortalLight;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(EntityRenderer.class)
public abstract class EntityRendererPortalLightMixin {
    @ModifyReturnValue(method = "getBlockLightLevel", at = @At("RETURN"))
    private int bp$portalBlockLight(int light, Entity entity, BlockPos pos) {
        return PortalLight.blockAt(entity.level(), pos, light);
    }

    @ModifyReturnValue(method = "getSkyLightLevel", at = @At("RETURN"))
    private int bp$portalSkyLight(int light, Entity entity, BlockPos pos) {
        return PortalLight.skyAt(entity.level(), pos, light);
    }
}
