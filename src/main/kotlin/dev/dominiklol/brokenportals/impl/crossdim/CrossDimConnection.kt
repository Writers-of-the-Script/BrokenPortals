package dev.dominiklol.brokenportals.impl.crossdim

import net.minecraft.network.protocol.Packet
import net.minecraft.resources.ResourceKey
import net.minecraft.server.level.ServerPlayer
import net.minecraft.server.network.ServerPlayerConnection
import net.minecraft.world.level.Level
import dev.dominiklol.brokenportals.impl.network.crossdim.CrossDimPackets

class CrossDimConnection(private val owner: ServerPlayer, val dim: ResourceKey<Level>) : ServerPlayerConnection {
    override fun getPlayer(): ServerPlayer = owner
    override fun send(packet: Packet<*>) = CrossDimPackets.sendWrapped(owner, dim, packet)
}