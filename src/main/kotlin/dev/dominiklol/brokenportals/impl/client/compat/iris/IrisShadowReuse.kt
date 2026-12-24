package dev.dominiklol.brokenportals.impl.client.compat.iris

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.logging.LogUtils
import dev.dominiklol.brokenportals.impl.mixin.compat.iris.IrisPipelineAccessor
import dev.dominiklol.brokenportals.impl.mixin.compat.iris.IrisShadowRendererAccessor
import net.irisshaders.iris.pipeline.IrisRenderingPipeline
import net.irisshaders.iris.pipeline.WorldRenderingPipeline
import net.irisshaders.iris.shadows.ShadowRenderer
import net.irisshaders.iris.uniforms.CapturedRenderingState
import net.minecraft.client.Minecraft
import org.joml.Matrix4f
import java.util.*
import kotlin.math.abs

internal object IrisShadowReuse {
    private val LOGGER = LogUtils.getLogger()

    private class Rendered(
        val modelView: Matrix4f, val x: Double, val y: Double, val z: Double, val batch: Int,
        val wide: Boolean,
        val view: Matrix4f,
    )

    private val rendered = WeakHashMap<ShadowRenderer, Rendered>()

    @JvmStatic
    var overrideModelView: Matrix4f? = null
        private set

    private var skipFor: ShadowRenderer? = null

    private var shiftedSkips = 0
    private var applied = 0
    private var shiftDisabled = false
    private var reportedWorking = false

    private var wideThisPass = false

    fun beginFrame(pipeline: WorldRenderingPipeline?, view: Matrix4f, anchored: Boolean = false) {
        overrideModelView = null
        skipFor = null
        if (pipeline !is IrisRenderingPipeline) return
        val renderer = (pipeline as IrisPipelineAccessor).`bp$getShadowRenderer`() ?: return
        decide(renderer, view, anchored)
    }

    @JvmStatic
    fun wideCullDistance(halfPlaneLength: Float): Double {
        wideThisPass = false
        if (!IrisPortalFrames.isInFrame() || IrisCompat.shadowReuseFromDepth <= 0 || !IrisCompat.shadowWideCulling) return 0.0
        val reach = IrisCompat.shadowReuseDistance
        val d = if (reach < 0f) halfPlaneLength.toDouble()
        else minOf(halfPlaneLength.toDouble(), (reach + IrisCompat.shadowCasterReach).toDouble())
        wideThisPass = d > 0.0
        return d
    }

    fun endFrame() {
        overrideModelView = null
        skipFor = null
    }

    private fun decide(renderer: ShadowRenderer, view: Matrix4f, anchored: Boolean) {
        val from = IrisCompat.shadowReuseFromDepth
        if (from <= 0 || (!anchored && IrisPortalFrames.currentDepth() < from)) return
        val acc = renderer as IrisShadowRendererAccessor
        if (acc.`bp$packHasVoxelization`() && !IrisCompat.shadowReuseWithVoxels) return

        val last = rendered[renderer] ?: return
        if (IrisPortalFrames.currentBatch() - last.batch > IrisCompat.shadowMaxAge) return
        if (!last.wide && !sameRotation(view, last.view)) return

        val cam = Minecraft.getInstance().gameRenderer.mainCamera.position
        val interval = acc.`bp$getIntervalSize`()
        if (sameCell(cam.x, last.x, interval) && sameCell(cam.y, last.y, interval) && sameCell(cam.z, last.z, interval)) {
            skipFor = renderer
            return
        }

        if (shiftDisabled) return
        val dx = cam.x - last.x
        val dy = cam.y - last.y
        val dz = cam.z - last.z
        val limit = IrisCompat.shadowReuseDistance
        if (!anchored && limit >= 0f && dx * dx + dy * dy + dz * dz > limit.toDouble() * limit) return

        if (shiftedSkips >= 60 && applied == 0) {
            LOGGER.warn("[portal] shifted shadow map reuse disabled: the corrected shadowModelView never reached Iris; same-cell reuse stays on")
            shiftDisabled = true
            return
        }
        shiftedSkips++
        overrideModelView = Matrix4f(last.modelView).translate(dx.toFloat(), dy.toFloat(), dz.toFloat())
        skipFor = renderer
    }

    @JvmStatic
    fun keepShadowMapThisFrame(): Boolean = skipFor != null && IrisPortalFrames.isInFrame()

    @JvmStatic
    fun shouldSkip(renderer: ShadowRenderer): Boolean {
        if (!IrisPortalFrames.isInFrame()) return false
        return renderer === skipFor
    }

    private fun sameRotation(a: Matrix4f, b: Matrix4f): Boolean {
        val eps = 1e-4f
        return abs(a.m00() - b.m00()) < eps && abs(a.m01() - b.m01()) < eps &&
            abs(a.m02() - b.m02()) < eps && abs(a.m10() - b.m10()) < eps &&
            abs(a.m11() - b.m11()) < eps && abs(a.m12() - b.m12()) < eps &&
            abs(a.m20() - b.m20()) < eps && abs(a.m21() - b.m21()) < eps &&
            abs(a.m22() - b.m22()) < eps
    }

    private fun sameCell(a: Double, b: Double, interval: Float): Boolean {
        if (interval == 0f) return a == b
        val half = interval / 2f
        val fa = a.toFloat()
        val fb = b.toFloat()
        val snapA = fa - (fa % interval - half)
        val snapB = fb - (fb % interval - half)
        return abs(snapA - snapB) < 1e-3f
    }

    @JvmStatic
    fun applyOverride(target: PoseStack) {
        val o = overrideModelView ?: return
        target.last().pose().set(o)
        applied++
        if (!reportedWorking) {
            reportedWorking = true
            LOGGER.info("[portal] shifted shadow map reuse active")
        }
    }

    @JvmStatic
    fun recordRendered(renderer: ShadowRenderer) {
        val mv = ShadowRenderer.MODELVIEW ?: return
        val cam = Minecraft.getInstance().gameRenderer.mainCamera.position
        rendered[renderer] = Rendered(
            Matrix4f(mv), cam.x, cam.y, cam.z,
            IrisPortalFrames.currentBatch() + if (IrisPortalFrames.isInFrame()) 0 else 1,
            wideThisPass || (IrisPortalFrames.isInFrame() && !IrisCompat.shadowWideCulling),
            Matrix4f(CapturedRenderingState.INSTANCE.gbufferModelView)
        )
        wideThisPass = false
    }

    fun clear() {
        rendered.clear()
        overrideModelView = null
        skipFor = null
    }
}
