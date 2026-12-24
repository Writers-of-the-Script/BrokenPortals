package dev.dominiklol.brokenportals.impl.mixin.compat.sable;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.ryanhcode.sable.sublevel.ClientSubLevel;
import dev.ryanhcode.sable.sublevel.render.dispatcher.FancySubLevelRenderDispatcher;
import dev.ryanhcode.sable.sublevel.render.dispatcher.SubLevelRenderDispatcher;
import foundry.veil.api.client.render.shader.program.ShaderProgram;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import dev.dominiklol.brokenportals.impl.client.compat.sable.SubLevelClip;
import dev.dominiklol.brokenportals.impl.client.compat.sable.SubLevelStraddleClient;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.ArrayList;
import java.util.List;

@Mixin(value = FancySubLevelRenderDispatcher.class, remap = false)
public abstract class SableFancyStraddleRenderMixin {
    @Unique
    private static boolean bp$splitting;

    @SuppressWarnings("UnstableApiUsage")
    @Inject(method = "renderSectionLayer", at = @At("HEAD"), cancellable = true)
    private void bp$straddleSections(Iterable<ClientSubLevel> sublevels, RenderType renderType, ShaderInstance shader,
                                      double cameraX, double cameraY, double cameraZ, Matrix4f modelView, Matrix4f projection,
                                      float partialTicks, CallbackInfo ci) {
        if (bp$splitting || SubLevelStraddleClient.isEmpty()) return;
        List<ClientSubLevel> plain = new ArrayList<>();
        List<ClientSubLevel> straddling = null;
        for (ClientSubLevel sub : sublevels) {
            List<SubLevelStraddleClient.View> views = SubLevelStraddleClient.viewsOf(sub);
            if (views == null || views.isEmpty()) {
                plain.add(sub);
            } else {
                if (straddling == null) straddling = new ArrayList<>(2);
                straddling.add(sub);
            }
        }
        if (straddling == null) return;
        ci.cancel();

        SubLevelRenderDispatcher self = (SubLevelRenderDispatcher) this;
        bp$splitting = true;
        try {
            if (!plain.isEmpty()) self.renderSectionLayer(plain, renderType, shader, cameraX, cameraY, cameraZ, modelView, projection, partialTicks);
            for (ClientSubLevel sub : straddling) {
                List<ClientSubLevel> one = List.of(sub);
                List<SubLevelStraddleClient.View> views = SubLevelStraddleClient.viewsOf(sub);
                if (views != null) {
                    bp$clipped(views.getFirst().getReal(), cameraX, cameraY, cameraZ, modelView, projection,
                        () -> self.renderSectionLayer(one, renderType, shader, cameraX, cameraY, cameraZ, modelView, projection, partialTicks));
                    for (SubLevelStraddleClient.View view : views) {
                        bp$clipped(view.getImage(), cameraX, cameraY, cameraZ, modelView, projection,
                            () -> SubLevelStraddleClient.drawImage(sub, view,
                                () -> self.renderSectionLayer(one, renderType, shader, cameraX, cameraY, cameraZ, modelView, projection, partialTicks)));
                    }
                }
            }
        } finally {
            bp$splitting = false;
        }
    }

    @WrapOperation(
        method = "renderSectionLayer",
        at = @At(value = "INVOKE", target = "Lfoundry/veil/api/client/render/shader/program/ShaderProgram;bind()V"),
        require = 0
    )
    private void bp$clipOnBind(ShaderProgram program, Operation<Void> original) {
        original.call(program);
        if (SubLevelClip.isActive()) SubLevelClip.onProgramBound(program.getProgram());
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
