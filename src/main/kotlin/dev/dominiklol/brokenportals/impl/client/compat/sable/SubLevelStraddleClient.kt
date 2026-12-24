package dev.dominiklol.brokenportals.impl.client.compat.sable

import com.mojang.blaze3d.vertex.PoseStack
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer
import dev.ryanhcode.sable.companion.math.Pose3d
import dev.ryanhcode.sable.companion.math.Pose3dc
import dev.ryanhcode.sable.network.client.SubLevelSnapshotInterpolator
import dev.ryanhcode.sable.sublevel.ClientSubLevel
import dev.ryanhcode.sable.sublevel.SubLevel
import dev.ryanhcode.sable.sublevel.render.dispatcher.SubLevelRenderDispatcher
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher
import net.minecraft.core.BlockPos
import net.minecraft.resources.ResourceKey
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.entity.BlockEntity
import net.minecraft.world.phys.Vec3
import net.thebrokenscript.brokencore.api.event.GameEvent.Companion.on
import net.thebrokenscript.brokencore.api.event.game.ClientEvents
import net.thebrokenscript.brokencore.api.platform.PlatformUtil
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
import dev.dominiklol.brokenportals.impl.client.crossdim.ClientDimensions
import dev.dominiklol.brokenportals.impl.compat.sable.StraddleEntities
import dev.dominiklol.brokenportals.impl.compat.sable.StraddleImages
import dev.dominiklol.brokenportals.impl.compat.sable.SubLevelStraddle
import dev.dominiklol.brokenportals.impl.compat.sable.network.SubLevelStraddleSync
import dev.dominiklol.brokenportals.impl.compat.sable.network.crossdim.DimStraddleSync
import org.joml.Quaterniond
import org.joml.Vector3d
import java.util.*

object SubLevelStraddleClient {
    private const val MAX_ENDED_TICKS = 100
    private const val STALE_TICKS = 60
    private const val CARRY_TICKS = 40

    private const val CUT_DEPTH = 0.01

    private val loaded: Boolean by lazy { PlatformUtil.isModLoaded("sable") }

    class Clip(@JvmField val p: Vec3, @JvmField val n: Vec3)

    class View(val portal: Long, var real: Clip, var q: Quaterniond, var t: Vector3d, var image: Clip) {
        var crossDim = false

        var exitDim: ResourceKey<Level>? = null
        var ended = false
        var endedAt = 0L
        var seenAt = 0L

        internal fun flip() {
            val inverse = Quaterniond(q).conjugate()
            val r = real
            real = image
            image = r
            t = inverse.transform(Vector3d(t)).negate()
            q = inverse
        }
    }

    private val views = HashMap<UUID, MutableList<View>>()
    private var level: ClientLevel? = null
    private var hooked = false

    @JvmStatic
    fun isEmpty(): Boolean = views.isEmpty() && remote.isEmpty()

    private val remote = HashMap<ResourceKey<Level>, HashMap<UUID, MutableList<View>>>()

    @JvmStatic
    fun onRemoteSync(m: DimStraddleSync) {
        if (!loaded || m.data.size < 13) return
        hook()
        val level = Minecraft.getInstance().level ?: return
        if (m.dim == level.dimension()) return
        if (level !== remoteLevel) {
            remote.clear()
            remoteLevel = level
        }
        val id = UUID(m.idMost, m.idLeast)
        val byId = remote.getOrPut(m.dim) { HashMap() }
        val list = byId.getOrPut(id) { ArrayList(1) }
        version++
        if (m.kind == SubLevelStraddleSync.START) {
            val fresh = fromData(m.portal, m.data).also {
                it.crossDim = true
                it.exitDim = level.dimension()
                it.seenAt = level.gameTime
            }
            val i = list.indexOfFirst { it.portal == m.portal }
            if (i < 0) list += fresh else list[i] = fresh
        } else {
            list.removeIf { it.portal == m.portal }
        }
        if (list.isEmpty()) byId.remove(id)
        if (byId.isEmpty()) remote.remove(m.dim)
    }

