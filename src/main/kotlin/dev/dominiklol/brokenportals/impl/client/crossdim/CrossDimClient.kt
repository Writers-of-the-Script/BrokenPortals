package dev.dominiklol.brokenportals.impl.client.crossdim

import dev.dominiklol.brokenportals.api.client.surface.PortalClientApi
import dev.dominiklol.brokenportals.impl.client.compat.sable_ragdoll.RagdollCameraFixup
import dev.dominiklol.brokenportals.impl.client.renderer.PortalRoll
import net.thebrokenscript.brokencore.api.client.shader.PostShaderManager
import net.thebrokenscript.brokencore.api.platform.PlatformUtil

object CrossDimClient {
    fun init() {
        PlatformUtil.onClientTickEnd {
            ClientDimensions.tick()
            SeamlessDimSwitch.tick()
        }
        RagdollCameraFixup.init()

        PlatformUtil.onComputeCameraAngles { angles ->
            val a = PortalRoll.adjust(angles.yaw, angles.pitch, angles.roll) ?: return@onComputeCameraAngles
            angles.yaw = a.x
            angles.pitch = a.y
            angles.roll = a.z
        }

        PostShaderManager.suppress = { PortalClientApi.isRenderingPortal() }
    }
}
