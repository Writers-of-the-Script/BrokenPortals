package dev.dominiklol.brokenportals.impl.registry

import net.thebrokenscript.brokencore.api.registry.BrokenReg
import dev.dominiklol.brokenportals.impl.PortalsMod

object BPReg : BrokenReg(PortalsMod.MOD_ID) {
    init {
        creativeTab = BPCreativeTabs.MAIN.key
    }
}