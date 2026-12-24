package dev.dominiklol.brokenportals.neoforge

import net.neoforged.bus.api.IEventBus
import net.neoforged.fml.common.Mod
import net.neoforged.neoforge.registries.RegisterEvent
import dev.dominiklol.brokenportals.impl.PortalsMod

@Mod(PortalsMod.MOD_ID)
class BPNeoForge(modBus: IEventBus) {
    init {
        modBus.addListener(RegisterEvent::class.java) {
            commonInit()
        }
    }

    private var initialized = false

    private fun commonInit() {
        if (initialized) return
        initialized = true
        PortalsMod.init()
    }
}