package dev.dominiklol.brokenportals.impl.compat.sable.network

import net.thebrokenscript.brokencore.api.network.PacketInitializer
import dev.dominiklol.brokenportals.impl.ForceRuntimeInit
import dev.dominiklol.brokenportals.impl.compat.sable.network.packet.SubLevelStraddleSyncPacket
import dev.dominiklol.brokenportals.impl.compat.sable.network.packet.crossdim.DimSablePacket
import dev.dominiklol.brokenportals.impl.compat.sable.network.packet.crossdim.DimStraddleSyncPacket

@ForceRuntimeInit
object BPSablePackets : PacketInitializer() {
    @JvmField
    val SUBLEVEL_STRADDLE_SYNC_PACKET = register(SubLevelStraddleSyncPacket())

    @JvmField
    val DIM_SABLE_PACKET = register(DimSablePacket())

    @JvmField
    val DIM_STRADDLE_SYNC_PACKET = register(DimStraddleSyncPacket())
}