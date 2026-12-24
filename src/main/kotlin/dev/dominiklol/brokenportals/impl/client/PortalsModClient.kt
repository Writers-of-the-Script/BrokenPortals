package dev.dominiklol.brokenportals.impl.client

import dev.dominiklol.brokenportals.api.client.surface.PortalClientApi
import dev.dominiklol.brokenportals.impl.client.compat.iris.IrisCustomLayerClip
import dev.dominiklol.brokenportals.impl.client.crossdim.CrossDimClient
import dev.dominiklol.brokenportals.impl.client.debug.GlErrorTrace
import dev.dominiklol.brokenportals.impl.client.light.PortalLight
import dev.dominiklol.brokenportals.impl.compat.sable.SubLevelClipVeil
import net.thebrokenscript.brokencore.api.platform.PlatformUtil
import net.thebrokenscript.brokencore.impl.internal.PortalInternalClientAPI

object PortalsModClient {
    fun init() {
        CrossDimClient.init()
        PortalLight.init()
        GlErrorTrace.init()
        IrisCustomLayerClip.install()

        PortalInternalClientAPI.registerRenderCheck {
            PortalClientApi.isRenderingPortal()
        }

        if (PlatformUtil.isModLoadedEarly("sable")) SubLevelClipVeil.init()
    }
}