package dev.dominiklol.brokenportals.impl.mixin.compat.sable.net;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.ryanhcode.sable.network.packets.ClientboundSableSnapshotDualPacket;
import dev.ryanhcode.sable.network.packets.ClientboundSableSnapshotInfoDualPacket;
import dev.ryanhcode.sable.network.packets.tcp.ClientboundChangeBoundsSubLevelPacket;
import dev.ryanhcode.sable.network.packets.tcp.ClientboundChangeSubLevelNamePacket;
import dev.ryanhcode.sable.network.packets.tcp.ClientboundFinalizeSubLevelPacket;
import dev.ryanhcode.sable.network.packets.tcp.ClientboundRecentlySplitSubLevelPacket;
import dev.ryanhcode.sable.network.packets.tcp.ClientboundStartTrackingSubLevelPacket;
import dev.ryanhcode.sable.network.packets.tcp.ClientboundStopMovingSubLevelPacket;
import dev.ryanhcode.sable.network.packets.tcp.ClientboundStopTrackingSubLevelPacket;
import foundry.veil.api.network.handler.PacketContext;
import net.minecraft.world.level.Level;
import dev.dominiklol.brokenportals.impl.compat.sable.SablePacketLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = {
    ClientboundSableSnapshotDualPacket.class,
    ClientboundSableSnapshotInfoDualPacket.class,
    ClientboundChangeBoundsSubLevelPacket.class,
    ClientboundChangeSubLevelNamePacket.class,
    ClientboundFinalizeSubLevelPacket.class,
    ClientboundRecentlySplitSubLevelPacket.class,
    ClientboundStartTrackingSubLevelPacket.class,
    ClientboundStopMovingSubLevelPacket.class,
    ClientboundStopTrackingSubLevelPacket.class,
}, remap = false)
public abstract class SablePacketContextLevelMixin {
    @WrapOperation(
        method = "handle",
        at = @At(value = "INVOKE", target = "Lfoundry/veil/api/network/handler/PacketContext;level()Lnet/minecraft/world/level/Level;")
    )
    private Level bp$packetLevel(PacketContext context, Operation<Level> original) {
        return SablePacketLevel.client(original.call(context));
    }
}
