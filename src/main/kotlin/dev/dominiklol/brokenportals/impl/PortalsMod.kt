package dev.dominiklol.brokenportals.impl

import dev.dominiklol.brokenportals.impl.far.FarChunkSender
import dev.dominiklol.brokenportals.impl.server.PortalMobAi
import net.minecraft.resources.ResourceLocation
import net.thebrokenscript.brokencore.api.util.reflect.forceInitializeClasses
import org.apache.logging.log4j.LogManager
import org.apache.logging.log4j.Logger

object PortalsMod {
    const val MOD_ID: String = "brokenportals"

    fun id(id: String): ResourceLocation = ResourceLocation.fromNamespaceAndPath(MOD_ID, id)

    @JvmField
    val LOGGER: Logger = LogManager.getLogger(PortalsMod::class.java)

    fun init() {
        forceInitializeClasses<ForceRuntimeInit>()
        FarChunkSender.init()
        PortalMobAi.init()
    }
}
