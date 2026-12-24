package dev.dominiklol.brokenportals.impl.mixin.client.features.portal;

import net.minecraft.client.Camera;
import net.minecraft.client.renderer.SectionOcclusionGraph;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.concurrent.atomic.AtomicReference;

@Mixin(SectionOcclusionGraph.class)
public abstract class SectionOcclusionGraphCameraMixin {
    @Shadow
    @Final
    private AtomicReference<?> currentGraph;

    @ModifyVariable(method = "scheduleFullUpdate", at = @At("HEAD"), argsOnly = true)
    private Camera bp$snapshotCamera(Camera camera) {
        Camera snapshot = new Camera();
        ((CameraAccessor) snapshot).bp$SetPosition(camera.getPosition());
        return snapshot;
    }

    @Inject(method = "onSectionCompiled", at = @At("HEAD"), cancellable = true)
    private void bp$skipDetachedGraph(SectionRenderDispatcher.RenderSection section, CallbackInfo ci) {
        if (currentGraph.get() == null) ci.cancel();
    }
}