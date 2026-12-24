package dev.dominiklol.brokenportals.impl.server

import dev.dominiklol.brokenportals.api.PortalPlane
import dev.dominiklol.brokenportals.api.PortalTransform
import dev.dominiklol.brokenportals.api.ServerPortalRegistry
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
import dev.dominiklol.brokenportals.impl.phys.PortalCollision
import dev.dominiklol.brokenportals.impl.routing.PortalLinkMode
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.SectionPos
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.NeutralMob
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.entity.ai.targeting.TargetingConditions
import net.minecraft.world.entity.animal.IronGolem
import net.minecraft.world.entity.monster.Enemy
import net.minecraft.world.entity.monster.Zombie
import net.minecraft.world.entity.npc.AbstractVillager
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.BlockGetter
import net.minecraft.world.level.ClipContext
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.pathfinder.Path
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import net.minecraft.world.phys.shapes.CollisionContext
import net.minecraft.world.phys.shapes.VoxelShape
import net.thebrokenscript.brokencore.api.platform.PlatformUtil
import java.util.*
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.min

internal object PortalMobAi {
    private const val RANGE = 24.0
    private const val SCAN_INTERVAL = 10
    private const val MAX_PATH_CHECKS = 12
    private const val APPROACH_SPEED_MULTIPLIER = 1.1
    private const val APPROACH_DISTANCE_SQR = 0.75 * 0.75
    private const val APPROACH_TICKS = 100L
    private const val CROSS_TICKS = 25L
    private const val EPS = 0.001

    private val combat = TargetingConditions.forCombat().ignoreLineOfSight()
    private val pursuits = HashMap<Mob, Pursuit>()
    private val retryAt = WeakHashMap<Mob, Long>()

    @JvmRecord
    private data class Doorway(
        val entry: PortalControllerBlockEntity,
        val exit: PortalControllerBlockEntity,
        val entrance: PortalPlane,
        val departure: PortalPlane,
        val forward: PortalTransform,
        val reverse: PortalTransform,
    )

    @JvmRecord
    private data class Sight(val target: LivingEntity, val hit: Vec3, val distance: Double)

    @JvmRecord
    private data class Lane(val approach: Vec3, val align: Vec3, val through: Vec3)

    private class Pursuit(
        val doorway: Doorway,
        val target: LivingEntity,
        val lane: Lane,
        val path: Path?,
        val started: Long,
    ) {
        var crossingSince: Long? = null
        var aligned = false
    }

    fun init() {
        PlatformUtil.onServerTickEnd(::tick)
    }

    private fun tick(server: MinecraftServer) {
        val active = pursuits.iterator()
        while (active.hasNext()) {
            val (mob, pursuit) = active.next()
            val level = mob.level() as? ServerLevel
            if (level != null && level.server === server && advance(level, mob, pursuit)) continue
            active.remove()
            if (pursuit.path != null && mob.navigation.path === pursuit.path) mob.navigation.stop()
            if (level != null && level.server === server) retryAt[mob] = level.gameTime + 2 * SCAN_INTERVAL
        }

        if (server.tickCount % SCAN_INTERVAL != 0) return
        for (level in server.allLevels) scan(level)
    }

    private fun usable(portal: PortalControllerBlockEntity): Boolean =
        portal.boxReady && !portal.isRemoved && !portal.isInfinite && !portal.animating &&
            portal.roll == 0f && portal.portalAxis != Direction.Axis.Y

    private fun doorway(level: ServerLevel, entry: PortalControllerBlockEntity): Doorway? {
        if (!entry.mobVision || !entry.shouldRender || !usable(entry) || entry.linkMode != PortalLinkMode.PAIR) return null
        val exit = entry.partner(level.server)?.takeIf { it.level === level && it !== entry && usable(it) } ?: return null
        val forward = entry.transformTo(exit) ?: return null
        val reverse = exit.transformTo(entry) ?: return null
        val up = Vec3(0.0, 1.0, 0.0)
        if (forward.vector(up).distanceToSqr(up) > EPS * EPS) return null
        return Doorway(entry, exit, entry.portalPlane, exit.portalPlane, forward, reverse)
    }

