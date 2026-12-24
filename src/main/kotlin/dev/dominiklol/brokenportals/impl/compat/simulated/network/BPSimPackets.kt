package dev.dominiklol.brokenportals.impl.compat.simulated.network

import net.thebrokenscript.brokencore.api.network.PacketInitializer
import dev.dominiklol.brokenportals.impl.ForceRuntimeInit
import dev.dominiklol.brokenportals.impl.compat.simulated.network.packet.*

@ForceRuntimeInit
object BPSimPackets : PacketInitializer() {
    @JvmField
    val STAFF_CARRY_SYNC_PACKET = register(StaffCarrySyncPacket())

    @JvmField
    val ROPE_REMAP_SYNC_PACKET = register(RopeRemapSyncPacket())
}