    private inline fun forEachRemote(action: (ClientSubLevel, View) -> Unit) {
        for ((dim, byId) in remote) {
            val world = ClientDimensions.get(dim) ?: continue
            val container = SubLevelContainer.getContainer(world.level) ?: continue
            for ((id, list) in byId) {
                val sub = container.getSubLevel(id) as? ClientSubLevel ?: continue
                if (sub.isRemoved) continue
                for (v in list) action(sub, v)
            }
        }
    }

    @JvmField
    var foreignPass = false

    @JvmStatic
    fun viewsOf(sub: ClientSubLevel): List<View>? = if (foreignPass) null else views[sub.uniqueId]

    class Foreign(@JvmField val sub: ClientSubLevel, @JvmField val view: View)

    @JvmStatic
    fun foreignFor(into: ClientLevel): List<Foreign> {
        if (views.isEmpty() && remote.isEmpty()) return emptyList()
        val dim = into.dimension()
        var out: MutableList<Foreign>? = null

        val home = level
        val container = home?.let { SubLevelContainer.getContainer(it) }
        if (home != null && into !== home && container != null) {
            for ((id, list) in views) {
                for (v in list) {
                    if (!v.crossDim || v.ended || v.exitDim != dim) continue
                    val sub = container.getSubLevel(id) as? ClientSubLevel ?: continue
                    if (sub.isRemoved) continue
                    (out ?: ArrayList<Foreign>(2).also { out = it }) += Foreign(sub, v)
                }
            }
        }

        forEachRemote { sub, v ->
            if (v.exitDim == dim && sub.level !== into) (out ?: ArrayList<Foreign>(2).also { out = it }) += Foreign(sub, v)
        }
        return out ?: emptyList()
    }

    @JvmStatic
    fun onSync(m: SubLevelStraddleSync) {
        if (!loaded || m.data.size < 13) return
        hook()
        val level = Minecraft.getInstance().level ?: return
        if (level !== this.level) {
            views.clear()
            this.level = level
        }
        StraddleImages.client = Images
        val now = level.gameTime
        val id = UUID(m.idMost, m.idLeast)
        val list = views.getOrPut(id) { ArrayList(1) }
        val existing = list.firstOrNull { it.portal == m.portal }
        version++

        when (m.kind) {
            SubLevelStraddleSync.START -> {
                val entrance = level.getBlockEntity(BlockPos.of(m.portal)) as? PortalControllerBlockEntity
                val fresh = fromData(m.portal, m.data).also {
                    it.crossDim = entrance?.isCrossDimension == true
                    it.exitDim = if (it.crossDim) entrance?.linkedDim else null
                }
                if (existing == null) {
                    list += fresh.also { it.seenAt = now }
                } else if (!existing.ended) {
                    existing.real = fresh.real; existing.image = fresh.image; existing.q = fresh.q; existing.t = fresh.t
                    existing.crossDim = fresh.crossDim
                    existing.exitDim = fresh.exitDim
                    existing.seenAt = now
                }
            }

            SubLevelStraddleSync.END -> {
                if (existing != null && !existing.ended) {
                    existing.ended = true
                    existing.endedAt = now
                }
                if (existing == null && list.isEmpty()) views.remove(id)
            }

            SubLevelStraddleSync.FLIP -> {
                val view = existing ?: fromData(m.portal, m.data).also { list += it }
                if (!view.ended) view.flip()
                view.ended = true
                view.endedAt = now
                view.seenAt = now
                if (m.data.size >= 14) carryHistory(level, id, m.data, m.data[13].toInt())
                StraddleEntities.onFlip(level, id, m.portal)
            }
        }
    }

    private class Carry(val before: Int, val q: Quaterniond, val t: Vector3d, var ticksLeft: Int)

    private val carries: MutableMap<SubLevelSnapshotInterpolator, Carry> = Collections.synchronizedMap(WeakHashMap())

    @Suppress("UnstableApiUsage")
    private fun carryHistory(level: ClientLevel, id: UUID, d: List<Double>, firstAfter: Int) {
        val container = SubLevelContainer.getContainer(level) ?: return
        val sub = container.allSubLevels.firstOrNull { it.uniqueId == id } ?: return
        val carry = Carry(firstAfter, Quaterniond(d[6], d[7], d[8], d[9]), Vector3d(d[10], d[11], d[12]), CARRY_TICKS)
        val interpolator = sub.interpolator
        synchronized(interpolator.buffer) {
            val buffer = interpolator.buffer
            for (i in buffer.indices) {
                val s = buffer[i]
                if (s.gameTick() < firstAfter) buffer[i] = SubLevelSnapshotInterpolator.Snapshot(s.gameTick(), mapped(carry, s.pose()))
            }
        }
        carries[interpolator] = carry
        sub.setInitialPosesFrom(container.interpolation)
    }