    private fun eligible(mob: Mob): Boolean =
        mob.isAlive && !mob.isNoAi && !mob.isPassenger && !mob.isInWater && (mob is Enemy)

    private fun canTarget(mob: Mob, target: LivingEntity): Boolean {
        if (!target.isAlive || target.isSpectator) return false
        if (target is Player && target.isCreative) return false

        val isZombieTarget = mob is Zombie && (target is AbstractVillager || target is IronGolem)
        if (target !is Player && !isZombieTarget) return false

        if (mob is NeutralMob && mob.target !== target && !mob.isAngryAt(target)) {
            return false
        }

        return combat.test(mob, target)
    }

    private fun hasLocalTarget(mob: Mob, portalPath: Path? = null): Boolean {
        val target = mob.target ?: return false
        if (!target.isAlive || target.level() !== mob.level() || !mob.sensing.hasLineOfSight(target)) return false
        if (mob.distanceToSqr(target) <= 4.0) return true
        val path = mob.navigation.path ?: return false
        return path !== portalPath && !path.isDone && path.canReach() &&
            Vec3.atBottomCenterOf(path.target).distanceToSqr(target.position()) <= 4.0
    }

    private fun scan(level: ServerLevel) {
        var pathChecks = MAX_PATH_CHECKS
        for (entry in ServerPortalRegistry.of(level)) {
            if (!entry.mobVision) continue
            val door = doorway(level, entry) ?: continue
            var supported = 0
            var ticking = 0
            val mobs = level.getEntitiesOfClass(Mob::class.java, door.entrance.quadBox.inflate(RANGE)) { mob ->
                if (!eligible(mob)) return@getEntitiesOfClass false
                supported++
                if (!level.isPositionEntityTicking(mob.blockPosition())) return@getEntitiesOfClass false
                ticking++
                mob !in pursuits && (retryAt[mob] ?: 0L) <= level.gameTime && !hasLocalTarget(mob)
            }
            val targets = level.getEntitiesOfClass(LivingEntity::class.java, door.departure.quadBox.inflate(RANGE)) {
                it.isAlive && (it is Player && !it.isCreative && !it.isSpectator || it is AbstractVillager || it is IronGolem)
            }

            var visible = 0
            var withLane = 0
            var started = 0
            for (mob in mobs) {
                val sight = targets.asSequence().mapNotNull { see(level, door, mob, it) }.minByOrNull { it.distance } ?: continue
                visible++
                mob.lookControl.setLookAt(sight.hit)
                var foundLane = false

                for (lane in lanes(level, door, mob, sight.hit)) {
                    if (!foundLane) withLane++
                    foundLane = true
                    if (mob.position().distanceToSqr(lane.approach) <= APPROACH_DISTANCE_SQR) {
                        pursuits[mob] = Pursuit(door, sight.target, lane, null, level.gameTime).also {
                            it.crossingSince = level.gameTime
                        }
                        started++
                        break
                    }
                    if (pathChecks <= 0) break
                    pathChecks--
                    val path = mob.navigation.createPath(BlockPos.containing(lane.approach), 0) ?: continue
                    if (!path.canReach() || !mob.navigation.moveTo(path, APPROACH_SPEED_MULTIPLIER)) continue
                    pursuits[mob] = Pursuit(door, sight.target, lane, mob.navigation.path ?: path, level.gameTime)
                    started++
                    break
                }

                if (mob !in pursuits) retryAt[mob] = level.gameTime + SCAN_INTERVAL
            }
        }
    }

    private fun see(level: ServerLevel, door: Doorway, mob: Mob, target: LivingEntity): Sight? {
        if (target.level() !== level || !canTarget(mob, target)) return null
        val eye = mob.eyePosition
        if (!door.entry.acceptsFrom(eye)) return null
        val reach = min(RANGE, mob.getAttributeValue(Attributes.FOLLOW_RANGE)) * target.getVisibilityPercent(mob)
        return seePoint(level, door, mob, target, eye, target.eyePosition, reach)
            ?: seePoint(level, door, mob, target, eye, target.boundingBox.center, reach)
    }

