package dev.dominiklol.brokenportals.impl.client.renderer

import dev.dominiklol.brokenportals.api.PortalPlane
import dev.dominiklol.brokenportals.impl.compat.iris.PortalClipShaderPatch
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap
import net.minecraft.world.phys.Vec3
import org.joml.Matrix4f
import org.joml.Vector3f
import org.joml.Vector4f
import org.lwjgl.opengl.GL11
import org.lwjgl.opengl.GL20
import org.lwjgl.opengl.GL30
import java.util.function.BooleanSupplier
import kotlin.math.abs
import kotlin.math.min

object PortalClip {
    const val UNIFORM = PortalClipShaderPatch.UNIFORM

    private const val COPLANAR_TOLERANCE = 1.0 / 16384.0

    @JvmField
    var debugDisabled = false

    @JvmField
    var debugMaxDepth = Int.MAX_VALUE

    @JvmField
    var suppressed: BooleanSupplier? = null

    private var currentDepth = 0
    private var active = false
    private var glEnabled = false
    private val plane = FloatArray(4)
    private var planeOffset = 0f
    private val terrainPlane = FloatArray(4)

    @JvmRecord
    private data class Uniforms(val plane: Int, val offset: Int, val terrain: Int)

    private val locations = Int2ObjectOpenHashMap<Uniforms>()

    @JvmStatic
    fun isActive(): Boolean = active

    internal fun coplanarTolerance(cameraDistance: Double): Double =
        min(COPLANAR_TOLERANCE, abs(cameraDistance) * 0.25)

    internal fun nearPlanePoint(exit: PortalPlane, cameraDistance: Double): Vec3 {
        val side = if (cameraDistance >= 0.0) 1.0 else -1.0
        return exit.center.add(exit.normal.scale(side * coplanarTolerance(cameraDistance)))
    }

    fun begin(view: Matrix4f, projection: Matrix4f, exit: PortalPlane?, vPos: Vec3, depth: Int) {
        currentDepth = depth
        if (exit == null) {
            active = false
            setGl(false)
            return
        }

        val d = exit.signedDistance(vPos)
        val side = if (d >= 0.0) 1.0 else -1.0
        val n = exit.normal
        val p = nearPlanePoint(exit, d)

        terrainPlane[0] = (-side * n.x).toFloat()
        terrainPlane[1] = (-side * n.y).toFloat()
        terrainPlane[2] = (-side * n.z).toFloat()
        terrainPlane[3] = (-abs(d) + coplanarTolerance(d)).toFloat()

        val pv = Vector3f((p.x - vPos.x).toFloat(), (p.y - vPos.y).toFloat(), (p.z - vPos.z).toFloat())
        view.transformPosition(pv)
        val nv = Vector3f((-side * n.x).toFloat(), (-side * n.y).toFloat(), (-side * n.z).toFloat())
        view.transformDirection(nv)

        planeOffset = -nv.dot(pv)
        val c = Vector4f(nv.x, nv.y, nv.z, 0f)
        Matrix4f(projection).invert().transpose().transform(c)

        plane[0] = c.x; plane[1] = c.y; plane[2] = c.z; plane[3] = c.w
        active = true

        onProgramBound(GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM))
    }

    fun end() {
        active = false
        setGl(false)
    }

    fun forgetPrograms() {
        locations.clear()
    }

    @JvmStatic
    fun onProgramBound(program: Int) {
        if (!active) {
            if (glEnabled) setGl(false)
            return
        }

        if (program == 0 || debugDisabled || currentDepth > debugMaxDepth || suppressed?.asBoolean == true) {
            setGl(false)
            return
        }

        (val plane1 = plane, val offset, val terrain) = locations[program] ?: Uniforms(
            GL20.glGetUniformLocation(program, UNIFORM),
            GL20.glGetUniformLocation(program, PortalClipShaderPatch.OFFSET_UNIFORM),
            GL20.glGetUniformLocation(program, PortalClipShaderPatch.TERRAIN_UNIFORM),
        ).also { locations.put(program, it) }

        if (terrain >= 0) {
            GL20.glUniform4f(terrain, terrainPlane[0], terrainPlane[1], terrainPlane[2], terrainPlane[3])
            setGl(true)
            return
        }

        if (plane1 < 0 || offset < 0) {
            setGl(false)
            return
        }
        GL20.glUniform4f(plane1, plane[0], plane[1], plane[2], plane[3])
        GL20.glUniform1f(offset, planeOffset)
        setGl(true)
    }

    @JvmStatic
    fun onProgramUnbound() {
        if (glEnabled) setGl(false)
    }

    private fun setGl(on: Boolean) {
        if (on == glEnabled) return
        glEnabled = on
        if (on) GL11.glEnable(GL30.GL_CLIP_DISTANCE0) else GL11.glDisable(GL30.GL_CLIP_DISTANCE0)
    }
}
