/*
 * Load approach derived from IPSable (ipl.sable.mixin.IplNativesOverrideMixin),
 * Copyright the IPSable authors, licensed under the Apache License 2.0. Modified for The Broken Script.
 */
package dev.dominiklol.brokenportals.impl.mixin.compat.sable.natives;

import dev.ryanhcode.sable.physics.impl.rapier.Rapier3D;
import dev.dominiklol.brokenportals.impl.compat.sable.natives.PortalNativesLoader;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.nio.file.Path;

@SuppressWarnings("UnstableApiUsage")
@Mixin(value = Rapier3D.class, remap = false)
public abstract class RapierNativesOverrideMixin {
    @Inject(method = "loadLibrary", at = @At("HEAD"), cancellable = true, remap = false)
    private static void bp$loadCustomNatives(CallbackInfo ci) {
        Path path = PortalNativesLoader.prepare(Rapier3D.class);
        if (path == null) return;
        try {
            System.load(path.toString());
        } catch (Throwable t) {
            PortalNativesLoader.failed(path, t);
            return;
        }
        PortalNativesLoader.loaded(path);
        ci.cancel();
    }
}
