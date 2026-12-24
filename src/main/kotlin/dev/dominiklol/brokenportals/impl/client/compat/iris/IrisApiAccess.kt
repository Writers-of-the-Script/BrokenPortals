package dev.dominiklol.brokenportals.impl.client.compat.iris

import net.irisshaders.iris.api.v0.IrisApi

internal object IrisApiAccess {
    fun packInUse(): Boolean = IrisApi.getInstance().isShaderPackInUse
    fun shadowPass(): Boolean = IrisApi.getInstance().isRenderingShadowPass
}