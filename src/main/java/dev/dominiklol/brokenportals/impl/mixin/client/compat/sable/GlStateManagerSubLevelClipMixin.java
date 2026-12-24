package dev.dominiklol.brokenportals.impl.mixin.client.compat.sable;

import com.mojang.blaze3d.platform.GlStateManager;
import dev.dominiklol.brokenportals.impl.client.compat.sable.SubLevelClip;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = GlStateManager.class, remap = false)
public abstract class GlStateManagerSubLevelClipMixin {
    @Inject(method = "_glUseProgram", at = @At("TAIL"))
    private static void bp$subLevelClip(int program, CallbackInfo ci) {
        if (SubLevelClip.isActive()) SubLevelClip.onProgramBound(program);
    }

    @Inject(method = "glDeleteProgram", at = @At("TAIL"), require = 0)
    private static void bp$forgetProgram(int program, CallbackInfo ci) {
        SubLevelClip.onProgramDeleted(program);
    }
}