    private fun seePoint(
        level: ServerLevel, door: Doorway, mob: Mob, target: LivingEntity, eye: Vec3, aim: Vec3, reach: Double,
    ): Sight? {
        val projected = door.reverse.point(aim)
        val fraction = door.entrance.crossingFraction(eye, projected) ?: return null
        if (fraction <= 0.0 || fraction >= 1.0) return null

        val hit = eye.lerp(projected, fraction)
        val out = door.forward.point(hit)
        val distance = eye.distanceTo(hit) + out.distanceTo(aim)
        if (distance > reach) return null

        val before = hit.add(eye.subtract(hit).normalize().scale(EPS))
        val after = out.add(aim.subtract(out).normalize().scale(EPS))
        if (!clear(level, mob, door.entry, eye, before) || !clear(level, mob, door.exit, after, aim)) return null
        return Sight(target, hit, distance)
    }

    private class SightClip(from: Vec3, to: Vec3, mob: Mob, private val portal: PortalControllerBlockEntity) :
        ClipContext(from, to, Block.COLLIDER, Fluid.NONE, mob) {

        override fun getBlockShape(state: BlockState, level: BlockGetter, pos: BlockPos): VoxelShape =
            PortalCollision.apertureShape(portal, pos, super.getBlockShape(state, level, pos))
    }

    private fun clear(level: ServerLevel, mob: Mob, portal: PortalControllerBlockEntity, from: Vec3, to: Vec3): Boolean =
        loaded(level, AABB(from, to)) && level.clip(SightClip(from, to, mob, portal)).type == HitResult.Type.MISS

    private fun loaded(level: ServerLevel, box: AABB): Boolean {
        val minX = SectionPos.blockToSectionCoord(floor(box.minX).toInt())
        val maxX = SectionPos.blockToSectionCoord(floor(box.maxX).toInt())
        val minZ = SectionPos.blockToSectionCoord(floor(box.minZ).toInt())
        val maxZ = SectionPos.blockToSectionCoord(floor(box.maxZ).toInt())

        for (x in minX..maxX) for (z in minZ..maxZ) {
            if (!level.isLoaded(BlockPos(x shl 4, level.minBuildHeight, z shl 4))) return false
        }

        return true
    }

    private fun lanes(level: ServerLevel, door: Doorway, mob: Mob, hit: Vec3): Sequence<Lane> = sequence {
        val plane = door.entrance
        val lateral = if (plane.axis == Direction.Axis.X) Direction.Axis.Z else Direction.Axis.X
        val side = if (plane.signedDistance(mob.eyePosition) > 0) 1.0 else -1.0

        val dimensions = mob.getDimensions(mob.pose)
        val radius = dimensions.width / 2.0
        val box = plane.box
        val minU = box.min(lateral) + radius + EPS
        val maxU = box.max(lateral) - radius - EPS
        val minY = box.minY - EPS
        val maxY = box.maxY - dimensions.height + EPS

        if (minU > maxU || minY > maxY) return@sequence

        val uOptions = listOf(
            hit.get(lateral), mob.position().get(lateral), plane.center.get(lateral), floor(hit.get(lateral)) + 0.5,
        ).map { it.coerceIn(minU, maxU) }.distinct()

        val nearbyFloor = floor(mob.y)
        val portalFloor = floor(box.minY)
        val yOptions = listOf(
            mob.y, nearbyFloor, nearbyFloor + 0.5, nearbyFloor + 1.0,
            ceil(box.minY - EPS), portalFloor + 0.5, floor(maxY),
        ).distinct()

        val inwards = plane.normal.scale(-side)
        val clearance = radius + 0.35

        for (u in uOptions) for (y in yOptions) {
            if (y !in minY..maxY) continue
            val atPlane = if (plane.axis == Direction.Axis.X) Vec3(plane.center.x, y, u)
                else Vec3(u, y, plane.center.z)
            val align = atPlane.subtract(inwards.scale(clearance))
            val through = atPlane.add(inwards.scale(clearance))
            val arrived = door.forward.point(through)
            if (!walkable(level, mob, align, door.entry) ||
                !walkable(level, mob, atPlane, door.entry, needsFloor = false) ||
                !walkable(level, mob, arrived, door.exit)) continue

            for (extra in listOf(0.0, 0.75, 1.5)) {
                val staging = align.subtract(inwards.scale(extra))
                val center = Vec3.atBottomCenterOf(BlockPos.containing(staging))
                val approach = Vec3(center.x, y, center.z)
                if (plane.signedDistance(approach) * side <= radius + EPS) continue
                if (walkable(level, mob, approach)) yield(Lane(approach, align, through))
            }
        }
    }

