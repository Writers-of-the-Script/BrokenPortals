package dev.dominiklol.brokenportals.impl.mixin.client.features.portal;

import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundManager;
import dev.dominiklol.brokenportals.impl.client.interact.PortalSounds;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(SoundManager.class)
public abstract class SoundManagerCrossDimMixin {
    @Inject(method = "play", at = @At("HEAD"), cancellable = true)
    private void bp$portalSound(SoundInstance sound, CallbackInfo ci) {
        if (!PortalSounds.relocate(sound)) ci.cancel();
    }

    @Inject(method = "playDelayed", at = @At("HEAD"), cancellable = true)
    private void bp$portalSoundDelayed(SoundInstance sound, int delay, CallbackInfo ci) {
        if (!PortalSounds.relocate(sound)) ci.cancel();
    }
}
