package dev.dominiklol.brokenportals.impl.mixin.compat.iris;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import dev.dominiklol.brokenportals.impl.client.compat.iris.IrisPortalFrames;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.function.Supplier;

@Mixin(targets = "net.irisshaders.iris.uniforms.MatrixUniforms$Previous", remap = false)
public abstract class IrisPreviousMatrixMixin {
    @Shadow @Final private Supplier<Matrix4fc> parent;

    @Unique
    private final Long2ObjectOpenHashMap<Matrix4f> bp$perView = new Long2ObjectOpenHashMap<>();

    @Inject(method = "get*", at = @At("HEAD"), cancellable = true)
    private void bp$perViewHistory(CallbackInfoReturnable<Matrix4fc> cir) {
        long key = IrisPortalFrames.currentViewKey();
        if (key == 0L) return;

        Matrix4f current = new Matrix4f(parent.get());
        if (bp$perView.size() > 64) bp$perView.clear();
        Matrix4f before = bp$perView.put(key, current);
        cir.setReturnValue(before != null ? new Matrix4f(before) : new Matrix4f(current));
    }
}
