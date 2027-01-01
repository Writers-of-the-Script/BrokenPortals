package dev.dominiklol.brokenportals.impl.client.renderer

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.logging.LogUtils
import dev.dominiklol.brokenportals.api.PortalPlane
import dev.dominiklol.brokenportals.api.PortalTransform
import dev.dominiklol.brokenportals.api.client.ClientPortalRegistry
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
import dev.dominiklol.brokenportals.impl.client.compat.iris.IrisCompat
import dev.dominiklol.brokenportals.impl.client.crossdim.ClientDimensions
import dev.dominiklol.brokenportals.impl.client.handling.PortalRouteClient
import dev.dominiklol.brokenportals.impl.routing.PortalLinkMode
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.LevelRenderer
import net.minecraft.core.Direction
import net.minecraft.world.level.Level
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import net.thebrokenscript.brokencore.impl.compat.immersivePtl.ImmPtlCompat
import org.joml.Quaternionf
import org.lwjgl.opengl.GL11
import org.lwjgl.opengl.GL20
import java.util.*
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.sqrt

object PortalGeometryInterpolation {
    @JvmField var minRoll = 0.5f
    @JvmField var maxRoll = 90f
    @JvmField var distance = 2f
    internal const val SEAM = 1.05f
    private const val MAX_FIELDS = 4
    private val LOGGER = LogUtils.getLogger()
    private var warned = false
    @JvmField var debug = true
    private val reported = HashSet<String>()

    internal fun debugOutput(key: String, message: () -> String) {
        if (debug && reported.add(key)) LOGGER.info("[portal] Geometry interpolation: {}", message())
    }

    @JvmStatic
    fun onSodiumTerrainProgram(program: Int) {
        debugOutput("sodium-bind") { "Sodium terrain program hook reached (program=$program)" }
        onShaderApplied(program)
        if (current != null && !IrisCompat.renderingShadowPass() && program != 0 &&
            GL20.glGetUniformLocation(program, "bp_TwistAxisAngle") < 0) {
            debugOutput("sodium-no-uniform") { "Sodium terrain program has no twist uniform (program=$program)" }
        }
    }

    internal data class Twist(val center: Vec3, val axis: Vec3, val angle: Float, val length: Float, val radius: Float) {
        private val zone = run {
            val r = (radius + 2f).toDouble() * 2.0
            val d = (length + SEAM + 0.05f).toDouble() * 2.0
            AABB.ofSize(center, if (axis.x != 0.0) d else r,
                if (axis.y != 0.0) d else r, if (axis.z != 0.0) d else r)
        }

        fun bounds(): AABB = zone
    }

    @JvmRecord
    internal data class PairTwist(val entry: Twist, val exit: Twist)

    internal fun createPair(entry: PortalPlane, exit: PortalPlane, transform: PortalTransform): PairTwist? {
        if (entry.oriented || exit.oriented) {
            debugOutput("turned-frame") { "a portal frame is turned (pitch, yaw, Rotate aperture or contraption), not supported" }
            return null
        }

        if (!minRoll.isFinite() || !maxRoll.isFinite() || !distance.isFinite()) return null

        val lo = minRoll.coerceIn(0f, 179f).toDouble()
        val hi = maxRoll.coerceIn(0f, 179f).toDouble()

        if (hi <= lo) return null

        val u = if (entry.axis == Direction.Axis.X) Vec3(0.0, 1.0, 0.0) else Vec3(1.0, 0.0, 0.0)
        val a = transform.lookVector(u).normalize()
        val b = transform.vector(u).normalize()

        val theta = atan2(exit.normal.dot(a.cross(b)), a.dot(b))
        val degrees = abs(Math.toDegrees(theta))

        if (!degrees.isFinite() || degrees <= lo || degrees > hi + 1.0e-4) {
            debugOutput("angle-range") { "relative roll $degrees outside ($lo, $hi] degrees" }
            return null
        }
        fun radius(p: PortalPlane) = sqrt(Direction.Axis.entries.filter { it != p.axis }.sumOf {
            val w = p.box.max(it) - p.box.min(it)
            w * w
        }) * 0.5
        val r = max(radius(entry), radius(exit))
        if (!r.isFinite() || r > 24.0) {
            debugOutput("radius-range") { "portal radius $r exceeds supported limit" }
            return null
        }
        val angle = (theta * 0.5).toFloat()
        val normalSign = if (transform.vector(entry.normal).dot(exit.normal) < 0.0) -1f else 1f
        val length = distance.coerceIn(0.5f, 8f)
        val rad = (r + 2.0).toFloat()
        return PairTwist(
            Twist(entry.center, entry.normal, -angle * normalSign, length, rad),
            Twist(exit.center, exit.normal, angle, length, rad)
        )
    }

