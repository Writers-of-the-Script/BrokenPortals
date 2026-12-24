package dev.dominiklol.brokenportals.impl.far

import net.thebrokenscript.brokencore.api.platform.PlatformUtil


object FarChunks {
    @JvmField var enabled = true
    @JvmField var radius = 4
    @JvmField var chunksPerPass = 24

    @JvmField var simulationRadius = 2

    private val immersivePortals: Boolean by lazy { PlatformUtil.isModLoadedEarly("immersive_portals_core") }

    @JvmStatic
    val active: Boolean get() = enabled && !immersivePortals
}
