package dev.dominiklol.brokenportals.impl.mixin.compat.sable;

import dev.ryanhcode.sable.sublevel.ClientSubLevel;
import dev.ryanhcode.sable.sublevel.render.dispatcher.VanillaSubLevelRenderDispatcher;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import dev.dominiklol.brokenportals.impl.client.compat.sable.SubLevelClip;
import dev.dominiklol.brokenportals.impl.client.compat.sable.SubLevelStraddleClient;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.ArrayList;
import java.util.List;
import java.util.SequencedSet;

@Mixin(value = VanillaSubLevelRenderDispatcher.class, remap = false)
public abstract class SableStraddleRenderMixin {
    @Shadow
    @Final
    private SequencedSet<RenderType> singleBlockLayers;

    @Unique
    private static boolean bp$splitting;

    @Inject(method = "renderSectionLayer", at = @At("HEAD"), cancellable = true)
    private void bp$straddleSections(Iterable<ClientSubLevel> sublevels, RenderType renderType, ShaderInstance shader,
                                      double cameraX, double cameraY, double cameraZ, Matrix4f modelView, Matrix4f projection,
                                      float partialTicks, CallbackInfo ci) {
        if (bp$splitting || SubLevelStraddleClient.isEmpty()) return;
        List<ClientSubLevel> plain = new ArrayList<>();
        List<ClientSubLevel> straddling = bp$partition(sublevels, plain);
        if (straddling == null) return;
        ci.cancel();

        VanillaSubLevelRenderDispatcher self = (VanillaSubLevelRenderDispatcher) (Object) this;
        bp$splitting = true;
        try {
            if (!plain.isEmpty()) self.renderSectionLayer(plain, renderType, shader, cameraX, cameraY, cameraZ, modelView, projection, partialTicks);
            for (ClientSubLevel sub : straddling) {
                List<ClientSubLevel> one = List.of(sub);
                List<SubLevelStraddleClient.View> views = SubLevelStraddleClient.viewsOf(sub);
                bp$clipped(views.getFirst().getReal(), cameraX, cameraY, cameraZ, modelView, projection,
                    () -> self.renderSectionLayer(one, renderType, shader, cameraX, cameraY, cameraZ, modelView, projection, partialTicks));
                for (SubLevelStraddleClient.View view : views) {
                    bp$clipped(view.getImage(), cameraX, cameraY, cameraZ, modelView, projection,
                        () -> SubLevelStraddleClient.drawImage(sub, view,
                            () -> self.renderSectionLayer(one, renderType, shader, cameraX, cameraY, cameraZ, modelView, projection, partialTicks)));
                }
            }
        } finally {
            bp$splitting = false;
        }
    }

    @Inject(method = "renderAfterSections", at = @At("HEAD"), cancellable = true)
    private void bp$straddleSingleBlocks(Iterable<ClientSubLevel> sublevels, double cameraX, double cameraY, double cameraZ,
                                          Matrix4f modelView, Matrix4f projection, float partialTicks, CallbackInfo ci) {
        if (bp$splitting || SubLevelStraddleClient.isEmpty() || singleBlockLayers.isEmpty()) return;
        List<ClientSubLevel> plain = new ArrayList<>();
        List<ClientSubLevel> straddling = bp$partition(sublevels, plain);
        if (straddling == null) return;
        ci.cancel();

        List<RenderType> queued = new ArrayList<>(singleBlockLayers);
        VanillaSubLevelRenderDispatcher self = (VanillaSubLevelRenderDispatcher) (Object) this;
        bp$splitting = true;
        try {
            if (!plain.isEmpty()) {
                bp$requeue(queued);
                self.renderAfterSections(plain, cameraX, cameraY, cameraZ, modelView, projection, partialTicks);
            }
            for (ClientSubLevel sub : straddling) {
                List<ClientSubLevel> one = List.of(sub);
                List<SubLevelStraddleClient.View> views = SubLevelStraddleClient.viewsOf(sub);
                bp$requeue(queued);
                bp$clipped(views.getFirst().getReal(), cameraX, cameraY, cameraZ, modelView, projection,
                    () -> self.renderAfterSections(one, cameraX, cameraY, cameraZ, modelView, projection, partialTicks));
                for (SubLevelStraddleClient.View view : views) {
                    bp$requeue(queued);
                    bp$clipped(view.getImage(), cameraX, cameraY, cameraZ, modelView, projection,
                        () -> SubLevelStraddleClient.drawImage(sub, view,
                            () -> self.renderAfterSections(one, cameraX, cameraY, cameraZ, modelView, projection, partialTicks)));
                }
            }
        } finally {
            singleBlockLayers.clear();
            bp$splitting = false;
        }
    }

    @Unique
    private static List<ClientSubLevel> bp$partition(Iterable<ClientSubLevel> subLevels, List<ClientSubLevel> plain) {
        List<ClientSubLevel> straddling = null;
        for (ClientSubLevel sub : subLevels) {
            List<SubLevelStraddleClient.View> views = SubLevelStraddleClient.viewsOf(sub);
            if (views == null || views.isEmpty()) {
                plain.add(sub);
            } else {
                if (straddling == null) straddling = new ArrayList<>(2);
                straddling.add(sub);
            }
        }
        return straddling;
    }

    @Unique
    private void bp$requeue(List<RenderType> queued) {
        singleBlockLayers.clear();
        singleBlockLayers.addAll(queued);
    }

    @Unique
    private static void bp$clipped(SubLevelStraddleClient.Clip clip, double x, double y, double z,
                                    Matrix4f modelView, Matrix4f projection, Runnable draw) {
        SubLevelClip.begin(clip, x, y, z, modelView, projection);
        try {
            draw.run();
        } finally {
            SubLevelClip.end();
        }
    }
}
