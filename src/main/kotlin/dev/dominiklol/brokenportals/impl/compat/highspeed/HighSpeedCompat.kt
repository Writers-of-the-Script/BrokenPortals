package dev.dominiklol.brokenportals.impl.compat.highspeed

import com.mojang.logging.LogUtils
import dev.dominiklol.brokenportals.api.PortalTransform
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.player.Player
import net.minecraft.world.phys.Vec3
import net.thebrokenscript.brokencore.api.platform.PlatformUtil
import java.lang.reflect.Field
import java.lang.reflect.Method

internal object HighSpeedCompat {
    private val LOGGER = LogUtils.getLogger()
    private val loaded by lazy { PlatformUtil.isModLoaded("highspeedlib") }
    private const val ROOT = "com.maxwell.highspeedlib."

    private fun type(name: String): Class<*> =
        Class.forName(ROOT + name, false, HighSpeedCompat::class.java.classLoader)

    private data class ClientAccess(val sliding: Field, val direction: Field)
    private data class ServerAccess(val state: Method, val movement: Method, val sliding: Field, val direction: Field)

    private val client by lazy {
        if (!loaded) null else guarded("client binding") {

            val handler = type("client.logic.ClientSlideHandler")
            ClientAccess(
                handler.getDeclaredField("clientIsSliding").apply { isAccessible = true },
                handler.getDeclaredField("lockedSlideDir").apply { isAccessible = true },
            )

        }
    }

    private val server by lazy {
        if (!loaded) null else guarded("server binding") {

            val manager = type("common.logic.state.PlayerStateManager")
            val state = type("common.logic.state.PlayerLogicState")
            val movement = type("common.logic.state.PlayerMovementState")
            ServerAccess(manager.getMethod("getState", Player::class.java), state.getMethod("getMovement"),
                movement.getField("isSliding"), movement.getField("slideDir"))

        }
    }

    private val reported = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    private fun <T> guarded(operation: String, action: () -> T): T? {
        return try {
            action()
        } catch (e: Exception) {
            if (reported.add(operation)) LOGGER.warn("High Speed Library compatibility failed: $operation", e)
            null
        } catch (e: LinkageError) {
            if (reported.add(operation)) LOGGER.warn("High Speed Library compatibility failed: $operation", e)
            null
        }
    }

    fun captureClient(): Vec3? {
        val a = client ?: return null
        return guarded("client read") {
            if (a.sliding.getBoolean(null)) a.direction.get(null) as? Vec3 else null
        }
    }

    fun mapClient(t: PortalTransform) {
        val a = client ?: return
        guarded("client mapping") {
            if (a.sliding.getBoolean(null)) {
                val dir = a.direction.get(null) as? Vec3
                if (dir != null) a.direction.set(null, t.vector(dir))
            }
        }
    }

    fun restoreClient(before: Vec3?, expected: Vec3?) {
        if (before == null || expected == null) return
        val a = client ?: return
        guarded("client rollback") {
            if (a.sliding.getBoolean(null) && a.direction.get(null) === expected) {
                a.direction.set(null, before)
            }
        }
    }

    fun mapServer(player: ServerPlayer, t: PortalTransform) {
        val a = server ?: return
        guarded("server mapping") {
            val state = a.state.invoke(null, player)
            val movement = a.movement.invoke(state)
            if (a.sliding.getBoolean(movement)) {
                val dir = a.direction.get(movement) as? Vec3
                if (dir != null) a.direction.set(movement, t.vector(dir))
            }
        }
    }
}