    private fun walkable(
        level: ServerLevel,
        mob: Mob,
        feet: Vec3,
        portal: PortalControllerBlockEntity? = null,
        needsFloor: Boolean = true,
    ): Boolean {
        val box = mob.getDimensions(mob.pose).makeBoundingBox(feet).deflate(EPS)
        val area = box.inflate(EPS, 1.0, EPS)

        if (!loaded(level, area) || !level.worldBorder.isWithinBounds(box)) return false

        if (portal == null || !portal.passThrough || portal.exitOnly) {
            if (!level.noCollision(mob, box)) return false
        } else {
            val context = CollisionContext.of(mob)
            val first = BlockPos.containing(area.minX, area.minY, area.minZ)
            val last = BlockPos.containing(area.maxX, area.maxY, area.maxZ)
            for (pos in BlockPos.betweenClosed(first, last)) {
                val shape = level.getBlockState(pos).getCollisionShape(level, pos, context)
                val clipped = PortalCollision.apertureShape(portal, pos, shape)
                if (clipped.toAabbs().any { it.move(pos).intersects(box) }) return false
            }
        }

        if (!needsFloor) return true
        val below = AABB(box.minX, feet.y - 0.15, box.minZ, box.maxX, feet.y, box.maxZ).deflate(EPS)
        return level.getBlockCollisions(mob, below).iterator().hasNext()
    }

    private fun advance(level: ServerLevel, mob: Mob, pursuit: Pursuit): Boolean {
        val door = pursuit.doorway

        if (!eligible(mob) || !level.isPositionEntityTicking(mob.blockPosition()) ||
            pursuit.target.level() !== level || !canTarget(mob, pursuit.target) || hasLocalTarget(mob, pursuit.path)) return false

        if (doorway(level, door.entry) != door || !door.entry.acceptsFrom(mob.eyePosition)) return false

        if (level.gameTime - pursuit.started > APPROACH_TICKS) return false

        val crossing = pursuit.crossingSince
        if (crossing == null && (level.gameTime + mob.id) % SCAN_INTERVAL == 0L &&
            see(level, door, mob, pursuit.target) == null) return false

        val approach = pursuit.lane.approach
        if (crossing != null || mob.position().distanceToSqr(approach) <= APPROACH_DISTANCE_SQR) {
            if (crossing != null && level.gameTime - crossing > CROSS_TICKS) return false
            if (crossing == null) pursuit.crossingSince = level.gameTime
            if (!mob.navigation.isDone) mob.navigation.stop()
            val align = pursuit.lane.align
            if (mob.position().distanceToSqr(align) < 0.20 * 0.20) pursuit.aligned = true
            val step = if (pursuit.aligned) pursuit.lane.through else align
            mob.moveControl.setWantedPosition(step.x, step.y, step.z, APPROACH_SPEED_MULTIPLIER)
            mob.lookControl.setLookAt(step.x, mob.eyeY, step.z)
            return true
        }

        val path = pursuit.path ?: return false
        if (path.isDone) return false
        return mob.navigation.path === path || mob.navigation.moveTo(path, APPROACH_SPEED_MULTIPLIER)
    }

    fun crossed(entity: Entity, entry: PortalControllerBlockEntity, exit: PortalControllerBlockEntity) {
        val mob = entity as? Mob ?: return
        mob.navigation.stop()
        val pursuit = pursuits.remove(mob) ?: return
        if (pursuit.path != null && mob.navigation.path === pursuit.path) mob.navigation.stop()
        if (entry.mobVision && pursuit.doorway.entry === entry && pursuit.doorway.exit === exit &&
            pursuit.target.level() === mob.level() && canTarget(mob, pursuit.target)) {
            mob.target = pursuit.target
        }
    }
}
