package dev.dominiklol.brokenportals.impl.mixin.compat.iris;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.dominiklol.brokenportals.impl.client.compat.iris.IrisPortalFrames;
import net.irisshaders.iris.pipeline.IrisRenderingPipeline;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(value = IrisRenderingPipeline.class, remap = false)
public abstract class IrisPipelineTimingMixin {
    @WrapMethod(method = "beginLevelRendering", require = 0)
    private void bp$fullScreenClears(Operation<Void> original) {
        IrisPortalFrames.timePass(3, original::call);
    }

    @WrapMethod(method = "beginTranslucents", require = 0)
    private void bp$timeDeferred(Operation<Void> original) {
        IrisPortalFrames.timePass(1, original::call);
    }

    @WrapMethod(method = "finalizeLevelRendering", require = 0)
    private void bp$timeComposite(Operation<Void> original) {
        IrisPortalFrames.timePass(2, original::call);
    }
}
