package dev.dominiklol.brokenportals.impl.client.compat.iris

import net.thebrokenscript.brokencore.impl.compat.sodium.BCShaderLoader
import dev.dominiklol.brokenportals.impl.compat.iris.PortalClipShaderPatch

object IrisCustomLayerClip {
    private var installed = false

    @JvmStatic
    fun install() {
        if (installed) return
        installed = true
        BCShaderLoader.irisVertexPatches += PortalClipShaderPatch::patchVertexLike
    }
}