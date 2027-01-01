package dev.dominiklol.brokenportals.impl.client.renderer

import com.mojang.logging.LogUtils
import dev.dominiklol.brokenportals.api.PortalPlane
import dev.dominiklol.brokenportals.api.PortalSide
import dev.dominiklol.brokenportals.api.PortalTransform
import dev.dominiklol.brokenportals.api.client.ClientPortalRegistry
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
import dev.dominiklol.brokenportals.impl.client.crossdim.ClientDimensions
import dev.dominiklol.brokenportals.impl.client.handling.PortalRouteClient
import dev.dominiklol.brokenportals.impl.client.renderer.PortalRenderer.Job
import dev.dominiklol.brokenportals.impl.client.renderer.PortalRenderer.ON_PLANE_EPSILON
import dev.dominiklol.brokenportals.impl.client.renderer.PortalRenderer.ProjectedFace
import dev.dominiklol.brokenportals.impl.client.renderer.PortalRenderer.View
import dev.dominiklol.brokenportals.impl.client.renderer.PortalRenderer.clipProjectedQuad
import dev.dominiklol.brokenportals.impl.client.renderer.PortalRenderer.debugSkips
import dev.dominiklol.brokenportals.impl.client.renderer.PortalRenderer.frame
import dev.dominiklol.brokenportals.impl.client.renderer.PortalRenderer.frameEye
import dev.dominiklol.brokenportals.impl.client.renderer.PortalRenderer.geometryTwist
import dev.dominiklol.brokenportals.impl.client.renderer.PortalRenderer.isWallPlane
import dev.dominiklol.brokenportals.impl.client.renderer.PortalRenderer.maxViewDistance
import dev.dominiklol.brokenportals.impl.client.renderer.PortalRenderer.nearKeepDistance
import dev.dominiklol.brokenportals.impl.client.renderer.PortalRenderer.priorityRayLength
import dev.dominiklol.brokenportals.impl.client.renderer.PortalRenderer.samePortal
import dev.dominiklol.brokenportals.impl.client.terrain.PortalTerrain
import dev.dominiklol.brokenportals.impl.routing.PortalRoutes
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.renderer.LevelRenderer
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.GlobalPos
import net.minecraft.core.SectionPos
import net.minecraft.resources.ResourceKey
import net.minecraft.util.Mth
import net.minecraft.world.level.Level
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import org.joml.Matrix4f
import org.joml.Vector3f
import org.joml.Vector4f
import kotlin.math.*

internal class PortalJobCollector {
    private companion object {
        const val MAX_JOBS_PER_VIEW = 12

        const val TILE = 16.0
        const val TILE_MIN_SIZE = 48.0
        const val TILE_SLAB = 1.0
        const val TILE_PAST = 0.15
        const val PRIORITY_GRID = 3

        const val PAIR_RETRY_FRAMES = 40
        const val PAIR_RETRIES_PER_FRAME = 8
        const val INDEX_BATCH_FRAMES = 20

        const val MAX_TILE_LAYOUTS = 4
        const val MAX_CACHED_TILES = 8192
        const val LOCAL_PLANE_SNAP = 16.0
        const val CLASH_OVERLAP = 0.5
        const val CLASH_EPSILON = 1e-6

        private val PRIORITY_COMPASS = arrayOf(Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST)
        private val AXES: Array<Direction.Axis> = Direction.Axis.VALUES
    }

    private var lastSkipLog = 0L
    var logSkipsThisFrame = false
        private set
    private var skipLogFrame = -1

    private val logger = LogUtils.getLogger()

    internal class CullInfo(val plane: PortalPlane) {
        val bounds: AABB = plane.quadBox.inflate(0.05)
    }

    internal class PairInfo(
        val a: PortalControllerBlockEntity,
        b: PortalControllerBlockEntity,
        world: ClientDimensions.World?,
        val order: Int,
        private var pairedTransform: PortalTransform?,
        mirror: Boolean = false,
    ) {
        var b = b
            private set
        var world = world
            private set
        var mirror = mirror
            private set
        var retired = false
        var indexedBounds: AABB? = null

        val planeA: PortalPlane get() = a.portalPlane
        val planeB: PortalPlane get() = b.portalPlane

        val keyA: Long = portalKey(a)

        private var cull = CullInfo(planeA)

        val transform: PortalTransform
            get() = if (mirror) PortalTransform.reflection(planeA) else a.transformTo(b) ?: checkNotNull(pairedTransform)

        fun updateDestination(
            b: PortalControllerBlockEntity, world: ClientDimensions.World?,
            transform: PortalTransform?, mirror: Boolean,
        ) {
            this.b = b
            this.world = world
            this.mirror = mirror
            pairedTransform = transform
        }

        val available: Boolean
            get() = !retired && !a.isRemoved && !b.isRemoved && a.mirror == mirror && world?.closed != true

        val cullBox: AABB get() = currentCull().bounds

        fun currentCull(): CullInfo {
            val plane = planeA
            if (plane !== cull.plane) cull = CullInfo(plane)
            return cull
        }

        val openSide: Int
            get() = when (a.side) {
                PortalSide.BOTH -> 0
                PortalSide.FRONT -> a.planeForward.axisDirection.step
                PortalSide.BACK -> -a.planeForward.axisDirection.step
            }

        fun accepts(p: Vec3): Boolean {
            val side = openSide
            return side == 0 || planeA.signedDistance(p) * side > 0.0
        }
    }