    @JvmRecord
    private data class CachedPair(val partner: PortalControllerBlockEntity, val field: Twist?)

    private val fields = IdentityHashMap<PortalControllerBlockEntity, CachedPair>()
    private val byLevel = IdentityHashMap<Level, MutableList<Twist>>()
    private var mainRenderer: LevelRenderer? = null
    private var mainFields: List<Twist> = emptyList()

    private fun same(a: PortalControllerBlockEntity, b: PortalControllerBlockEntity) =
        a === b || (a.level === b.level && a.blockPos == b.blockPos)

    private fun clearZone(owner: PortalControllerBlockEntity, twist: Twist): Boolean {
        val level = owner.level ?: return false
        val zone = twist.bounds()
        return ClientPortalRegistry.snapshot(level).none {
            !same(it, owner) && !it.isRemoved && it.shouldRender && it.portalPlane.quadBox.inflate(0.05).intersects(zone)
        }
    }

    internal fun pairField(entry: PortalControllerBlockEntity, exit: PortalControllerBlockEntity, transform: PortalTransform): Twist? {
        if (entry.linkMode != PortalLinkMode.PAIR || exit.linkMode != PortalLinkMode.PAIR) return null

        if (!entry.hasOpenAperture || !exit.hasOpenAperture) return null

        if ((!entry.interpolateGeometry && !exit.interpolateGeometry) || entry.isInfinite || exit.isInfinite) return null

        fields[entry]?.takeIf { same(it.partner, exit) }?.let { return fields[exit]?.field }

        val entryDim = entry.level?.dimension()?.location()?.toString() ?: return null

        val exitDim = exit.level?.dimension()?.location()?.toString() ?: return null

        val forward = entryDim < exitDim || (entryDim == exitDim && entry.blockPos.asLong() < exit.blockPos.asLong())

        val pair = (if (forward) createPair(entry.portalPlane, exit.portalPlane, transform)

        else exit.transformTo(entry)?.let { createPair(exit.portalPlane, entry.portalPlane, it) }
            ?.let { (val entry1 = entry, val exit1 = exit) -> PairTwist(exit1, entry1) })
            ?.takeIf { (val entry1 = entry, val exit1 = exit) -> clearZone(entry, entry1) && clearZone(exit, exit1) }

        if (pair == null) debugOutput("pair-rejected") { "pair outside supported angle/radius or near another portal" }

        fields[entry] = CachedPair(exit, pair?.entry)
        fields[exit] = CachedPair(entry, pair?.exit)

        if (pair != null) {
            entry.level?.let { byLevel.getOrPut(it) { ArrayList() }.add(pair.entry) }
            exit.level?.let { byLevel.getOrPut(it) { ArrayList() }.add(pair.exit) }
        }

        return pair?.exit
    }

    internal fun select(level: Level?, eye: Vec3, required: Twist? = null): List<Twist> {
        val list = byLevel[level] ?: return listOfNotNull(required)
        val nearest = list.asSequence().filter { it != required }
            .sortedWith(compareBy<Twist> { it.bounds().distanceToSqr(eye) }
                .thenBy { it.center.x }.thenBy { it.center.y }.thenBy { it.center.z })
            .take(MAX_FIELDS - if (required == null) 0 else 1).toList()
        return if (required == null) nearest else listOf(required) + nearest
    }

