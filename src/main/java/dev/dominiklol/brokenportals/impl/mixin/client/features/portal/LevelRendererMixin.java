package dev.dominiklol.brokenportals.impl.mixin.client.features.portal;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.dominiklol.brokenportals.impl.client.camera.PortalCamera;
import dev.dominiklol.brokenportals.impl.client.renderer.PortalGeometryInterpolation;
import dev.dominiklol.brokenportals.impl.client.renderer.PortalFrameCaps;
import net.minecraft.client.*;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderType;
import dev.dominiklol.brokenportals.impl.client.renderer.PortalRenderer;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LevelRenderer.class)
public abstract class LevelRendererMixin {

    @WrapOperation(method = "renderLevel", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/renderer/LevelRenderer;renderSectionLayer(Lnet/minecraft/client/renderer/RenderType;DDDLorg/joml/Matrix4f;Lorg/joml/Matrix4f;)V"))
    private void bp$mainTerrainTwist(LevelRenderer renderer, RenderType layer, double x, double y, double z,
                                     Matrix4f view, Matrix4f projection, Operation<Void> original) {
        boolean twist = PortalGeometryInterpolation.beginMainLayer(renderer, x, y, z);
        try {
            original.call(renderer, layer, x, y, z, view, projection);
        } finally {
            if (twist) PortalGeometryInterpolation.endMainLayer();
        }
    }

    @Inject(
        method = "renderLevel",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/LevelRenderer;renderSectionLayer(Lnet/minecraft/client/renderer/RenderType;DDDLorg/joml/Matrix4f;Lorg/joml/Matrix4f;)V",
            ordinal = 0
        )
    )
    private void bp$beforeMainTerrain(DeltaTracker deltaTracker, boolean renderBlockOutline, Camera camera,
                                      GameRenderer gameRenderer, LightTexture lightTexture,
                                      Matrix4f frustumMatrix, Matrix4f projectionMatrix, CallbackInfo ci) {
        PortalRenderer.beforeMainTerrain((LevelRenderer) (Object) this, camera, frustumMatrix, projectionMatrix);
    }

    @Inject(
        method = "renderLevel",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/LevelRenderer;renderSky(Lorg/joml/Matrix4f;Lorg/joml/Matrix4f;FLnet/minecraft/client/Camera;ZLjava/lang/Runnable;)V",
            shift = At.Shift.AFTER
        )
    )
    private void bp$capturePortalSky(DeltaTracker deltaTracker, boolean renderBlockOutline, Camera camera,
                                     GameRenderer gameRenderer, LightTexture lightTexture,
                                     Matrix4f frustumMatrix, Matrix4f projectionMatrix, CallbackInfo ci) {
        PortalRenderer.captureSky();
    }

    @Inject(method = "renderLevel", at = @At("HEAD"))
    private void bp$closeCameraBob(DeltaTracker deltaTracker, boolean renderBlockOutline, Camera camera,
                                   GameRenderer gameRenderer, LightTexture lightTexture,
                                   Matrix4f frustumMatrix, Matrix4f projectionMatrix, CallbackInfo ci) {
        PortalCamera.cameraBobWindow = false;
    }

    @Inject(
        method = "renderLevel",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/LevelRenderer;renderSectionLayer(Lnet/minecraft/client/renderer/RenderType;DDDLorg/joml/Matrix4f;Lorg/joml/Matrix4f;)V",
            ordinal = 2,
            shift = At.Shift.AFTER
        )
    )
    private void bp$renderPortals(DeltaTracker deltaTracker, boolean renderBlockOutline, Camera camera,
                                  GameRenderer gameRenderer, LightTexture lightTexture,
                                  Matrix4f frustumMatrix, Matrix4f projectionMatrix, CallbackInfo ci) {
        if (PortalFrameCaps.isActive()) {
            PortalFrameCaps.draw(frustumMatrix);
            return;
        }
        PortalRenderer.render((LevelRenderer) (Object) this, deltaTracker, camera, gameRenderer,
            frustumMatrix, projectionMatrix);
    }
}


