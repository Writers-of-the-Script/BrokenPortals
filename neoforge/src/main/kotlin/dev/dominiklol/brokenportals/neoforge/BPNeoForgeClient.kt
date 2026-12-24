package dev.dominiklol.brokenportals.neoforge

import net.neoforged.api.distmarker.Dist
import net.neoforged.bus.api.IEventBus
import net.neoforged.fml.common.Mod
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent
import net.neoforged.neoforge.common.NeoForge
import dev.dominiklol.brokenportals.impl.PortalsMod
import dev.dominiklol.brokenportals.impl.client.PortalsModClient
import dev.dominiklol.brokenportals.impl.client.commands.BPClientCommands

@Mod(value = PortalsMod.MOD_ID, dist = [Dist.CLIENT])
class BPNeoForgeClient(modBus: IEventBus) {
    init {
        NeoForge.EVENT_BUS.addListener(RegisterClientCommandsEvent::class.java) {
            BPClientCommands.register(it.dispatcher)
        }

        PortalsModClient.init()
    }
}