    private data class TargetChunk(val dimension: ResourceKey<Level>, val x: Int, val z: Int)

    private fun targetChunk(target: GlobalPos): TargetChunk {
        val pos = target.pos()
        return TargetChunk(target.dimension(), pos.x shr 4, pos.z shr 4)
    }

    private class PairCache {
        val sources = LinkedHashMap<BlockPos, PortalControllerBlockEntity>()
        val order = HashMap<BlockPos, Int>()
        var nextOrder = 0
        val pairs = LinkedHashMap<BlockPos, PairInfo>()
        var snapshot: List<PairInfo>? = null
        val targets = HashMap<BlockPos, Set<GlobalPos>>()
        val dependents = HashMap<GlobalPos, MutableSet<BlockPos>>()
        val chunkDependents = HashMap<TargetChunk, MutableSet<BlockPos>>()
        val dirty = LinkedHashSet<BlockPos>()
        val retries = LinkedHashMap<BlockPos, Int>()
        val unindexed = LinkedHashSet<PairInfo>()
        var index: PortalPairIndex? = null
        var indexFrame = 0
        var indexDirty = false
        var lastRetryFrame = Int.MIN_VALUE
    }

    private val pairCaches = HashMap<ClientLevel, PairCache>()

    fun invalidatePairs() {
        pairCaches.clear()
        PortalOcclusionQueries.invalidateAll()
    }

    fun controllerChanged(portal: PortalControllerBlockEntity) {
        val level = portal.level as? ClientLevel ?: return
        val pos = portal.blockPos

        pairCaches[level]?.let { cache ->

            if (!portal.isRemoved) {
                cache.sources[pos] = portal
                cache.dirty.add(pos)
            } else if (cache.sources[pos] === portal) {
                cache.sources.remove(pos)
                cache.dirty.add(pos)
            }
        }

        val address = GlobalPos.of(level.dimension(), pos)
        for (cache in pairCaches.values) cache.dependents[address]?.let(cache.dirty::addAll)
    }

    fun routeChanged(master: GlobalPos) {
        for ([level, cache] in pairCaches) {

            if (level.dimension() == master.dimension() && master.pos() in cache.sources) {
                cache.dirty.add(master.pos())
            }
        }
    }

    fun chunkChanged(level: ClientLevel, x: Int, z: Int) {
        val chunk = TargetChunk(level.dimension(), x, z)
        for (cache in pairCaches.values) cache.chunkDependents[chunk]?.let(cache.dirty::addAll)
    }

    fun dimensionChanged(dimension: ResourceKey<Level>) {
        for (cache in pairCaches.values) {
            for ([target, sources] in cache.dependents) {
                if (target.dimension() == dimension) cache.dirty.addAll(sources)
            }
        }
    }

    fun prunePairCaches(home: ClientLevel) {
        pairCaches.keys.retainAll { it === home || ClientDimensions.all.any { w -> w.level === it } }
    }

    internal fun pairs(level: ClientLevel): List<PairInfo> {
        val cache = cache(level)
        return cache.snapshot ?: cache.pairs.values.toList().also { cache.snapshot = it }
    }

    private fun cache(level: ClientLevel): PairCache {
        PortalRouteClient.expirePredictions()

        val cache = pairCaches.getOrPut(level) {
            PairCache().also { fresh ->
                for (portal in ClientPortalRegistry.snapshot(level)) {
                    fresh.sources.putIfAbsent(portal.blockPos, portal)
                }
                fresh.dirty.addAll(fresh.sources.keys)
            }
        }

        queueRetries(cache)

        if (cache.dirty.isEmpty()) return cache

        val profiler = Minecraft.getInstance().profiler
        profiler.push("portal_refresh_pairs")
        try {
            val dirty = cache.dirty.toList()
            cache.dirty.clear()
            for (pos in dirty) refreshPair(level, cache, pos)
        } finally {
            profiler.pop()
        }
        return cache
    }

