package dev.dominiklol.brokenportals.impl.mixin.client.features.portal;

import dev.dominiklol.brokenportals.impl.client.handling.PortalKeys;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Options;
import org.apache.commons.lang3.ArrayUtils;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Options.class)
public abstract class OptionsPortalKeysMixin {
    @Shadow @Final @Mutable public KeyMapping[] keyMappings;

    @Shadow public abstract void load();

    @Inject(method = "<init>", at = @At("RETURN"))
    private void bp$addKeys(CallbackInfo ci) {
        this.keyMappings = ArrayUtils.add(this.keyMappings, PortalKeys.RESET_GUN);
        // The options were read before this key existed, so its saved binding is still missing.
        this.load();
    }
}
