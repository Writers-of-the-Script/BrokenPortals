package dev.dominiklol.brokenportals.impl.mixin.compat.sable.net;

import dev.ryanhcode.sable.network.udp.SableUDPServer;
import net.minecraft.server.level.ServerPlayer;
import dev.dominiklol.brokenportals.impl.compat.sable.SableDimRoutes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = SableUDPServer.class, remap = false)
public abstract class SableUDPServerSwitchHoldMixin {
    @Inject(method = "isConnectedTo", at = @At("HEAD"), cancellable = true, require = 0)
    private void bp$holdAfterSwitch(ServerPlayer player, CallbackInfoReturnable<Boolean> cir) {
        if (SableDimRoutes.holdUdp(player)) cir.setReturnValue(false);
    }
}