    private fun queueRetries(cache: PairCache) {
        if (cache.lastRetryFrame == frame || cache.retries.isEmpty()) return

        cache.lastRetryFrame = frame

        val it = cache.retries.entries.iterator()
        var budget = PAIR_RETRIES_PER_FRAME

        while (budget > 0 && it.hasNext()) {
            val [pos, dueFrame] = it.next()
            if (frame - dueFrame < 0) break
            it.remove()
            cache.dirty.add(pos)
            budget--
        }
    }

    private fun updateDependencies(cache: PairCache, pos: BlockPos, next: Set<GlobalPos>) {
        val previous = cache.targets[pos].orEmpty()
        if (previous == next) return

        for (target in previous) {
            val sources = cache.dependents[target] ?: continue
            sources.remove(pos)
            if (sources.isEmpty()) cache.dependents.remove(target)
        }

        for (target in previous) {
            val chunk = targetChunk(target)
            val sources = cache.chunkDependents[chunk] ?: continue
            sources.remove(pos)
            if (sources.isEmpty()) cache.chunkDependents.remove(chunk)
        }

        if (next.isEmpty()) {
            cache.targets.remove(pos)
        } else {
            cache.targets[pos] = next

            for (target in next) {
                cache.dependents.getOrPut(target) { HashSet() }.add(pos)
                cache.chunkDependents.getOrPut(targetChunk(target)) { HashSet() }.add(pos)
            }
        }
    }

    private fun refreshPair(level: ClientLevel, cache: PairCache, pos: BlockPos) {
        cache.retries.remove(pos)
        val a = cache.sources[pos]
        if (a == null || a.isRemoved || !a.shouldRender) {
            updateDependencies(cache, pos, emptySet())
            removePair(cache, pos)
            if (a == null || a.isRemoved) cache.order.remove(pos)
            return
        }
        if (a.mirror) {
            updateDependencies(cache, pos, emptySet())
            putPair(cache, a, a, null, null, mirror = true)
            return
        }

        val targets = setOfNotNull(PortalRoutes.configured(a), PortalRouteClient.rememberedDestination(a))
        updateDependencies(cache, pos, targets)
        val route = PortalRouteClient.destination(a)
        if (route == null) {
            removePair(cache, pos)
            return
        }

        val crossDimension = route.dimension() != level.dimension()
        val world = if (crossDimension) ClientDimensions.worldFor(route.dimension()) else null
        val targetLevel = if (crossDimension) world?.level else level
        val targetPos = route.pos()
        @Suppress("DEPRECATION")
        val b = if (targetLevel != null && targetLevel.hasChunkAt(targetPos)) {
            targetLevel.getBlockEntity(targetPos) as? PortalControllerBlockEntity
        } else null

        if (b == null || b.isRemoved) {
            cache.retries[pos] = frame + PAIR_RETRY_FRAMES
            removePair(cache, pos)
            if (debugSkips) logger.info("[portal] {} skipped: destination {} is unavailable", pos, route)
            return
        }

        val transform = if (PortalRoutes.matches(a, b)) a.transformTo(b) else null
        if (transform == null || (!crossDimension && !a.mounted && !b.mounted && quadsClash(a.portalPlane, b.portalPlane))) {
            removePair(cache, pos)
            return
        }

        putPair(cache, a, b, world, transform)
    }

    private fun removePair(cache: PairCache, pos: BlockPos) {
        val old = cache.pairs.remove(pos) ?: return
        old.retired = true
        cache.unindexed.remove(old)
        cache.snapshot = null
        if (old.indexedBounds != null) cache.indexDirty = true
        if (cache.pairs.isEmpty()) {
            cache.index = null
            cache.indexDirty = false
        }
    }

    private fun putPair(
        cache: PairCache, a: PortalControllerBlockEntity, b: PortalControllerBlockEntity,
        world: ClientDimensions.World?, transform: PortalTransform?, mirror: Boolean = false,
    ) {
        val pos = a.blockPos
        val old = cache.pairs[pos]
        if (old != null && old.a === a) {
            old.updateDestination(b, world, transform, mirror)
            if (old.indexedBounds != old.cullBox || a.dynamicGeometry || a.isInfinite) cache.unindexed.add(old)
            return
        }

        removePair(cache, pos)
        val order = cache.order.getOrPut(pos) { cache.nextOrder++ }
        val pair = PairInfo(a, b, world, order, transform, mirror)
        cache.pairs[pos] = pair
        cache.unindexed.add(pair)
        cache.snapshot = null
    }

