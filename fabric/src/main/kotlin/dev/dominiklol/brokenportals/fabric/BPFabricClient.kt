package dev.dominiklol.brokenportals.fabric

import net.fabricmc.api.ClientModInitializer
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback
import dev.dominiklol.brokenportals.impl.client.PortalsModClient
import dev.dominiklol.brokenportals.impl.client.commands.BPClientCommands

class BPFabricClient : ClientModInitializer {
    override fun onInitializeClient() {
        ClientCommandRegistrationCallback.EVENT.register { dispatcher, _ ->
            BPClientCommands.register(dispatcher)
        }

        PortalsModClient.init()
    }
}