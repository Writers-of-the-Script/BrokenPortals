package dev.dominiklol.brokenportals.impl.mixin.compat.iris;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.dominiklol.brokenportals.impl.client.compat.iris.IrisPortalFrames;
import dev.dominiklol.brokenportals.impl.client.compat.iris.IrisPortalShadows;
import net.irisshaders.iris.mixin.LevelRendererAccessor;
import net.irisshaders.iris.shadows.ShadowRenderer;
import net.irisshaders.iris.shadows.frustum.BoxCuller;
import net.irisshaders.iris.shadows.frustum.FrustumHolder;
import net.irisshaders.iris.shadows.frustum.fallback.BoxCullingFrustum;
import net.minecraft.client.Camera;
import dev.dominiklol.brokenportals.impl.client.compat.iris.IrisShadowReuse;
import org.lwjgl.opengl.GL11;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = ShadowRenderer.class, remap = false)
public abstract class IrisShadowRendererMixin {
    @Shadow
    @Final
    private float halfPlaneLength;

    @WrapMethod(method = "renderShadows")
    private void bp$shadowWinding(LevelRendererAccessor levelRenderer, Camera playerCamera, Operation<Void> original) {
        ShadowRenderer self = (ShadowRenderer) (Object) this;

        boolean flip = IrisPortalFrames.isInFrame() && !IrisShadowReuse.shouldSkip(self)
            && IrisPortalFrames.frontFaceClockwise();

        IrisPortalFrames.timePass(0, () -> {
            if (!flip) {
                original.call(levelRenderer, playerCamera);
                return;
            }

            GL11.glFrontFace(GL11.GL_CCW);

            try {
                original.call(levelRenderer, playerCamera);
            } finally {
                GL11.glFrontFace(GL11.GL_CW);
            }
        });
    }

    @Inject(method = "renderShadows", at = @At("HEAD"), cancellable = true)
    private void bp$maybeSkip(LevelRendererAccessor levelRenderer, Camera playerCamera, CallbackInfo ci) {
        if (IrisShadowReuse.shouldSkip((ShadowRenderer) (Object) this)) ci.cancel();
    }

    @Inject(method = "renderShadows", at = @At("TAIL"))
    private void bp$record(LevelRendererAccessor levelRenderer, Camera playerCamera, CallbackInfo ci) {
        IrisShadowReuse.recordRendered((ShadowRenderer) (Object) this);
    }

    @Inject(method = "createShadowFrustum", at = @At("HEAD"), cancellable = true)
    private void bp$reusableCasters(float renderMultiplier, FrustumHolder holder,
                                    CallbackInfoReturnable<FrustumHolder> cir) {
        double distance = IrisShadowReuse.wideCullDistance(halfPlaneLength);
        if (distance <= 0) return;
        if (renderMultiplier > 0f && renderMultiplier < 1f) distance *= renderMultiplier;
        cir.setReturnValue(holder.setInfo(new BoxCullingFrustum(new BoxCuller(distance)),
            distance + " blocks (portal shadow reuse)", "box only (portal shadow reuse)"));
    }

    @Unique
    private static final String RENDER_LAYER =
        "Lnet/irisshaders/iris/mixin/LevelRendererAccessor;invokeRenderSectionLayer(Lnet/minecraft/client/renderer/RenderType;DDDLorg/joml/Matrix4f;Lorg/joml/Matrix4f;)V";

    @Inject(method = "renderShadows", at = @At(value = "INVOKE", target = RENDER_LAYER, ordinal = 2, shift = At.Shift.AFTER))
    private void bp$portalOccluders(LevelRendererAccessor levelRenderer, Camera playerCamera, CallbackInfo ci) {
        IrisPortalShadows.draw();
    }
}