    private fun pairIndex(cache: PairCache): PortalPairIndex {
        val existing = cache.index
        if (existing != null && (frame - cache.indexFrame < INDEX_BATCH_FRAMES ||
                (!cache.indexDirty && cache.unindexed.none { !it.a.dynamicGeometry && !it.a.isInfinite }))) {
            return existing
        }

        cache.unindexed.clear()

        val static = ArrayList<PairInfo>(cache.pairs.size)

        for (pair in cache.pairs.values) {
            if (pair.a.dynamicGeometry || pair.a.isInfinite) {
                cache.unindexed.add(pair)
                pair.indexedBounds = null
            } else {
                pair.indexedBounds = pair.cullBox
                static.add(pair)
            }
        }

        cache.indexFrame = frame
        cache.indexDirty = false
        return PortalPairIndex(static).also { cache.index = it }
    }

    @JvmRecord
    private data class Candidate(val p: PairInfo, val plane: PortalPlane, val side: Int, val dist: Double, val projection: ScreenProjection?)

    fun collectJobs(
        level: ClientLevel, view: View, cameraYaw: Float? = null, mainRenderer: LevelRenderer? = null,
    ): List<Job> {
        val profiler = Minecraft.getInstance().profiler
        profiler.push("portal_collect_jobs")
        return try {
            collect(level, view, cameraYaw, mainRenderer)
        } finally {
            profiler.pop()
        }
    }

