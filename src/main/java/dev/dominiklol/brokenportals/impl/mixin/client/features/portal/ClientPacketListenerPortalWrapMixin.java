package dev.dominiklol.brokenportals.impl.mixin.client.features.portal;

import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import dev.dominiklol.brokenportals.impl.client.interact.PortalInteraction;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Connection.class)
public abstract class ClientPacketListenerPortalWrapMixin {
    @Inject(method = "send(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketSendListener;Z)V", at = @At("HEAD"), cancellable = true)
    private void bp$wrapForPortal(Packet<?> packet, PacketSendListener listener, boolean flush, CallbackInfo ci) {
        if (PortalInteraction.wrap((Connection) (Object) this, packet)) ci.cancel();
    }
}
