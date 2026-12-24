package dev.dominiklol.brokenportals.impl.crossdim

import net.minecraft.network.protocol.Packet
import net.minecraft.server.level.ServerPlayer
import java.util.function.Consumer

// neoforge patches some stuff

object CrossDimCapture {
    @JvmField
    var player: ServerPlayer? = null

    @JvmField
    var sink: Consumer<Packet<*>>? = null

    inline fun run(target: ServerPlayer, to: (Packet<*>) -> Unit, block: () -> Unit) {
        val captured = ArrayList<Packet<*>>()
        val prevPlayer = player
        val prevSink = sink
        player = target
        sink = Consumer { captured.add(it) }
        try {
            block()
        } finally {
            player = prevPlayer
            sink = prevSink
        }
        for (p in captured) to(p)
    }
}