    private fun collect(
        level: ClientLevel, view: View, cameraYaw: Float?, mainRenderer: LevelRenderer?,
    ): List<Job> {
        val cache = cache(level)
        if (cache.pairs.isEmpty()) return emptyList()
        val jobs = ArrayList<Job>()

        val normalDist = if (maxViewDistance > 0.0) maxViewDistance
        else Minecraft.getInstance().options.renderDistance().get() * 16.0

        val maxDist = if (view.depth == 0) normalDist else {
            val toExit = view.exitPlane?.closestOnPlane(view.pos)?.distanceTo(view.pos) ?: 0.0
            min(normalDist, PortalTerrain.limit(normalDist.toFloat(), toExit.toFloat()).toDouble())
        }

        if (debugSkips && view.depth == 0 && skipLogFrame != frame) {
            val now = System.currentTimeMillis()
            if (now - lastSkipLog > 1000) {
                lastSkipLog = now
                skipLogFrame = frame
            }
        }
        val logSkips = debugSkips && skipLogFrame == frame
        if (view.depth == 0) logSkipsThisFrame = logSkips

        fun skip(a: PortalControllerBlockEntity, why: String) {
            if (logSkips) logger.info(
                "[portal] {} in {} at depth {} skipped: {}", a.blockPos, level.dimension().location(), view.depth, why
            )
        }

        val profiler = Minecraft.getInstance().profiler
        val exit = view.exit
        val exitKey = if (exit == null) Long.MIN_VALUE else portalKey(exit)
        fun isExit(p: PairInfo) = p.keyA == exitKey && samePortal(p.a, exit)

        val twisted = view.via?.let { geometryTwist(it) } != null
        val screenTests = view.depth > 0 && !twisted

        val maxDistSq = maxDist * maxDist
        val mainEye = frameEye.takeIf { view.depth > 0 && view.foreign == 0 }
        profiler.push("pair_index")

        val index = pairIndex(cache)
        val scan = index.query(view.cull, view.pos, mainEye, maxDistSq, cache.unindexed)
        profiler.pop()

        val viewProjection = Matrix4f(view.projection).mul(view.view)

        var tooFarCount = 0
        var outsideFrustumCount = 0
        val outsideFrustum = ArrayList<String>()
        profiler.push("filter")
        val candidates = ArrayList<Candidate>()
        for (p in scan) {
            val a = p.a
            if (!p.available || !a.shouldRender || isExit(p)) continue
            if (!p.mirror && p.world == null && (a.mounted || p.b.mounted) &&
                coplanar(p.planeA, p.planeB) && quadsClash(p.planeA, p.planeB)) continue
            val cull = p.currentCull()
            val dist = cull.bounds.distanceToSqr(view.pos)

            val rangeDist = if (mainEye != null) min(dist, cull.bounds.distanceToSqr(mainEye))
            else dist

            if (rangeDist > maxDistSq) {
                if (logSkips) tooFarCount++
                continue
            }

            if (!view.cull.isVisible(cull.bounds)) {
                if (logSkips) {
                    outsideFrustumCount++
                    if (view.depth == 0) outsideFrustum += a.blockPos.toShortString()
                }
                continue
            }

            val side = p.openSide
            val distance = cull.plane.signedDistance(view.pos)

            if (side != 0 && distance * side <= 0.0) {
                skip(a, "seen from its closed side"); continue
            }

            if (abs(distance) < ON_PLANE_EPSILON) {
                skip(a, "camera on the plane"); continue
            }
            val rect = if (screenTests) screenRect(cull.plane, view, viewProjection) else null
            if (screenTests && rect == null) {
                skip(a, "outside the view's portal rect"); continue
            }

            if (!twisted && !view.deepView && PortalOcclusionQueries.consider(level, view, a, cull.plane, dist, rect?.clip)) {

                if (view.depth > 0 || !lookedAt(cull.plane, view.pos, viewProjection)) {
                    skip(a, "GPU occluded"); continue
                }
            }
            candidates += Candidate(p, cull.plane, side, dist, rect)
        }
        profiler.pop()
        if (logSkips) logger.info(
            "[portal] view at depth {} (exit {}): {} candidates, {} scanned, {} loaded, {} scanned but too far, {} scanned but outside the frustum",
            view.depth, exit?.blockPos, candidates.size, scan.size, cache.pairs.size, tooFarCount, outsideFrustumCount
        )
        if (logSkips && view.depth == 0) {
            val mc = Minecraft.getInstance()
            logger.info(
                "[portal] camera at {}, yaw {}, pitch {}, looking at {}; outside the frustum: {}",
                view.pos, mc.gameRenderer.mainCamera.yRot, mc.gameRenderer.mainCamera.xRot,
                mc.hitResult?.location, outsideFrustum
            )
        }
        if (candidates.isEmpty()) return emptyList()

        profiler.push("facing")

        val facing = facingPortals(view, viewProjection, candidates, cameraYaw)
        profiler.pop()

        candidates.sortWith(
            compareBy<Candidate> { if (it.p in facing) 0 else 1 }.thenBy { it.dist }.thenBy { it.p.order }
        )

        var regular = 0
        val keepSq = nearKeepDistance * nearKeepDistance
        val terrain = if (view.depth == 0 && mainRenderer != null) PortalTerrain.active else null

        for ([i, c] in candidates.withIndex()) {
            val p = c.p
            val a = p.a
            val priority = p in facing

            if (!priority && !view.deepView && regular >= MAX_JOBS_PER_VIEW) {
                if (logSkips) for (r in candidates.subList(i, candidates.size)) skip(r.p.a, "over MAX_JOBS_PER_VIEW")
                break
            }

            if (!priority && terrain != null && mainRenderer != null && !a.isInfinite && c.dist >= keepSq) {
                profiler.push("section_visibility")
                val hidden = terrain.mainViewSees(mainRenderer, level, p.cullBox) == false
                profiler.pop()
                if (hidden) {
                    skip(a, "behind terrain (section culling)")
                    continue
                }
            }

            profiler.push("tiles")
            val planeA = visiblePart(level, localPlane(c.plane, view.pos), view, mainRenderer)
            profiler.pop()

            if (planeA == null) {
                skip(a, "no visible piece"); continue
            }

            if (view.exitPlane != null && coplanar(planeA, view.exitPlane)) {
                skip(a, "coplanar with the view's exit"); continue
            }

            val projection = if (planeA === c.plane) c.projection else null

            if (projection == null) {
                val visibleCorners = clipBeyondExit(planeA.corners, view)
                if (visibleCorners.size < 3) {
                    skip(a, "behind the view's exit portal"); continue
                }
                if (clipProjectedQuad(visibleCorners, view.pos, viewProjection, nearPlaneClip = view.depth > 0).size < 3) {
                    skip(a, "not on screen"); continue
                }
            }

            if (!priority) regular++

            val transform = p.transform
            val planeB = localPlane(p.planeB, transform.point(view.pos))
            val job = Job(p.a, p.b, planeA, planeB, transform, p.world, priority, p.mirror)

            if (projection != null) {
                job.projectedIn = view
                job.projectedFace = ProjectedFace(projection.clip.map { Vector3f(it.x / it.w, it.y / it.w, it.z / it.w) }, intArrayOf(projection.sx, projection.sy, projection.ex, projection.ey))
            }
            jobs += job

        }
        if (logSkips) logger.info("[portal] view at depth {} draws: {}", view.depth, jobs.map { it.a?.blockPos?.toShortString() })
        return jobs
    }

    private class ScreenProjection(val clip: List<Vector4f>, val sx: Int, val sy: Int, val ex: Int, val ey: Int)

