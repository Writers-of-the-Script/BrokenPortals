package dev.dominiklol.brokenportals.impl.registry

import dev.dominiklol.brokenportals.impl.ForceRuntimeInit
import net.minecraft.world.item.CreativeModeTab
import net.thebrokenscript.brokencore.api.registry.objects.RegistryEntry

@ForceRuntimeInit
object BPCreativeTabs {
    @JvmField
    val MAIN: RegistryEntry<CreativeModeTab, CreativeModeTab> = BPReg.creativeTab("tbs") {
        icon = { BPItems.PORTAL_GUN.stack }
        title = "BrokenPortals"
    }
}