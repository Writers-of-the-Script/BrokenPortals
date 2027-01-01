package dev.dominiklol.brokenportals.impl.mixin.compat.iris;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.dominiklol.brokenportals.impl.client.compat.iris.IrisPortalFrames;
import net.irisshaders.iris.uniforms.CameraUniforms;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = CameraUniforms.class, remap = false)
public abstract class IrisRenderDistanceMixin {
    @ModifyReturnValue(method = "getRenderDistanceInBlocks", at = @At("RETURN"))
    private static int bp$portalDistance(int original) {
        return IrisPortalFrames.renderDistance(original);
    }
}