    private fun screenRect(plane: PortalPlane, view: View, pv: Matrix4f): ScreenProjection? {
        val corners = clipBeyondExit(plane.corners, view)

        if (corners.size < 3) return null

        val poly = clipProjectedQuad(corners, view.pos, pv, nearPlaneClip = view.depth > 0)

        if (poly.size < 3) return null

        var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE

        for (v in poly) {
            val x = v.x / v.w; val y = v.y / v.w
            minX = min(minX, x); maxX = max(maxX, x); minY = min(minY, y); maxY = max(maxY, y)
        }

        val w = view.target.width
        val h = view.target.height

        var sx = max(0, floor((minX * 0.5f + 0.5f) * w).toInt() - 2); var ex = min(w, ceil((maxX * 0.5f + 0.5f) * w).toInt() + 2)
        var sy = max(0, floor((minY * 0.5f + 0.5f) * h).toInt() - 2); var ey = min(h, ceil((maxY * 0.5f + 0.5f) * h).toInt() + 2)

        view.scissor?.let { r ->
            sx = max(sx, r[0]); sy = max(sy, r[1]); ex = min(ex, r[0] + r[2]); ey = min(ey, r[1] + r[3])
        }

        return if (ex <= sx || ey <= sy) null else ScreenProjection(poly, sx, sy, ex, ey)
    }

    private fun lookedAt(plane: PortalPlane, eye: Vec3, viewProjection: Matrix4f): Boolean {
        val far = Matrix4f(viewProjection).invert().transformProject(Vector3f(0f, 0f, 0.5f))
        val look = Vec3(far.x.toDouble(), far.y.toDouble(), far.z.toDouble())
        val speed = look.dot(plane.normal)

        if (abs(speed) < 1e-9) return false

        val t = -plane.signedDistance(eye) / speed

        return t > 0.0 && plane.containsLaterally(eye.add(look.scale(t)))
    }

    private fun facingPortals(
        view: View, viewProjection: Matrix4f, candidates: List<Candidate>, cameraYaw: Float?,
    ): Set<PairInfo> {
        if (candidates.isEmpty()) return emptySet()
        val hits = HashSet<PairInfo>()

        fun crosses(plane: PortalPlane, from: Vec3, dir: Vec3, to: Vec3, length: Double): Boolean {
            if (plane.crosses(from, to)) return true
            if (!isWallPlane(plane)) return false

            val speed = dir.dot(plane.normal)

            if (abs(speed) < 1e-12) return false

            val t = -plane.signedDistance(from) / speed
            return t > 0.0 && t <= length + 1e-6 && plane.containsLaterally(from.add(dir.scale(t)))
        }

        fun trace(start: Vec3, dir: Vec3, portals: List<Candidate>) {
            if (hits.size == candidates.size) return

            val limit = priorityRayLength
            val farEnd = start.add(dir.scale(limit))
            for ((val p, val plane, val side) in portals) {
                if (p in hits || (side != 0 && plane.signedDistance(start) * side <= 0.0)) continue
                if (crosses(plane, start, dir, farEnd, limit)) hits += p
            }
        }

        val exit = view.exitPlane
        if (exit != null) {
            val camSide = if (exit.signedDistance(view.pos) >= 0.0) 1.0 else -1.0
            val forward = exit.normal.scale(-camSide)
            val c = exit.corners
            val o = c[0]
            val u = c[1].subtract(o)
            val v = c[3].subtract(o)
            for (i in 0 until PRIORITY_GRID) for (j in 0 until PRIORITY_GRID) {
                val p = o.add(u.scale((i + 0.5) / PRIORITY_GRID)).add(v.scale((j + 0.5) / PRIORITY_GRID))
                val start = p.add(forward.scale(0.02))
                trace(start, forward, candidates)
                if (hits.size == candidates.size) return hits
                val look = p.subtract(view.pos).normalize()
                if (look.dot(forward) > 0.05) trace(start, look, candidates)
                if (hits.size == candidates.size) return hits
            }
            return hits
        }

        val projectedCandidates = if (cameraYaw == null) candidates else {
            val [wallPortals, floorAndCeilingPortals] = candidates.partition { !it.plane.oriented && it.plane.axis != Direction.Axis.Y }
            if (wallPortals.isNotEmpty()) {
                val heading = Vec3.directionFromRotation(0f, cameraYaw)
                for (direction in PRIORITY_COMPASS) {
                    val dir = Vec3(direction.stepX.toDouble(), 0.0, direction.stepZ.toDouble())
                    if (dir.dot(heading) > 1e-6) trace(view.pos, dir, wallPortals)
                }
            }
            floorAndCeilingPortals
        }

        if (projectedCandidates.isNotEmpty()) {
            val inv = Matrix4f(viewProjection).invert()
            for (i in 0 until PRIORITY_GRID) for (j in 0 until PRIORITY_GRID) {
                val x = -0.8f + 1.6f * i / (PRIORITY_GRID - 1)
                val y = -0.8f + 1.6f * j / (PRIORITY_GRID - 1)
                val near = inv.transformProject(Vector3f(x, y, -1f))
                val far = inv.transformProject(Vector3f(x, y, 0.5f))
                val d = Vec3((far.x - near.x).toDouble(), (far.y - near.y).toDouble(), (far.z - near.z).toDouble())
                if (d.lengthSqr() >= 1e-12) trace(view.pos, d.normalize(), projectedCandidates)
            }
        }
        return hits
    }

