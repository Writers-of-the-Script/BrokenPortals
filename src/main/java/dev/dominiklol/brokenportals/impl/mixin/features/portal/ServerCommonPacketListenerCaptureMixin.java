package dev.dominiklol.brokenportals.impl.mixin.features.portal;

import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.server.network.ServerCommonPacketListenerImpl;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import dev.dominiklol.brokenportals.impl.crossdim.CrossDimCapture;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import javax.annotation.Nullable;

@Mixin(ServerCommonPacketListenerImpl.class)
public abstract class ServerCommonPacketListenerCaptureMixin {
    @Inject(
        method = "send(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketSendListener;)V",
        at = @At("HEAD"), cancellable = true
    )
    private void bp$capture(Packet<?> packet, @Nullable PacketSendListener listener, CallbackInfo ci) {
        if (CrossDimCapture.player == null) return;
        if ((ServerCommonPacketListenerImpl) (Object) this instanceof ServerGamePacketListenerImpl game && game.player == CrossDimCapture.player) {
            if (CrossDimCapture.sink != null) {
                CrossDimCapture.sink.accept(packet);
                ci.cancel();
            }
        }
    }
}

