package dev.dominiklol.brokenportals.fabric

import net.fabricmc.api.ModInitializer
import dev.dominiklol.brokenportals.impl.PortalsMod

class BPFabric : ModInitializer {
    override fun onInitialize() {
        PortalsMod.init()
    }
}