package dev.dominiklol.brokenportals.impl.mixin.compat.iris;

import net.irisshaders.iris.pipeline.transform.PatchShaderType;
import net.irisshaders.iris.pipeline.transform.TransformPatcher;
import dev.dominiklol.brokenportals.impl.compat.iris.PortalClipShaderPatch;
import dev.dominiklol.brokenportals.impl.compat.sable.SubLevelClipShaderPatch;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.EnumMap;
import java.util.Map;

@Mixin(value = TransformPatcher.class, remap = false)
public abstract class IrisTransformPatcherMixin {

    @Inject(method = "patchVanilla", at = @At("RETURN"), cancellable = true)
    private static void bp$clipVanilla(CallbackInfoReturnable<Map<PatchShaderType, String>> cir) {
        cir.setReturnValue(bp$withClip(cir.getReturnValue()));
    }

    @Inject(method = "patchSodium", at = @At("RETURN"), cancellable = true)
    private static void bp$clipSodium(CallbackInfoReturnable<Map<PatchShaderType, String>> cir) {
        cir.setReturnValue(bp$withClip(cir.getReturnValue()));
    }

    @Unique
    private static Map<PatchShaderType, String> bp$withClip(Map<PatchShaderType, String> in) {
        if (in == null) return null;
        Map<PatchShaderType, String> out = new EnumMap<>(PatchShaderType.class);
        out.putAll(in);

        String geometry = out.get(PatchShaderType.GEOMETRY);
        String tessEval = out.get(PatchShaderType.TESS_EVAL);
        if (geometry != null) {
            out.put(PatchShaderType.GEOMETRY,
                SubLevelClipShaderPatch.patchGeometry(PortalClipShaderPatch.patchGeometry(geometry)));
        } else if (tessEval != null) {
            out.put(PatchShaderType.TESS_EVAL,
                SubLevelClipShaderPatch.patchVertexLike(PortalClipShaderPatch.patchVertexLike(tessEval)));
        } else if (out.get(PatchShaderType.VERTEX) != null) {
            out.put(PatchShaderType.VERTEX,
                SubLevelClipShaderPatch.patchVertexLike(PortalClipShaderPatch.patchVertexLike(out.get(PatchShaderType.VERTEX))));
        }
        return out;
    }
}