    internal fun prepareMain(lr: LevelRenderer, eye: Vec3) {
        mainRenderer = null
        mainFields = emptyList()
        fields.clear()
        byLevel.clear()

        val home = Minecraft.getInstance().level ?: return
        val levels = listOf(home) + ClientDimensions.all.filter { !it.closed && it.level !== home && it.dim != home.dimension() }.map { it.level }

        for (level in levels) for (a in ClientPortalRegistry.snapshot(level)) {
            if (!a.interpolateGeometry || a.isRemoved || a.isInfinite || fields.containsKey(a)) continue
            val b = PortalRouteClient.partner(a) ?: continue
            if (b.isRemoved) continue
            val t = a.transformTo(b) ?: continue
            pairField(a, b, t)
        }

        mainRenderer = lr
        mainFields = select(home, eye)
    }

    @JvmStatic
    fun beginMainLayer(lr: LevelRenderer, x: Double, y: Double, z: Double): Boolean {
        if (lr !== mainRenderer || mainFields.isEmpty() || current != null || PortalRenderer.isRenderingPortal() ||
            ImmPtlCompat.isRenderingPortal() || IrisCompat.renderingShadowPass()) return false
        beginFields(mainFields, Vec3(x, y, z))
        return true
    }

    @JvmStatic
    fun endMainLayer() { end() }

    private var current: Twist? = null
    private var relative = Vec3.ZERO
    private var zones: List<AABB> = emptyList()
    private var extraCount = 0
    private val extraAngles = FloatArray((MAX_FIELDS - 1) * 4)
    private val extraCenters = FloatArray((MAX_FIELDS - 1) * 4)
    private val extraRadii = FloatArray(MAX_FIELDS - 1)
    private val touched = HashMap<Int, Int>()
    private var used = false

    internal fun begin(twist: Twist, eye: Vec3, level: Level? = null) = beginFields(select(level, eye, twist), eye)

    private fun beginFields(selected: List<Twist>, eye: Vec3) {
        check(current == null)
        val twist = selected.first()
        current = twist
        zones = selected.map { it.bounds() }
        relative = twist.center.subtract(eye)
        extraCount = selected.size - 1

        for (i in 0 until extraCount) {
            (val center, val axis, val angle, val length, val radius) = selected[i + 1]
            val c = center.subtract(eye)
            val k = i * 4
            extraAngles[k] = axis.x.toFloat(); extraAngles[k + 1] = axis.y.toFloat()
            extraAngles[k + 2] = axis.z.toFloat(); extraAngles[k + 3] = angle
            extraCenters[k] = c.x.toFloat(); extraCenters[k + 1] = c.y.toFloat()
            extraCenters[k + 2] = c.z.toFloat(); extraCenters[k + 3] = length
            extraRadii[i] = radius
        }

        used = false
        debugOutput("begin") { "symmetric twist active: angle=${Math.toDegrees(twist.angle.toDouble())}, length=${twist.length}, center=${twist.center}" }
    }

    @JvmStatic
    fun isActive(): Boolean = current != null

