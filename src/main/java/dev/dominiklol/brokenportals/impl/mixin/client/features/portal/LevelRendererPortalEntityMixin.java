package dev.dominiklol.brokenportals.impl.mixin.client.features.portal;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.world.entity.Entity;
import dev.dominiklol.brokenportals.impl.client.handling.PortalEntityCrossing;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(LevelRenderer.class)
public abstract class LevelRendererPortalEntityMixin {
    @WrapMethod(method = "renderEntity")
    private void bp$drawAtEntrance(
        Entity entity, double camX, double camY, double camZ, float partialTick, PoseStack poseStack,
        MultiBufferSource bufferSource, Operation<Void> original
    ) {
        PortalEntityCrossing.render(entity, camX, camY, camZ, partialTick, poseStack,
            () -> original.call(entity, camX, camY, camZ, partialTick, poseStack, bufferSource));
    }

    @WrapOperation(
        method = "renderLevel",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/entity/EntityRenderDispatcher;shouldRender(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/client/renderer/culling/Frustum;DDD)Z"
        )
    )
    private boolean bp$keepCopiesVisible(
        EntityRenderDispatcher dispatcher, Entity entity, Frustum frustum, double camX, double camY, double camZ,
        Operation<Boolean> original
    ) {
        return original.call(dispatcher, entity, frustum, camX, camY, camZ) || PortalEntityCrossing.copyVisible(entity, frustum);
    }
}
