package dev.dominiklol.brokenportals.impl.mixin.client.features.portal;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.renderer.GameRenderer;
import dev.dominiklol.brokenportals.impl.client.camera.PortalCamera;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
public abstract class GameRendererBobPortalMixin {
    @Inject(method = "renderLevel", at = @At("HEAD"))
    private void bp$openCameraBob(DeltaTracker deltaTracker, CallbackInfo ci) {
        PortalCamera.cameraBobWindow = true;
    }

    @Inject(method = "renderLevel", at = @At("RETURN"))
    private void bp$closeCameraBob(DeltaTracker deltaTracker, CallbackInfo ci) {
        PortalCamera.cameraBobWindow = false;
    }

    @WrapOperation(
        method = "bobView",
        at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vertex/PoseStack;translate(FFF)V")
    )
    private void bp$fadeBobNearPortals(PoseStack stack, float x, float y, float z, Operation<Void> original) {
        if (!PortalCamera.cameraBobWindow) {
            original.call(stack, x, y, z);
            return;
        }
        float k = (float) PortalCamera.getBobFactor();
        original.call(stack, x * k, y * k, z * k);
    }
}