    @JvmStatic
    fun mapIncoming(interpolator: SubLevelSnapshotInterpolator, gameTick: Int, pose: Pose3dc): Pose3dc {
        if (carries.isEmpty()) return pose
        val carry = carries[interpolator] ?: return pose
        return if (gameTick < carry.before) mapped(carry, pose) else pose
    }

    private fun mapped(carry: Carry, pose: Pose3dc): Pose3d {
        val out = Pose3d(pose)
        carry.q.transform(out.position()).add(carry.t)
        out.orientation().premul(carry.q)
        return out
    }

    @JvmStatic
    fun drawImage(sub: ClientSubLevel, view: View, draw: Runnable) {
        if (view.crossDim) return
        drawMapped(sub, view, draw)
    }

    @JvmStatic
    fun drawForeign(sub: ClientSubLevel, view: View, draw: Runnable) = drawMapped(sub, view, draw)

    private fun drawMapped(sub: ClientSubLevel, view: View, draw: Runnable) {
        val live = sub.renderPose() as? Pose3d ?: return
        val saved = Pose3d(live)
        view.q.transform(live.position()).add(view.t)
        live.orientation().premul(view.q)
        try {
            draw.run()
        } finally {
            live.set(saved)
        }
    }

    @Suppress("UnstableApiUsage")
    @JvmStatic
    fun blockEntitySide(
        inner: SubLevelRenderDispatcher.BlockEntityRenderer, realPose: Pose3dc, views: List<View>, keep: View?,
    ): SubLevelRenderDispatcher.BlockEntityRenderer = object : SubLevelRenderDispatcher.BlockEntityRenderer {
        override fun renderSingleBE(blockEntity: BlockEntity, poseStack: PoseStack, partialTick: Float, cameraX: Double, cameraY: Double, cameraZ: Double) {
            val p = blockEntity.blockPos
            val c = realPose.transformPosition(Vec3(p.x + 0.5, p.y + 0.5, p.z + 0.5))
            val past = views.firstOrNull { v -> c.subtract(v.real.p).dot(v.real.n) < 0.0 }
            if (past === keep) inner.renderSingleBE(blockEntity, poseStack, partialTick, cameraX, cameraY, cameraZ)
        }

        override fun getBlockEntityRenderDispatcher(): BlockEntityRenderDispatcher = inner.blockEntityRenderDispatcher
    }

    private fun fromData(portal: Long, d: List<Double>): View {
        val dir = Vec3(d[3], d[4], d[5])
        val p = Vec3(d[0], d[1], d[2]).add(dir.scale(CUT_DEPTH))
        val q = Quaterniond(d[6], d[7], d[8], d[9])
        val t = Vector3d(d[10], d[11], d[12])
        val mp = q.transform(Vector3d(p.x, p.y, p.z)).add(t)
        val md = q.transform(Vector3d(dir.x, dir.y, dir.z))
        return View(
            portal,
            real = Clip(p, dir.scale(-1.0)),
            q = q, t = t,
            image = Clip(Vec3(mp.x, mp.y, mp.z), Vec3(md.x, md.y, md.z)),
        )
    }

    private var version = 0

    private object Images : StraddleImages.Source {
        private var builtFor = -1
        private var byId: Map<UUID, List<StraddleImages.Image>> = emptyMap()

        private fun current(): Map<UUID, List<StraddleImages.Image>> {
            if (builtFor != version) {
                builtFor = version
                byId = views.mapValues { (_, list) ->
                    list.map { v ->
                        StraddleImages.Image(
                            v.portal, v.real.p, v.real.n.scale(-1.0),
                            SubLevelStraddle.Mapping(Quaterniond(v.q), Vector3d(v.t)), v.crossDim,
                        )
                    }
                }
            }
            return byId
        }

