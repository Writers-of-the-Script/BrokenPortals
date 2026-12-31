package dev.dominiklol.brokenportals.api

import net.thebrokenscript.brokencore.api.platform.PlatformUtil

internal object BPConstants {
    val hasIMMPTL by lazy {
        PlatformUtil.isModLoadedEarly("imm_ptl_core") ||
            PlatformUtil.isModLoadedEarly("immersive_portals") ||
            PlatformUtil.isModLoadedEarly("immersive_portals_core")
    }
}