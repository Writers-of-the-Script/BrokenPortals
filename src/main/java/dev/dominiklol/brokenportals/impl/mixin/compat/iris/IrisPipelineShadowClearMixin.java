package dev.dominiklol.brokenportals.impl.mixin.compat.iris;

import net.irisshaders.iris.pipeline.IrisRenderingPipeline;
import net.irisshaders.iris.shadows.ShadowRenderTargets;
import dev.dominiklol.brokenportals.impl.client.compat.iris.IrisShadowReuse;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(value = IrisRenderingPipeline.class, remap = false)
public abstract class IrisPipelineShadowClearMixin {
    @Shadow
    private ShadowRenderTargets shadowRenderTargets;

    @Redirect(
        method = "beginLevelRendering",
        at = @At(
            value = "FIELD",
            target = "Lnet/irisshaders/iris/pipeline/IrisRenderingPipeline;shadowRenderTargets:Lnet/irisshaders/iris/shadows/ShadowRenderTargets;",
            opcode = Opcodes.GETFIELD,
            ordinal = 0
        )
    )
    private ShadowRenderTargets bp$keepReusedShadowMap(IrisRenderingPipeline self) {
        return IrisShadowReuse.keepShadowMapThisFrame() ? null : this.shadowRenderTargets;
    }
}
