package dev.dominiklol.brokenportals.impl.mixin.client.features.portal;

import net.minecraft.client.renderer.GameRenderer;
import dev.dominiklol.brokenportals.impl.client.compat.sable.StraddlePick;
import dev.dominiklol.brokenportals.impl.client.interact.PortalPick;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
public abstract class GameRendererPortalPickMixin {
    @Inject(method = "pick(F)V", at = @At("TAIL"))
    private void bp$pickThroughPortals(float partialTick, CallbackInfo ci) {
        if (PortalPick.sableLoaded()) StraddlePick.update(partialTick);
        PortalPick.update(partialTick);
    }
}
