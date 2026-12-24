package dev.dominiklol.brokenportals.neoforge.mixin;

import net.neoforged.neoforge.client.ClientHooks;
import dev.dominiklol.brokenportals.api.client.surface.PortalClientApi;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = ClientHooks.class, remap = false)
public abstract class ClientHooksPortalStageMixin {
    @Inject(method = "dispatchRenderStage*", at = @At("HEAD"), cancellable = true)
    private static void bp$skipStagesInPortalPasses(CallbackInfo ci) {
        if (PortalClientApi.isRenderingPortal()) ci.cancel();
    }
}
