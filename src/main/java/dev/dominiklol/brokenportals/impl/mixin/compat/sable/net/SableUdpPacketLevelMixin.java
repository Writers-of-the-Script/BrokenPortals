package dev.dominiklol.brokenportals.impl.mixin.compat.sable.net;

import dev.ryanhcode.sable.network.packets.ClientboundSableSnapshotDualPacket;
import dev.ryanhcode.sable.network.packets.ClientboundSableSnapshotInfoDualPacket;
import net.minecraft.world.level.Level;
import dev.dominiklol.brokenportals.impl.compat.sable.SablePacketLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(value = {ClientboundSableSnapshotDualPacket.class, ClientboundSableSnapshotInfoDualPacket.class}, remap = false)
public abstract class SableUdpPacketLevelMixin {
    @ModifyVariable(method = "handleClient(Lnet/minecraft/world/level/Level;)V", at = @At("HEAD"), argsOnly = true)
    private Level bp$packetLevel(Level level) {
        return SablePacketLevel.client(level);
    }
}