        override fun imagesOf(sub: SubLevel): List<StraddleImages.Image>? {
            if (views.isEmpty() || sub.level !== level) return null
            return current()[sub.uniqueId]
        }

        override fun allImages(level: Level): Map<SubLevel, List<StraddleImages.Image>> {
            if (views.isEmpty() && remote.isEmpty()) return emptyMap()
            val out = HashMap<SubLevel, List<StraddleImages.Image>>()

            if (views.isNotEmpty() && level === this@SubLevelStraddleClient.level) {
                val container = SubLevelContainer.getContainer(level)
                if (container != null) {
                    for ((id, images) in current()) {
                        val sub = container.getSubLevel(id) ?: continue
                        if (!sub.isRemoved) out[sub] = images
                    }
                }
            }

            if (remote.isNotEmpty()) {
                val dim = level.dimension()
                val cache = remoteImages()
                forEachRemote { sub, v ->
                    if (v.exitDim != dim || sub.level === level) return@forEachRemote
                    val image = cache.getOrPut(v) {
                        StraddleImages.Image(
                            v.portal, v.real.p, v.real.n.scale(-1.0), SubLevelStraddle.Mapping(Quaterniond(v.q), Vector3d(v.t)),
                            crossDim = true, foreign = true,
                        )
                    }
                    out[sub] = (out[sub] ?: emptyList()) + image
                }
            }
            return out
        }

        private var remoteBuiltFor = -1
        private val remoteCache = IdentityHashMap<View, StraddleImages.Image>()

        private fun remoteImages(): IdentityHashMap<View, StraddleImages.Image> {
            if (remoteBuiltFor != version) {
                remoteBuiltFor = version
                remoteCache.clear()
            }
            return remoteCache
        }
    }

    private fun hook() {
        StraddleImages.client = Images
        if (hooked) return
        hooked = true
        ClientEvents.TICK_END.on { tick() }
    }

    private fun tick() {
        if (carries.isNotEmpty()) synchronized(carries) { carries.values.removeIf { --it.ticksLeft <= 0 } }
        pruneRemote()
        if (views.isEmpty()) return
        val level = Minecraft.getInstance().level
        if (level == null || level !== this.level) {
            views.clear()
            version++
            return
        }
        val now = level.gameTime
        val container = SubLevelContainer.getContainer(level)
        val it = views.entries.iterator()
        while (it.hasNext()) {
            val (id, list) = it.next()
            val sub = container?.allSubLevels?.firstOrNull { s -> s.uniqueId == id }
            val before = list.size
            list.removeIf { v ->
                if (!v.ended && now - v.seenAt > STALE_TICKS) {
                    v.ended = true
                    v.endedAt = now
                }
                when {
                    sub == null -> now - v.seenAt > STALE_TICKS
                    !v.ended -> false
                    now - v.endedAt > MAX_ENDED_TICKS -> true
                    else -> fullyKept(sub, v.real)
                }
            }
            if (list.size != before) version++
            if (list.isEmpty()) it.remove()
        }
    }

    private var remoteLevel: ClientLevel? = null

    private fun pruneRemote() {
        if (remote.isEmpty()) return
        val level = Minecraft.getInstance().level
        if (level == null || level !== remoteLevel) {
            remoteLevel = level
            remote.clear()
            version++
            return
        }
        val now = level.gameTime
        val dims = remote.values.iterator()
        while (dims.hasNext()) {
            val byId = dims.next()
            byId.values.forEach { list -> list.removeIf { now - it.seenAt > STALE_TICKS } }
            byId.values.removeIf { it.isEmpty() }
            if (byId.isEmpty()) dims.remove()
        }
    }

    private fun fullyKept(sub: ClientSubLevel, clip: Clip): Boolean {
        val pose = sub.renderPose()
        val b = sub.plot.boundingBox
        for (i in 0 until 8) {
            val corner = pose.transformPosition(
                Vec3(
                    if (i and 1 == 0) b.minX().toDouble() else b.maxX() + 1.0,
                    if (i and 2 == 0) b.minY().toDouble() else b.maxY() + 1.0,
                    if (i and 4 == 0) b.minZ().toDouble() else b.maxZ() + 1.0,
                )
            )
            if (corner.subtract(clip.p).dot(clip.n) < -1.0e-3) return false
        }
        return true
    }
}