    @JvmStatic
    fun onShaderApplied(program: Int) {
        (val axis, val angle1 = angle, val length, val radius1 = radius) = current ?: return
        if (program == 0) return
        val angle = touched.getOrPut(program) { GL20.glGetUniformLocation(program, "bp_TwistAxisAngle") }
        if (angle < 0) return

        if (IrisCompat.renderingShadowPass()) {
            GL20.glUniform4f(angle, 0f, 0f, 0f, 0f)
            val count = GL20.glGetUniformLocation(program, "bp_TwistExtraCount")
            if (count >= 0) GL20.glUniform1i(count, 0)
            return
        }

        val center = GL20.glGetUniformLocation(program, "bp_TwistCenterLength")
        val radius = GL20.glGetUniformLocation(program, "bp_TwistRadius")

        if (center < 0 || radius < 0) {
            debugOutput("missing-uniforms") { "incomplete twist uniforms in program=$program" }
            return
        }
        GL20.glUniform4f(angle, axis.x.toFloat(), axis.y.toFloat(), axis.z.toFloat(), angle1)
        GL20.glUniform4f(center, relative.x.toFloat(), relative.y.toFloat(), relative.z.toFloat(), length)
        GL20.glUniform1f(radius, radius1)

        val count = GL20.glGetUniformLocation(program, "bp_TwistExtraCount")
        if (count >= 0) {
            GL20.glUniform1i(count, extraCount)
            if (extraCount > 0) {
                GL20.glUniform4fv(GL20.glGetUniformLocation(program, "bp_TwistExtraAngles[0]"), extraAngles)
                GL20.glUniform4fv(GL20.glGetUniformLocation(program, "bp_TwistExtraCenters[0]"), extraCenters)
                GL20.glUniform1fv(GL20.glGetUniformLocation(program, "bp_TwistExtraRadii[0]"), extraRadii)
            }
        }

        used = true
        debugOutput("uniforms") { "twist uniforms uploaded (program=$program)" }
    }