    @JvmRecord
    private data class TileLayoutKey(val plane: PortalPlane, val positiveSide: Boolean)

    private val tileLayouts = LinkedHashMap<TileLayoutKey, Array<AABB?>>(MAX_TILE_LAYOUTS + 1, 0.75f, true)

    private fun visiblePart(
        level: ClientLevel, plane: PortalPlane, view: View, mainRenderer: LevelRenderer?,
    ): PortalPlane? {
        if (plane.oriented || lateralSize(plane) <= TILE_MIN_SIZE) return plane

        val axis = plane.axis
        val [ua, va] = OTHER_AXES.getValue(axis)
        val b = plane.box
        val w = plane.center.get(axis)
        val positiveSide = plane.signedDistance(view.pos) >= 0.0
        val side = if (positiveSide) 1.0 else -1.0
        val lo = min(w - side * TILE_PAST, w + side * TILE_SLAB)
        val hi = max(w - side * TILE_PAST, w + side * TILE_SLAB)

        val firstU = floor(b.min(ua) / TILE) * TILE
        val firstV = floor(b.min(va) / TILE) * TILE
        val tilesU = (ceil(b.max(ua) / TILE) - firstU / TILE).toInt()
        val tilesV = (ceil(b.max(va) / TILE) - firstV / TILE).toInt()

        val tileCount = tilesU.toLong() * tilesV

        val cached = if (tileCount in 1L..MAX_CACHED_TILES.toLong()) {
            val key = TileLayoutKey(plane, positiveSide)
            tileLayouts[key] ?: arrayOfNulls<AABB>(tileCount.toInt()).also {
                if (tileLayouts.size >= MAX_TILE_LAYOUTS) {
                    tileLayouts.remove(tileLayouts.keys.first())
                }
                tileLayouts[key] = it
            }
        } else null

        val lr = mainRenderer.takeIf { view.depth == 0 }
        val terrain = PortalTerrain.active
        val chunks = level.chunkSource
        val normalChunk = SectionPos.blockToSectionCoord(Mth.lerp(0.5, lo, hi))

        var u0 = Double.MAX_VALUE
        var u1 = -Double.MAX_VALUE
        var v0 = Double.MAX_VALUE
        var v1 = -Double.MAX_VALUE

        var tileIndex = 0
        var u = firstU

        while (u < b.max(ua)) {
            val tu0 = max(u, b.min(ua))
            val tu1 = min(u + TILE, b.max(ua))

            val uChunk = SectionPos.blockToSectionCoord(Mth.lerp(0.5, tu0, tu1))
            var v = firstV

            while (v < b.max(va)) {
                val tv0 = max(v, b.min(va))
                val tv1 = min(v + TILE, b.max(va))
                val vChunk = SectionPos.blockToSectionCoord(Mth.lerp(0.5, tv0, tv1))
                val chunkX = if (axis == Direction.Axis.X) normalChunk else uChunk
                val chunkZ = if (axis == Direction.Axis.Z) normalChunk else vChunk

                val oldTile = cached?.get(tileIndex)
                if ((oldTile == null || view.cull.isVisible(oldTile)) && chunks.hasChunk(chunkX, chunkZ)) {
                    val tile = oldTile ?: slab(axis, lo, hi, tu0, tu1, tv0, tv1).also {
                        cached?.set(tileIndex, it)
                    }
                    if ((oldTile != null || view.cull.isVisible(tile)) &&
                        (lr == null || terrain.mainViewSees(lr, level, tile) != false)) {
                        u0 = min(u0, tu0); u1 = max(u1, tu1)
                        v0 = min(v0, tv0); v1 = max(v1, tv1)
                    }
                }
                tileIndex++
                v += TILE
            }

            u += TILE
        }

        if (u0 > u1) return null

        val trimmed = slab(axis, b.min(axis), b.max(axis), u0, u1, v0, v1)
        return PortalPlane(trimmed, axis)
    }

