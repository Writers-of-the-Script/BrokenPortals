package dev.dominiklol.brokenportals.impl.client.compat.simulated

import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.vertex.PoseStack
import dev.simulated_team.simulated.SimulatedClient
import net.createmod.catnip.outliner.Outliner
import net.createmod.catnip.render.DefaultSuperRenderTypeBuffer
import net.minecraft.client.Minecraft
import net.minecraft.world.phys.Vec3
import net.thebrokenscript.brokencore.api.platform.PlatformUtil
import java.util.*

object StaffPortalRender {
    private val loaded: Boolean by lazy { PlatformUtil.isModLoaded("sable") && PlatformUtil.isModLoaded("simulated") }

    @JvmField
    var inPortal = false

    private val focus = HashMap<UUID, Vec3>()

    @JvmStatic
    fun render(partial: Float) {
        if (!loaded) return
        Impl.render(partial)
    }

    @JvmStatic
    fun focus(player: UUID, compute: () -> Vec3): Vec3 {
        if (inPortal) focus[player]?.let { return it }
        return compute().also { if (!inPortal) focus[player] = it }
    }

    private object Impl {
        fun render(partial: Float) {
            val mc = Minecraft.getInstance()
            if (mc.options.hideGui || mc.level == null) return
            val pose = PoseStack()
            inPortal = true
            try {
                SimulatedClient.PHYSICS_STAFF_CLIENT_HANDLER.onRender(pose)
                val buffer = DefaultSuperRenderTypeBuffer.getInstance()
                Outliner.getInstance()
                    .renderOutlines(pose, buffer, mc.gameRenderer.mainCamera.position, partial)
                buffer.draw()
            } finally {
                inPortal = false
                RenderSystem.enableCull()
            }
        }
    }
}