    internal fun end(warnIfUnused: Boolean = false): Boolean {
        current = null
        zones = emptyList()
        extraCount = 0
        if (touched.isNotEmpty()) {
            val previous = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM)
            try {
                for ([program, loc] in touched) if (loc >= 0 && GL20.glIsProgram(program)) {
                    GL20.glUseProgram(program)
                    GL20.glUniform4f(loc, 0f, 0f, 0f, 0f)
                    val count = GL20.glGetUniformLocation(program, "bp_TwistExtraCount")
                    if (count >= 0) GL20.glUniform1i(count, 0)
                }
            } finally {
                GL20.glUseProgram(previous)
            }
        }
        touched.clear()
        if (warnIfUnused && !used && !warned) {
            warned = true
            LOGGER.warn("[portal] No compatible terrain shader used for geometry interpolation; retaining rigid clip caps")
        }
        return used
    }

    @JvmStatic
    fun intersectsSection(x: Int, y: Int, z: Int): Boolean {
        if (zones.isEmpty() || IrisCompat.renderingShadowPass()) return false
        val bx = (x shl 4).toDouble()
        val by = (y shl 4).toDouble()
        val bz = (z shl 4).toDouble()
        return zones.any { b -> bx + 16 >= b.minX && bx <= b.maxX && by + 16 >= b.minY && by <= b.maxY &&
            bz + 16 >= b.minZ && bz <= b.maxZ }
    }

    internal fun capPose(eye: Vec3): PoseStack {
        val pose = PoseStack()
        (val center, val axis, val angle) = current ?: return pose
        if (!used || IrisCompat.renderingShadowPass()) return pose
        val c = center.subtract(eye)
        pose.translate(c.x, c.y, c.z)
        pose.mulPose(Quaternionf().rotationAxis(angle, axis.x.toFloat(), axis.y.toFloat(), axis.z.toFloat()))
        pose.translate(-c.x, -c.y, -c.z)
        return pose
    }

    private val POSITION = Regex("""\bPosition\s*\+\s*ChunkOffset\b""")
    private val MAIN = Regex("""\bvoid\s+main\s*\(\s*(?:void)?\s*\)""")
    private val CHUNK = Regex("""\buniform\s+vec3\s+ChunkOffset\s*;""")
    private val VERTEX = Regex("""\bin\s+vec3\s+Position\s*;""")

    @JvmStatic
    fun patchTerrain(chunks: List<String>): List<String> {
        val source = chunks.joinToString("")

        if (source.contains("bp_TwistAxisAngle") || !CHUNK.containsMatchIn(source) ||
            !VERTEX.containsMatchIn(source) || !POSITION.containsMatchIn(source) || !source.contains("gl_Position")) return chunks

        val main = MAIN.find(source) ?: return chunks
        val head = source.substring(0, main.range.first)
        val body = source.substring(main.range.first)

        if (!POSITION.containsMatchIn(body)) return chunks

        return listOf(head + GLSL + POSITION.replace(body, "bp_twistPosition(Position + ChunkOffset)"))
    }

    private val SODIUM_MAIN_POSITION = Regex("""\b_vert_position\s*\+\s*translation\b""")
    private val SODIUM_TRANSLATION = Regex("""\bvec3\s+translation\s*=[\s(]*u_RegionOffset\s*\+\s*_get_draw_translation\s*\(\s*_draw_id\s*\)[\s)]*;""")
    private val IRIS_VERTEX = Regex("""\bvec4\s+getVertexPosition\s*\(\s*(?:void)?\s*\)""")
    private val IRIS_POSITION = Regex("""\b_vert_position\s*\+\s*(?:u_RegionOffset\s*\+\s*_get_draw_translation\s*\(\s*_draw_id\s*\)|_get_draw_translation\s*\(\s*_draw_id\s*\)\s*\+\s*u_RegionOffset)""")
    private val IRIS_RETURN = Regex("""(?<=\breturn\svec4\()[^;{}]*\b_vert_position\b[^;{}]*(?=,\s*1\.0\s*\)\s*;)""")

    @JvmStatic
    fun patchSodium(source: String): String {
        if (source.contains("bp_TwistAxisAngle") || !source.contains("u_RegionOffset") ||
            !source.contains("gl_Position") || !source.contains("_vert_init")) return source

        val iris = IRIS_VERTEX.find(source)
        val start = iris ?: MAIN.find(source) ?: return source
        val tail = source.substring(start.range.first)
        val position = when {
            iris == null && SODIUM_TRANSLATION.containsMatchIn(source) -> SODIUM_MAIN_POSITION
            iris != null && !IRIS_POSITION.containsMatchIn(tail) -> IRIS_RETURN
            else -> IRIS_POSITION
        }

        if (!position.containsMatchIn(tail)) {
            debugOutput("source-miss-${iris != null}") { "Sodium terrain shader detected, but position expression did not match" }
            return source
        }

        debugOutput("source-patched-${iris != null}") { "patched ${if (iris != null) "Iris/Sodium" else "Sodium"} terrain vertex shader" }
        return source.substring(0, start.range.first) + "\n" + GLSL + position.replace(tail) { "bp_twistPosition(${it.value})" }
    }

    private const val GLSL = """
    uniform vec4 bp_TwistAxisAngle;
    uniform vec4 bp_TwistCenterLength;
    uniform float bp_TwistRadius;
    uniform int bp_TwistExtraCount;
    uniform vec4 bp_TwistExtraAngles[3];
    uniform vec4 bp_TwistExtraCenters[3];
    uniform float bp_TwistExtraRadii[3];
    
    vec3 bp_twistDelta(vec3 p, vec4 axisAngle, vec4 centerLength, float rad) {
        vec3 n = axisAngle.xyz;
        vec3 q = p - centerLength.xyz;
        float d = dot(q, n);
        if (abs(d) >= 1.05 + centerLength.w) return vec3(0.0);
        
        vec3 r = q - n * d;
        float radius = length(r);
        if (radius >= rad + 2.0) return vec3(0.0);
        
        float w = (1.0 - smoothstep(1.05, 1.05 + centerLength.w, abs(d))) *
                (1.0 - smoothstep(rad, rad + 2.0, radius));
        float a = axisAngle.w * w;
        return (cos(a) - 1.0) * r + sin(a) * cross(n, r);
    }

    vec3 bp_twistPosition(vec3 p) {
        if (bp_TwistAxisAngle.w == 0.0) return p;
        
        vec3 delta = bp_twistDelta(p, bp_TwistAxisAngle, bp_TwistCenterLength, bp_TwistRadius);
        
        for (int i = 0; i < bp_TwistExtraCount; ++i)
            delta += bp_twistDelta(p, bp_TwistExtraAngles[i], bp_TwistExtraCenters[i], bp_TwistExtraRadii[i]);
        
        return p + delta;
    }

"""
}
