/*
 * Rim geometry and basis adapted from IPSable (ipl.sable.transit.IplStraddlePortalRim),
 * Copyright the IPSable authors, licensed under the Apache License 2.0. Modified for The Broken Script.
 */
package dev.dominiklol.brokenportals.impl.compat.sable

import net.minecraft.server.level.ServerLevel
import net.thebrokenscript.brokencore.api.event.GameEvent.Companion.on
import net.thebrokenscript.brokencore.api.event.game.ServerEvents
import net.thebrokenscript.brokencore.api.platform.PlatformUtil
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
import dev.dominiklol.brokenportals.impl.compat.sable.natives.PortalRapierNatives
import dev.dominiklol.brokenportals.impl.compat.sable.physics.PortalFusedStep
import org.joml.Matrix3d
import org.joml.Quaterniond
import org.joml.Vector3d
import org.slf4j.LoggerFactory

object PortalRims {
    private val loaded: Boolean by lazy { PlatformUtil.isModLoaded("sable") }

    @JvmField
    var enabled = true

    @JvmStatic
    fun ensure(level: ServerLevel, portal: PortalControllerBlockEntity) {
        if (!loaded || !enabled) return
        Impl.ensure(level, portal)
    }

    @JvmStatic
    fun portalRemoved(level: ServerLevel, portal: PortalControllerBlockEntity) {
        if (!loaded) return
        Impl.remove(level, portal.blockPos.asLong())
    }

    private object Impl {
        private val LOG = LoggerFactory.getLogger("Portal/SableRims")

        private const val RIM_WIDTH = 1.0 / 64.0
        private const val HALF_THICKNESS = 1.0 / 128.0

        private const val FORGET_TICKS = 20L

        private data class Geometry(
            val cx: Double, val cy: Double, val cz: Double,
            val nx: Double, val ny: Double, val nz: Double,
            val wx: Double, val wy: Double, val wz: Double,
            val hw: Double, val hh: Double,
        )

        private data class Key(val level: ServerLevel, val portal: Long)

        private class Rim(val scene: Long, val id: Int, var geometry: Geometry, var seenAt: Long)

        private val rims = HashMap<Key, Rim>()
        private var hooked = false

        private fun hook() {
            if (hooked) return
            hooked = true
            ServerEvents.TICK_END.on { reap() }
            ServerEvents.STOP.on { rims.clear() }
        }

        fun ensure(level: ServerLevel, portal: PortalControllerBlockEntity) {
            if (!PortalRapierNatives.isAvailable || portal.isRemoved || portal.isInfinite) return

            if (!portal.hasOpenAperture) {
                remove(level, portal.blockPos.asLong())
                return
            }

            val scene = PortalFusedStep.sceneHandle(level)
            if (scene == 0L) return
            hook()

            val key = Key(level, portal.blockPos.asLong())
            val g = geometry(portal)
            val now = level.gameTime
            val rim = rims[key]

            if (rim != null && rim.scene == scene) {
                rim.seenAt = now
                if (rim.geometry == g) return
                if (rim.geometry.hw == g.hw && rim.geometry.hh == g.hh) {
                    rim.geometry = g
                    place(scene, rim.id, g)
                    return
                }
            }
            if (rim != null) {
                removeNative(level, rim)
                rims.remove(key)
            }

            val id = try {
                PortalRapierNatives.createPortalRim(scene, 2.0 * g.hw, 2.0 * g.hh, RIM_WIDTH, HALF_THICKNESS)
            } catch (t: Throwable) {
                LOG.error("Creating a portal rim failed", t)
                -1
            }
            if (id == -1) return
            place(scene, id, g)
            rims[key] = Rim(scene, id, g, now)
        }

        fun remove(level: ServerLevel, portal: Long) {
            val rim = rims.remove(Key(level, portal)) ?: return
            removeNative(level, rim)
        }

        private fun reap() {
            if (rims.isEmpty()) return
            val it = rims.entries.iterator()
            while (it.hasNext()) {
                val (key, rim) = it.next()
                val stale = !enabled || key.level.gameTime - rim.seenAt > FORGET_TICKS ||
                    PortalFusedStep.sceneHandle(key.level) != rim.scene
                if (!stale) continue
                removeNative(key.level, rim)
                it.remove()
            }
        }

        private fun removeNative(level: ServerLevel, rim: Rim) {
            if (!level.server.isRunning || PortalFusedStep.sceneHandle(level) != rim.scene) return
            try {
                PortalRapierNatives.removePortalRim(rim.scene, rim.id)
            } catch (t: Throwable) {
                LOG.error("Removing a portal rim failed", t)
            }
        }

        private fun geometry(portal: PortalControllerBlockEntity): Geometry {
            val ap = SubLevelStraddle.Aperture.of(portal.portalPlane)
            return Geometry(ap.c.x, ap.c.y, ap.c.z, ap.n.x, ap.n.y, ap.n.z, ap.w.x, ap.w.y, ap.w.z, ap.hw, ap.hh)
        }

        private fun place(scene: Long, id: Int, g: Geometry) {
            val y = Vector3d(g.nx, g.ny, g.nz).normalize()
            val x = Vector3d(g.wx, g.wy, g.wz).normalize()
            val z = Vector3d(x).cross(y).normalize()
            val basis = Matrix3d(x.x, x.y, x.z, y.x, y.y, y.z, z.x, z.y, z.z)
            val q = Quaterniond().setFromNormalized(basis)
            PortalRapierNatives.setPortalRimTransform(scene, id, g.cx, g.cy, g.cz, q.x, q.y, q.z, q.w)
        }
    }
}
