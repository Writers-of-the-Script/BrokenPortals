package dev.dominiklol.brokenportals.impl.mixin.client.compat.entityculling;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.dominiklol.brokenportals.api.client.surface.PortalClientApi;
import dev.dominiklol.brokenportals.impl.client.compat.entityculling.PortalEntityVisibility;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(EntityRenderDispatcher.class)
public abstract class PortalEntityRenderMixin {

    @Inject(method = "render(Lnet/minecraft/world/entity/Entity;DDDFFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V",
            at = @At("HEAD"))
    private void bp$markPortalEntity(Entity entity, double x, double y, double z, float yaw,
                                     float partialTick, PoseStack pose, MultiBufferSource buffers,
                                     int light, CallbackInfo ci) {
        if (PortalClientApi.isRenderingPortal()) {
            ((PortalEntityVisibility) entity).bp$markPortalView();
        }
    }
}
