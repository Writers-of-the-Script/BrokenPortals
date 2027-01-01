package dev.dominiklol.brokenportals.impl.registry

import dev.dominiklol.brokenportals.impl.ForceRuntimeInit

@ForceRuntimeInit
object BPLang {
    init {
        BPReg.data.lang["key.brokenportals.reset_portal_gun"] = "Reset Portal Gun Portals"
    }
}