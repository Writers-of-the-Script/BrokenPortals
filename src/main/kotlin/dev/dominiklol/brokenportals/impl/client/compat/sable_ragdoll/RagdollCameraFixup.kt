package dev.dominiklol.brokenportals.impl.client.compat.sable_ragdoll

import dev.ryanhcode.sable.Sable
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.thebrokenscript.brokencore.api.platform.PlatformUtil
import org.slf4j.LoggerFactory
import java.lang.reflect.Field

object RagdollCameraFixup {
    private val LOG = LoggerFactory.getLogger("Portal/RagdollCamera")

    private const val SEAT_CLASS = "dev.leo.sableplayerragdoll.entity.RagdollSeatEntity"
    private const val HELPER_CLASS = "dev.leo.sableplayerragdoll.neoforge.client.RagdollCameraHelper"

    private const val WATCH_TICKS = 200

    private const val RETRY_TICKS = 40

    @JvmField
    var debug = false

    private val loaded: Boolean by lazy { PlatformUtil.isModLoaded("sable") }

    private val pendingField: Field? by lazy {
        try {
            Class.forName(HELPER_CLASS).getDeclaredField("pendingCameraTicks").apply { isAccessible = true }
        } catch (_: ClassNotFoundException) {
            null
        } catch (t: Throwable) {
            LOG.warn("Sable Ragdolls' camera helper has changed; its camera won't be restored after crossing dimensions", t)
            null
        }
    }

    private var lastLevel: ClientLevel? = null
    private var watchLeft = 0

    fun init() {
        PlatformUtil.onClientTickEnd { tick() }
    }

    private fun tick() {
        if (!loaded) return
        val mc = Minecraft.getInstance()
        val level = mc.level
        if (level !== lastLevel) {
            if (lastLevel != null && level != null) {
                watchLeft = WATCH_TICKS
            }
            lastLevel = level
        }
        if (watchLeft <= 0) return
        watchLeft--

        val player = mc.player ?: return
        val seat = player.vehicle
        if (seat == null || seat.javaClass.name != SEAT_CLASS) {
            return
        }

        val sub = Sable.HELPER.getVehicleSubLevel(player)
        if (sub == null) {
            if (debug && watchLeft % 20 == 0) {
                val container = SubLevelContainer.getContainer(seat.level())
                val plot = container?.getPlot(seat.chunkPosition())
                LOG.info(
                    "[ragdoll camera] waiting: seat {} at {} in {} (player in {}), plot there: {}, sub-levels known: {}",
                    seat.id, seat.position(), seat.level().dimension().location(), level?.dimension()?.location(),
                    plot?.subLevel?.uniqueId, container?.allSubLevels?.size,
                )
            }
            if (debug && watchLeft == 0) {
                LOG.info("[ragdoll camera] gave up: the seat never showed up on a ship this client knows")
            }
            return
        }

        val field = pendingField ?: run { watchLeft = 0; return }
        try {
            field.setInt(null, RETRY_TICKS)
            if (debug) LOG.info("[ragdoll camera] seat on {} after the switch; restarting the ragdoll camera", sub.uniqueId)
        } catch (t: Throwable) {
            LOG.warn("Couldn't restart Sable Ragdolls' camera", t)
        }
        watchLeft = 0
    }
}