    private fun slab(
        axis: Direction.Axis, lo: Double, hi: Double, u0: Double, u1: Double, v0: Double, v1: Double,
    ): AABB = when (axis) {
        Direction.Axis.X -> AABB(lo, u0, v0, hi, u1, v1)
        Direction.Axis.Y -> AABB(u0, lo, v0, u1, hi, v1)
        Direction.Axis.Z -> AABB(u0, v0, lo, u1, v1, hi)
    }

    fun localPlane(plane: PortalPlane, around: Vec3): PortalPlane {
        val box = plane.box
        val r = max(64.0, Minecraft.getInstance().options.renderDistance().get() * 16.0 + 32.0)

        val limit = 2.0 * r + LOCAL_PLANE_SNAP
        if (box.xsize <= limit && box.ysize <= limit && box.zsize <= limit) return plane
        val lows = doubleArrayOf(box.minX, box.minY, box.minZ)
        val highs = doubleArrayOf(box.maxX, box.maxY, box.maxZ)
        var changed = false

        for (axis in AXES) {
            if (axis == plane.axis) continue
            val i = axis.ordinal
            if (highs[i] - lows[i] <= limit) continue
            val c = floor(plane.toLocal(around).get(axis) / LOCAL_PLANE_SNAP) * LOCAL_PLANE_SNAP
            val lo = max(lows[i], c - r)
            val hi = min(highs[i], c + r)
            if (lo >= hi) continue
            lows[i] = lo
            highs[i] = hi
            changed = true
        }

        if (!changed) return plane

        val trimmed = AABB(lows[0], lows[1], lows[2], highs[0], highs[1], highs[2])

        return PortalPlane(trimmed.move(plane.toWorld(trimmed.center).subtract(trimmed.center)), plane.axis, plane.frame)
    }

    private fun quadsClash(a: PortalPlane, b: PortalPlane): Boolean {
        val qa = a.quadBox
        val qb = b.quadBox
        if (!qa.intersects(qb)) return false

        if (!coplanar(a, b)) return straddles(a, b) && straddles(b, a)

        val axes = OTHER_AXES.getValue(a.axis)
        fun overlap(axis: Direction.Axis) = max(0.0, min(qa.max(axis), qb.max(axis)) - max(qa.min(axis), qb.min(axis)))
        fun area(q: AABB) = (q.max(axes[0]) - q.min(axes[0])) * (q.max(axes[1]) - q.min(axes[1]))
        val shared = overlap(axes[0]) * overlap(axes[1])
        return shared > CLASH_OVERLAP * min(area(qa), area(qb))
    }

    private fun straddles(quad: PortalPlane, plane: PortalPlane): Boolean {
        var front = false
        var back = false
        for (corner in quad.corners) {
            val distance = plane.signedDistance(corner)
            if (distance > CLASH_EPSILON) front = true
            if (distance < -CLASH_EPSILON) back = true
            if (front && back) return true
        }
        return false
    }

    private fun coplanar(a: PortalPlane, b: PortalPlane): Boolean =
        abs(abs(a.normal.dot(b.normal)) - 1.0) < 1e-4 && abs(b.signedDistance(a.center)) < 0.05

    private fun lateralSize(plane: PortalPlane): Double {
        val b = plane.box
        return when (plane.axis) {
            Direction.Axis.X -> max(b.ysize, b.zsize)
            Direction.Axis.Y -> max(b.xsize, b.zsize)
            Direction.Axis.Z -> max(b.xsize, b.ysize)
        }
    }

    fun clipBeyondExit(poly: List<Vec3>, view: View): List<Vec3> {
        val plane = view.exitPlane ?: return poly
        val camSide = if (plane.signedDistance(view.pos) >= 0.0) 1.0 else -1.0

        fun dist(p: Vec3) = -camSide * plane.signedDistance(p) + 1e-3

        val out = ArrayList<Vec3>(poly.size + 2)
        for (i in poly.indices) {
            val a = poly[i]
            val b = poly[(i + 1) % poly.size]
            val da = dist(a)
            val db = dist(b)
            if (da >= 0.0) out.add(a)
            if ((da >= 0.0) != (db >= 0.0)) out.add(a.lerp(b, da / (da - db)))
        }
        return out
    }

}

internal val OTHER_AXES: Map<Direction.Axis, List<Direction.Axis>> =
    Direction.Axis.entries.associateWith { ax -> Direction.Axis.entries.filter { it != ax } }

internal fun portalKey(be: PortalControllerBlockEntity?): Long =
    if (be == null) 0L else be.blockPos.asLong() * 31 + (be.level?.dimension()?.hashCode()?.toLong() ?: 0L)
