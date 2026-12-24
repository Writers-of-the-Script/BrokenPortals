package dev.dominiklol.brokenportals.impl.mixin.client.compat.sable;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.shaders.Program;
import dev.dominiklol.brokenportals.impl.compat.sable.SubLevelClipShaderPatch;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.List;

@Mixin(value = Program.class, remap = false)
public abstract class ProgramSubLevelClipMixin {
    @WrapOperation(
        method = "compileShaderInternal",
        at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/platform/GlStateManager;glShaderSource(ILjava/util/List;)V"),
        require = 0
    )
    private static void bp$subLevelClip(int shader, List<String> source, Operation<Void> original,
                                         @Local(argsOnly = true) Program.Type type) {
        original.call(shader, type == Program.Type.VERTEX ? SubLevelClipShaderPatch.patchVertexChunks(source) : source);
    }
}
