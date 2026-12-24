package dev.dominiklol.brokenportals.impl.mixin.compat.iris;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.dominiklol.brokenportals.impl.client.compat.iris.IrisPortalFrames;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LevelRenderer.class)
public abstract class IrisPortalEntitySkipMixin {
    @Inject(method = "renderEntity", at = @At("HEAD"), cancellable = true)
    private void bp$skipEntityInPortalFrame(Entity entity, double camX, double camY, double camZ, float partialTick,
                                            PoseStack pose, MultiBufferSource buffers, CallbackInfo ci) {
        if (IrisPortalFrames.getSkipEntities()
            || (IrisPortalFrames.getSkipSelf() && entity == Minecraft.getInstance().getCameraEntity())) {
            ci.cancel();
        }
    }
}