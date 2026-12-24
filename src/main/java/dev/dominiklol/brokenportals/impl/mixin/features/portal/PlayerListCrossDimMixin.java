package dev.dominiklol.brokenportals.impl.mixin.features.portal;

import net.minecraft.network.protocol.Packet;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import dev.dominiklol.brokenportals.impl.crossdim.CrossDimSender;
import dev.dominiklol.brokenportals.impl.network.crossdim.CrossDimPackets;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(PlayerList.class)
public abstract class PlayerListCrossDimMixin {
    @Shadow @Final private MinecraftServer server;

    @Inject(
        method = "broadcast(Lnet/minecraft/world/entity/player/Player;DDDDLnet/minecraft/resources/ResourceKey;Lnet/minecraft/network/protocol/Packet;)V",
        at = @At("HEAD")
    )
    private void bp$crossDimBroadcast(
        Player except, double x, double y, double z, double radius, ResourceKey<Level> dimension, Packet<?> packet,
        CallbackInfo ci
    ) {
        if (!CrossDimPackets.supports(packet)) return;
        ServerLevel level = this.server.getLevel(dimension);
        if (level == null) return;
        for (ServerPlayer p : CrossDimSender.crossViewersAt(level, x, z)) {
            if (p != except) CrossDimPackets.sendWrapped(p, dimension, packet);
        }
    }
}
