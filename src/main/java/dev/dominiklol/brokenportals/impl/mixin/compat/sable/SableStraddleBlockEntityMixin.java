package dev.dominiklol.brokenportals.impl.mixin.compat.sable;

import dev.ryanhcode.sable.companion.math.Pose3d;
import dev.ryanhcode.sable.sublevel.ClientSubLevel;
import dev.ryanhcode.sable.sublevel.render.dispatcher.SubLevelRenderDispatcher;
import dev.ryanhcode.sable.sublevel.render.dispatcher.FancySubLevelRenderDispatcher;
import dev.ryanhcode.sable.sublevel.render.dispatcher.VanillaSubLevelRenderDispatcher;
import dev.dominiklol.brokenportals.impl.client.compat.sable.SubLevelStraddleClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.ArrayList;
import java.util.List;

@Mixin(value = {VanillaSubLevelRenderDispatcher.class, FancySubLevelRenderDispatcher.class}, remap = false)
public abstract class SableStraddleBlockEntityMixin {
    @Unique
    private static boolean bp$splittingBlockEntities;

    @SuppressWarnings("UnstableApiUsage")
    @Inject(method = "renderBlockEntities", at = @At("HEAD"), cancellable = true)
    private void bp$straddleBlockEntities(Iterable<ClientSubLevel> sublevels, SubLevelRenderDispatcher.BlockEntityRenderer blockEntityRenderer,
                                           double cameraX, double cameraY, double cameraZ, float partialTick, CallbackInfo ci) {
        if (bp$splittingBlockEntities || SubLevelStraddleClient.isEmpty()) return;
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
        bp$splittingBlockEntities = true;
        try {
            if (!plain.isEmpty()) self.renderBlockEntities(plain, blockEntityRenderer, cameraX, cameraY, cameraZ, partialTick);
            for (ClientSubLevel sub : straddling) {
                List<ClientSubLevel> one = List.of(sub);
                List<SubLevelStraddleClient.View> views = SubLevelStraddleClient.viewsOf(sub);
                Pose3d real = new Pose3d(sub.renderPose());
                if (views != null) {
                    self.renderBlockEntities(one, SubLevelStraddleClient.blockEntitySide(blockEntityRenderer, real, views, null), cameraX, cameraY, cameraZ, partialTick);
                    for (SubLevelStraddleClient.View view : views) {
                        SubLevelRenderDispatcher.BlockEntityRenderer side = SubLevelStraddleClient.blockEntitySide(blockEntityRenderer, real, views, view);
                        SubLevelStraddleClient.drawImage(sub, view, () -> self.renderBlockEntities(one, side, cameraX, cameraY, cameraZ, partialTick));
                    }
                }
            }
        } finally {
            bp$splittingBlockEntities = false;
        }
    }
}
