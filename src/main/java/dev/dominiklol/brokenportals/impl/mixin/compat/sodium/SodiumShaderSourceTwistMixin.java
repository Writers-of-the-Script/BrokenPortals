package dev.dominiklol.brokenportals.impl.mixin.compat.sodium;

import dev.dominiklol.brokenportals.impl.client.renderer.PortalGeometryInterpolation;
import dev.dominiklol.brokenportals.impl.compat.iris.PortalClipShaderPatch;
import net.caffeinemc.mods.sodium.client.gl.shader.GlShader;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(value = GlShader.class, remap = false)
public abstract class SodiumShaderSourceTwistMixin {

    @ModifyArg(method = "<init>", at = @At(value = "INVOKE", target = "Lnet/caffeinemc/mods/sodium/client/gl/shader/ShaderWorkarounds;safeShaderSource(ILjava/lang/CharSequence;)V"), index = 1)
    private CharSequence bp$twistTerrain(CharSequence source) {
        String twisted = PortalGeometryInterpolation.patchSodium(source.toString());
        return PortalClipShaderPatch.patchSodiumTerrain(twisted);
    }
}
