package dev.dominiklol.brokenportals.impl.client.terrain

import com.mojang.logging.LogUtils
import dev.dominiklol.brokenportals.api.PortalPlane
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.renderer.LevelRenderer
import net.minecraft.client.renderer.culling.Frustum
import net.minecraft.core.BlockPos
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import net.thebrokenscript.brokencore.api.platform.PlatformUtil
import org.joml.Matrix4f
import kotlin.math.min

interface PortalTerrain {
    fun beginFrame()

    fun setPass(key: Long?, view: Matrix4f?, recursive: RecursivePass? = null) {}

    data class RecursivePass(
        val exit: PortalPlane,
        val projection: Matrix4f,
        val minX: Float,
        val maxX: Float,
        val minY: Float,
        val maxY: Float,
    ) {
        fun focus(camera: Vec3): Vec3 = exit.closestOnPlane(camera)
    }

    fun prepare(lr: LevelRenderer, level: ClientLevel, vPos: Vec3, warmFrustum: Frustum, twistBounds: AABB? = null): Any?

    fun beginFace(
        lr: LevelRenderer, level: ClientLevel, vPos: Vec3, faceFrustum: Frustum, prepared: Any?, exit: PortalPlane? = null, twistBounds: AABB? = null
    ): Boolean

    fun endFace(lr: LevelRenderer)

    fun drawTranslucent(eye: Vec3, draw: () -> Unit) = draw()

    fun interrupted() {}

    fun isSectionReady(lr: LevelRenderer, pos: BlockPos): Boolean

    fun onFarChunkLoaded(level: ClientLevel, x: Int, z: Int) {}

    fun onFarChunkUnloaded(level: ClientLevel, x: Int, z: Int, replaced: Boolean) {}

    fun driveSecondary(lr: LevelRenderer, level: ClientLevel, vPos: Vec3) {}

    fun captureMainView(lr: LevelRenderer) {}

    fun mainViewSees(lr: LevelRenderer, level: ClientLevel, box: AABB): Boolean? = null

    fun stats(): String

    companion object {
        private const val NESTED_BLOCKS = 128f

        internal var reach = NESTED_BLOCKS

        internal fun reachOf(depth: Int): Float {
            val full = Minecraft.getInstance().options.effectiveRenderDistance * 16f
            return if (depth <= 1) full else min(full, NESTED_BLOCKS)
        }

        const val REUSE_FRAMES = 10

        val active: PortalTerrain by lazy {
            val sodium = sodiumPresent()
            LogUtils.getLogger().info("[portal] terrain backend: {}", if (sodium) "sodium" else "vanilla")
            if (sodium) {
                Class.forName("dev.dominiklol.brokenportals.impl.client.compat.sodium.SodiumTerrain")
                    .getField("INSTANCE").get(null) as PortalTerrain
            } else {
                VanillaTerrain
            }
        }

        private fun sodiumPresent(): Boolean {
            if (PlatformUtil.isModLoadedEarly("sodium")) return true
            return try {
                Class.forName("net.caffeinemc.mods.sodium.client.SodiumClientMod", false, PortalTerrain::class.java.classLoader)
                true
            } catch (_: ClassNotFoundException) {
                false
            }
        }
    }
}
