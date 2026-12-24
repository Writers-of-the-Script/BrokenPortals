package dev.dominiklol.brokenportals.impl.mixin.client.compat.sable;

import com.mojang.blaze3d.shaders.Uniform;
import net.minecraft.client.renderer.ShaderInstance;
import dev.dominiklol.brokenportals.impl.client.compat.sable.SubLevelClip;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ShaderInstance.class)
public abstract class ShaderInstanceSubLevelClipMixin {
    @Inject(method = "apply", at = @At("HEAD"))
    private void bp$syncSubLevelClip(CallbackInfo ci) {
        Uniform uniform = ((ShaderInstance) (Object) this).getUniform(SubLevelClip.UNIFORM);
        if (uniform != null) SubLevelClip.syncShaderUniform(uniform);
    }
}
