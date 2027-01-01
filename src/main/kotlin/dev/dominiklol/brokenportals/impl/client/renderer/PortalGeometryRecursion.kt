package dev.dominiklol.brokenportals.impl.client.renderer

import com.mojang.blaze3d.pipeline.RenderTarget
import com.mojang.blaze3d.pipeline.TextureTarget
import com.mojang.blaze3d.platform.GlStateManager
import com.mojang.blaze3d.platform.Lighting
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.vertex.BufferUploader
import com.mojang.blaze3d.vertex.DefaultVertexFormat
import com.mojang.blaze3d.vertex.Tesselator
import com.mojang.blaze3d.vertex.VertexFormat
import dev.dominiklol.brokenportals.impl.client.compat.iris.IrisCompat
import dev.dominiklol.brokenportals.impl.client.compat.iris.IrisPortalFrames
import dev.dominiklol.brokenportals.impl.client.renderer.PortalRenderer.Ctx
import dev.dominiklol.brokenportals.impl.client.renderer.PortalRenderer.Fog
import dev.dominiklol.brokenportals.impl.client.renderer.PortalRenderer.Job
import dev.dominiklol.brokenportals.impl.client.renderer.PortalRenderer.ProjectedFace
import dev.dominiklol.brokenportals.impl.client.renderer.PortalRenderer.SurfaceFog
import dev.dominiklol.brokenportals.impl.client.renderer.PortalRenderer.View
import dev.dominiklol.brokenportals.impl.client.terrain.PortalTerrain
import dev.dominiklol.brokenportals.impl.client.terrain.VanillaTerrain
import net.minecraft.client.renderer.GameRenderer
import net.minecraft.client.renderer.RenderType
import net.minecraft.client.renderer.culling.Frustum
import net.minecraft.world.level.material.FogType
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import net.thebrokenscript.brokencore.api.client.blocks.BlockRenderLayers
import net.thebrokenscript.brokencore.api.platform.PlatformRendering
import net.thebrokenscript.brokencore.impl.compat.immersivePtl.ImmPtlCompat
import org.joml.Matrix4f
import org.joml.Vector3f
import org.lwjgl.opengl.GL11
import org.lwjgl.opengl.GL13
import org.lwjgl.opengl.GL32
import org.lwjgl.opengl.GL33
import org.joml.Matrix3d
import org.joml.Matrix4d
import org.joml.Vector3d
import org.joml.Vector4d
import kotlin.math.*

@JvmRecord
private data class RepeatLayer(
    val eye: Vec3, val rotation: Matrix4f, val projection: Matrix4f, val opening: List<Vector3f>,
    val rect: IntArray, val frustum: Frustum,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false

        other as RepeatLayer

        if (eye != other.eye) return false
        if (rotation != other.rotation) return false
        if (projection != other.projection) return false
        if (opening != other.opening) return false
        if (!rect.contentEquals(other.rect)) return false
        if (frustum != other.frustum) return false

        return true
    }

    override fun hashCode(): Int {
        var result = eye.hashCode()
        result = 31 * result + rotation.hashCode()
        result = 31 * result + projection.hashCode()
        result = 31 * result + opening.hashCode()
        result = 31 * result + rect.contentHashCode()
        result = 31 * result + frustum.hashCode()
        return result
    }
}

@JvmRecord
private data class RepeatPlan(val layers: List<RepeatLayer>, val tail: List<Vector3f>?, val picture: RepeatLayer? = null)

private fun PortalRenderer.bentFrustum(
    ctx: Ctx, twist: PortalGeometryInterpolation.Twist, eye: Vec3, rotation: Matrix4f, base: Matrix4f, crop: FloatArray,
): Frustum {
    val toScreen = Matrix4d(base).mul(Matrix4d(rotation))
    val fromScreen = Matrix4d(toScreen).invert()

    fun ray(x: Float, y: Float): Vector3d {
        val near = fromScreen.transform(Vector4d(x.toDouble(), y.toDouble(), -1.0, 1.0))
        val far = fromScreen.transform(Vector4d(x.toDouble(), y.toDouble(), 0.0, 1.0))
        return Vector3d(far.x / far.w - near.x / near.w, far.y / far.w - near.y / near.w, far.z / far.w - near.z / near.w)
    }

    val rays = listOf(ray(crop[0], crop[1]), ray(crop[2], crop[1]), ray(crop[2], crop[3]), ray(crop[0], crop[3]))
    val out = crop.copyOf()
    var everything = false

    for (field in PortalGeometryInterpolation.select(ctx.level, eye, twist)) {
        val center = field.center.subtract(eye)
        val at = center.dot(field.axis)
        val axis = if (at < 0.0) field.axis.scale(-1.0) else field.axis
        val u = if (abs(axis.y) > 0.5) Vec3(1.0, 0.0, 0.0) else Vec3(0.0, 1.0, 0.0)
        val v = axis.cross(u)
        val reach = field.length + PortalGeometryInterpolation.SEAM
        val limit = field.radius + 2.0

        val start = if (field == twist) abs(at) else max(abs(at) - reach, 0.0)

        for (distance in doubleArrayOf(start, abs(at) + reach)) {
            val middle = center.add(axis.scale(distance - abs(at)))
            val radius = rays.maxOf { ray ->
                val along = ray.x * axis.x + ray.y * axis.y + ray.z * axis.z
                if (along <= 1e-6 * ray.length()) limit
                else Vec3(ray.x, ray.y, ray.z).scale(distance / along).distanceTo(middle)
            }.coerceAtMost(limit) * 1.25 // The bends of both portals add up in short rooms.

            for (a in doubleArrayOf(-radius, radius)) for (b in doubleArrayOf(-radius, radius)) {
                val p = middle.add(u.scale(a)).add(v.scale(b))
                val q = toScreen.transform(Vector4d(p.x, p.y, p.z, 1.0))
                if (q.w < 0.05) {
                    everything = everything || field == twist || abs(at) <= reach
                    continue
                }
                out[0] = min(out[0], (q.x / q.w).toFloat())
                out[1] = min(out[1], (q.y / q.w).toFloat())
                out[2] = max(out[2], (q.x / q.w).toFloat())
                out[3] = max(out[3], (q.y / q.w).toFloat())
            }
        }
    }

    val cull = if (everything || out.any { !it.isFinite() }) twistCullProjection(base) else {
        val w = max(out[2] - out[0], 1e-4f) * 1.02f
        val h = max(out[3] - out[1], 1e-4f) * 1.02f
        Matrix4f().m00(2f / w).m11(2f / h).m30(-(out[0] + out[2]) / w).m31(-(out[1] + out[3]) / h).mul(base)
    }
    return Frustum(rotation, cull).also { it.prepare(eye.x, eye.y, eye.z) }
}

private fun boundsFor(ctx: Ctx, twist: PortalGeometryInterpolation.Twist?): AABB? =
    twist?.bounds()?.takeIf { ctx.terrain === VanillaTerrain }

private inline fun <T> PortalRenderer.withBentIrisCulling(ctx: Ctx, bent: Boolean, draw: () -> T): T {
    if (!bent) return draw()
    val saved = irisCullProjection
    irisCullProjection = twistCullProjection(withFarScaled(ctx.baseProjection))
    try {
        return draw()
    } finally {
        irisCullProjection = saved
    }
}

private fun PortalRenderer.repeatLayers(ctx: Ctx, view: View, job: Job, first: ProjectedFace): RepeatPlan {
    val layers = ArrayList<RepeatLayer>()
    val bounds = first.pixelBounds?.copyOf() ?: return RepeatPlan(layers, null)
    val w = view.target.width
    val h = view.target.height
    val base = withFarScaled(ctx.baseProjection)
    var rotation = view.view
    var eye = view.pos
    var opening = first.polygon
    val backed = wallBacking(job, view.pos)
    val twist = geometryTwist(job)
    repeat((maxDepth - view.depth).coerceIn(0, 254)) {
        eye = job.transform.point(eye)
        rotation = job.transform.viewMatrix(rotation)

        val projection = if (irisMode) {
            mapToCorner(IrisPortalFrames.closeExitProjection(ctx.baseProjection, job.planeB, eye), view.scale)
        } else obliqueProjection(base, rotation, job.planeB, eye)
            ?: return RepeatPlan(layers, opening.takeIf { layers.isNotEmpty() })

        val left = bounds[0] * 2f / w - 1f
        val right = bounds[2] * 2f / w - 1f
        val bottom = bounds[1] * 2f / h - 1f
        val top = bounds[3] * 2f / h - 1f
        val frustum = if (twist == null) cropFrustum(rotation, base, left, right, bottom, top, eye)
        else bentFrustum(ctx, twist, eye, rotation, base, floatArrayOf(left, bottom, right, top))

        layers.add(RepeatLayer(eye, rotation, projection, opening,
            intArrayOf(bounds[0], bounds[1], bounds[2] - bounds[0], bounds[3] - bounds[1]), frustum))

        val counted = (recursionFog && repeatedFogTail) || job.a?.noFog == true

        val far = abs(job.planeA.signedDistance(eye)) >= ctx.gameRenderer.renderDistance

        if (far && !counted) return RepeatPlan(layers, null)

        if (job.a?.acceptsFrom(eye) == false) return RepeatPlan(layers, null)

        val poly = projectQuad(openCorners(job.a, job.planeA, eye), eye, rotation, projection, true) ?: return RepeatPlan(layers, null)

        bounds[0] = max(bounds[0], floor((poly.minOf { it.x } * 0.5f + 0.5f) * w).toInt())
        bounds[1] = max(bounds[1], floor((poly.minOf { it.y } * 0.5f + 0.5f) * h).toInt())
        bounds[2] = min(bounds[2], ceil((poly.maxOf { it.x } * 0.5f + 0.5f) * w).toInt())
        bounds[3] = min(bounds[3], ceil((poly.maxOf { it.y } * 0.5f + 0.5f) * h).toInt())

        if (bounds[2] <= bounds[0] || bounds[3] <= bounds[1]) return RepeatPlan(layers, null)
        opening = wallDepthPoly(poly, wallDepthCorrection(job.planeA, eye,
            Matrix4f(projection).mul(rotation), w, h, backed))
        if (counted && (far || view.depth + layers.size >= ceil(fogEnd).toInt())) return RepeatPlan(layers, opening)
    }

    return RepeatPlan(layers, opening.takeIf { layers.isNotEmpty() })
}

private fun PortalRenderer.repeatPolygon(
    poly: List<Vector3f>, background: Boolean, sky: Int?, fog: FloatArray, alpha: Float = 1f,
) {
    withIdentityModelView {
        setProjection(Matrix4f())
        val textured = background && sky != null
        val previous = RenderSystem.getShaderTexture(0)
        if (textured) {
            RenderSystem.setShader { GameRenderer.getPositionTexShader() }
            RenderSystem.setShaderTexture(0, sky)
            RenderSystem.setShaderColor(1f, 1f, 1f, 1f)
        } else {
            RenderSystem.setShader { GameRenderer.getPositionShader() }
            RenderSystem.setShaderColor(fog[0], fog[1], fog[2], alpha)
        }
        val buf = Tesselator.getInstance().begin(VertexFormat.Mode.TRIANGLE_FAN,
            if (textured) DefaultVertexFormat.POSITION_TEX else DefaultVertexFormat.POSITION)
        for (p in poly) {
            val vertex = buf.addVertex(p.x, p.y, if (background) 1f else (p.z - PORTAL_NDC_DEPTH_BIAS).coerceIn(-1f, 1f))
            if (textured) vertex.setUv(p.x * 0.5f + 0.5f, p.y * 0.5f + 0.5f)
        }

        GL11.glEnable(GL32.GL_DEPTH_CLAMP)
        BufferUploader.drawWithShader(buf.buildOrThrow())
        GL11.glDisable(GL32.GL_DEPTH_CLAMP)
        if (textured) RenderSystem.setShaderTexture(0, previous)
        RenderSystem.setShaderColor(1f, 1f, 1f, 1f)
    }
}

internal fun PortalRenderer.fillOpening(ctx: Ctx, view: View, job: Job, anySize: Boolean = false) {
    if (!repeatedFogTail && job.a?.noFog != true) return
    val face = projectFace(view, job, anySize) ?: return
    val poly = wallDepthPoly(face.polygon, view, job)
    if (poly.size < 3) return

    val color = view.fog?.color ?: RenderSystem.getShaderFogColor().copyOf()

    view.target.bindWrite(true)
    applyScissor(view.scissor)

    if (closeWithRoom(ctx, view, job, poly) ||
        fillWithImage(job.a, view.depth, poly, view.target, view.pos, view.view, view.projection)) {
        applyViewState(view.view, view.projection)
        return
    }

    withIdentityModelView {
        setProjection(Matrix4f())

        RenderSystem.enableDepthTest()
        RenderSystem.depthFunc(GL11.GL_LEQUAL)
        RenderSystem.depthMask(true)
        RenderSystem.colorMask(true, true, true, false)
        RenderSystem.disableBlend()
        RenderSystem.disableCull()

        GL11.glEnable(GL32.GL_DEPTH_CLAMP)

        RenderSystem.setShader { GameRenderer.getPositionShader() }
        RenderSystem.setShaderColor(color[0], color[1], color[2], 1f)

        val mask = PortalMaskProjection.of(view, job)
        if (mask != null) {
            PortalSurfaceProgram.solid(poly, mask, color)
        } else {
            val buf = Tesselator.getInstance().begin(VertexFormat.Mode.TRIANGLE_FAN, DefaultVertexFormat.POSITION)
            for (v in poly) buf.addVertex(v.x, v.y, v.z - PORTAL_NDC_DEPTH_BIAS)
            BufferUploader.drawWithShader(buf.buildOrThrow())
        }

        GL11.glDisable(GL32.GL_DEPTH_CLAMP)

        RenderSystem.setShaderColor(1f, 1f, 1f, 1f)
        RenderSystem.colorMask(true, true, true, true)
        RenderSystem.enableCull()
    }
    applyViewState(view.view, view.projection)
}

private fun PortalRenderer.showsIn(corners: List<Vec3>, layer: RepeatLayer, width: Int, height: Int): Boolean {
    val poly = projectQuad(corners, layer.eye, layer.rotation, layer.projection, true) ?: return false
    val [x, y, w, h] = layer.rect
    val left = max((poly.minOf { it.x } * 0.5f + 0.5f) * width, x.toFloat())
    val right = min((poly.maxOf { it.x } * 0.5f + 0.5f) * width, (x + w).toFloat())
    val bottom = max((poly.minOf { it.y } * 0.5f + 0.5f) * height, y.toFloat())
    val top = min((poly.maxOf { it.y } * 0.5f + 0.5f) * height, (y + h).toFloat())
    if (right <= left || top <= bottom) return false
    return max(right - left, top - bottom) >= minPortalPixels &&
        (right - left) * (top - bottom) >= minPortalPixels * minPortalPixels / 2
}

private var stencilPassActive = false

internal fun PortalRenderer.drawRepeatedTerrain(ctx: Ctx, view: View, job: Job): Boolean {
    if (!repeatedTerrainRecursion || (irisMode && !IrisPortalFrames.hasDepth) || ctx.world != null ||
        view.foreign != 0 || debugStage < 4 ||
        PortalStencilTarget.repeatTargetUnsupported) return false
    val entry = job.a ?: return false
    if (!samePortal(entry, view.via?.a)) return false

    if (stencilPassActive || ImmPtlCompat.isRenderingPortal()) return false
    val face = projectFace(view, job) ?: return false
    val plan = withPicture(ctx, view, job, repeatLayers(ctx, view, job, face))

    val layers = plan.layers
    if (layers.isEmpty()) return false

    for (other in pairs(ctx.level)) {
        if (samePortal(other.a, entry) || samePortal(other.a, job.b) || other.a.noRender) continue
        val plane = other.planeA
        val box = plane.quadBox.inflate(0.01)

        if (layers.any { layer ->
                val eye = layer.eye
                other.accepts(eye) && layer.frustum.isVisible(box) &&
                    plane.corners.any { corner ->
                        job.planeB.signedDistance(corner) * sign(job.planeB.signedDistance(eye)) <= 0.001
                    } && showsIn(plane.corners, layer, view.target.width, view.target.height)
            } && !PortalOcclusionQueries.lastHidden(ctx.level, view, other.a) &&
            !RepeatVisibility.hidden(ctx.level, job, layers.first().eye, other)) {
            logNotRepeated(job, view, other.a)
            return false
        }
    }

    val union = object : Frustum(view.view, ctx.baseProjection) {
        override fun isVisible(box: AABB): Boolean = layers.any { it.frustum.isVisible(box) } ||
            plan.picture?.frustum?.isVisible(box) == true
    }

    val first = layers.first()
    val recursive = PortalTerrain.RecursivePass(job.planeB, ctx.baseProjection, -1f, 1f, -1f, 1f)
    ctx.terrain.setPass(null, null, recursive)
    PortalTerrain.reach = PortalTerrain.reachOf(view.depth + 1, vanillaExitDistance(ctx, job, first.eye))
    try {
        val shared = !irisMode && ctx.terrain === VanillaTerrain && job.transform.isTranslation
        if (shared) {
            val prepared = ctx.terrain.prepare(ctx.lr, ctx.level, first.eye, union, null)
            if (!ctx.terrain.beginFace(ctx.lr, ctx.level, first.eye, union, prepared, job.planeB, null)) return false
        }
        try {
            if (shared && ctx.acc.`bp$VisibleSections`().isEmpty) return false
            val target = PortalStencilTarget.repeatTarget(view.target.width, view.target.height) ?: return false
            ctx.mc.profiler.push("portal_repeated_terrain")
            var completed = false
            stencilPassActive = true
            val ok = try {
                if (irisMode) {
                    completed = PortalGpuProfiler.measure(PortalGpuProfiler.Stage.REPEATED_GEOMETRY) {
                        drawRepeatLayers(ctx, view, job, plan, target, false, recursive)
                    }
                    true
                } else IrisCompat.withLevelPipeline(ctx.lr) {
                    PortalGpuProfiler.measure(PortalGpuProfiler.Stage.REPEATED_GEOMETRY) {
                        completed = drawRepeatLayers(ctx, view, job, plan, target, shared, recursive)
                    }
                }
            } finally {
                stencilPassActive = false
                ctx.mc.profiler.pop()
            }
            if (!ok || !completed) return false
            view.target.bindWrite(true)
            applyScissor(view.scissor)
            composite(wallDepthPoly(face.polygon, view, job), target.colorTextureId, view.projection,
                fog = fogOf(view), mask = PortalMaskProjection.of(view, job))
            passes++
            deepest = max(deepest, view.depth + layers.size)
            return true
        } finally {
            if (shared) ctx.terrain.endFace(ctx.lr)
        }
    } finally {
        ctx.terrain.setPass(null, null)
        view.target.bindWrite(true)
        applyScissor(view.scissor)
        applyViewState(view.view, view.projection)
    }
}

private fun PortalRenderer.vanillaExitDistance(ctx: Ctx, job: Job, eye: Vec3): Float =
    if (ctx.terrain === VanillaTerrain) toExit(job, eye) else 0f

private fun PortalRenderer.layerFogs(ctx: Ctx, view: View, job: Job, plan: RepeatPlan): Array<FloatArray?>? {
    val noFog = job.a?.noFog == true
    if (!recursionFog && !noFog) return null
    val ref = frameFog ?: return null
    val renderDistance = max(ctx.gameRenderer.renderDistance, 32f)
    val own = view.fog
    if (ctx.camera.fluidInCamera != FogType.NONE || ref.end < renderDistance * 0.9f ||
        (own != null && !own.recursive && own.end < renderDistance * 0.9f)) return null
    if (noFog) return Array(plan.layers.size) { floatArrayOf(NO_FOG, NO_FOG * 2f, 0f) }

    val end = fogEnd
    val start = fogStart

    return Array(plan.layers.size) { i ->
        val depth = view.depth + i + 1
        tunnelFogFor(job, plan.layers[i].eye, depth, ref.start, ref.end, renderDistance, start, end)?.let {
            val t = ((depth - 1 - start) / (end - start)).coerceIn(0f, 1f)
            val limited = limitFog(it, PortalTerrain.limit(ctx.gameRenderer.renderDistance, toExit(job, plan.layers[i].eye)))
            floatArrayOf(limited[0], limited[1], t * t * (3f - 2f * t))
        }
    }
}

private fun applyLayerFog(view: View, fog: FloatArray?) {
    val start = fog?.get(0) ?: view.fog?.start ?: return
    val end = fog?.get(1) ?: view.fog?.end ?: return
    RenderSystem.setShaderFogStart(start)
    RenderSystem.setShaderFogEnd(end)
}

private fun PortalRenderer.layerKey(view: View, job: Job, index: Int): Long =
    (passKey(view, job) * 31 + index) * 31 + 0x5EEDL

private fun stencil(func: Int, ref: Int, write: Boolean, incr: Boolean = false) {
    GL11.glStencilMask(if (write) 0xff else 0)
    GL11.glStencilFunc(func, ref, 0xff)
    GL11.glStencilOp(GL11.GL_KEEP, GL11.GL_KEEP, if (incr) GL11.GL_INCR else GL11.GL_KEEP)
}

private fun PortalRenderer.promote(
    opening: List<Vector3f>, from: Int, first: Boolean, fog: FloatArray, mask: PortalMaskProjection?
) {
    RenderSystem.disableCull()
    RenderSystem.disableBlend()
    RenderSystem.depthMask(false)
    RenderSystem.colorMask(false, false, false, false)
    RenderSystem.depthFunc(if (first) GL11.GL_ALWAYS else GL11.GL_LEQUAL)

    stencil(GL11.GL_EQUAL, from, write = true, incr = true)

    if (mask == null) {
        repeatPolygon(opening, false, null, fog)
    } else {
        GL11.glEnable(GL32.GL_DEPTH_CLAMP)
        try {
            PortalSurfaceProgram.solid(opening, mask, fog)
        } finally {
            GL11.glDisable(GL32.GL_DEPTH_CLAMP)
        }
    }
}

private fun PortalRenderer.clearLayers(fogColor: FloatArray) {
    GL11.glStencilMask(0xff)
    GL11.glClearStencil(0)

    if (debugRepeatHoles) GL11.glClearColor(1f, 0f, 1f, 1f)
    else GL11.glClearColor(fogColor[0], fogColor[1], fogColor[2], 1f)

    GL11.glClearDepth(1.0)

    RenderSystem.depthMask(true)
    RenderSystem.colorMask(true, true, true, true)

    GL11.glClear(GL11.GL_COLOR_BUFFER_BIT or GL11.GL_DEPTH_BUFFER_BIT or GL11.GL_STENCIL_BUFFER_BIT)
}

private fun PortalRenderer.drawRepeatLayers(
    ctx: Ctx, view: View, job: Job, plan: RepeatPlan, target: TextureTarget, shared: Boolean,
    recursive: PortalTerrain.RecursivePass,
): Boolean {
    val layers = plan.layers
    val front = StencilFaceState(false)
    val back = StencilFaceState(true)
    val fog = Fog.capture()
    val fogColor = view.fog?.color ?: fog.color
    val sky = skyTarget?.takeIf { skyFrame == frame }?.colorTextureId
    val skyFill = sky.takeIf { view.unrotated && job.transform.isTranslation }
    val prepared = arrayOfNulls<Any?>(layers.size)
    val twist = geometryTwist(job)
    val twistBounds = boundsFor(ctx, twist)

    try {
        target.bindWrite(true)
        applyScissor(layers.first().rect)
        GL11.glEnable(GL11.GL_STENCIL_TEST)
        clearLayers(fogColor)
        RenderSystem.enableDepthTest()
        view.fog?.let {
            RenderSystem.setShaderFogStart(it.start)
            RenderSystem.setShaderFogEnd(it.end)
        }
        val layerFog = layerFogs(ctx, view, job, plan)

        val picture = if (irisMode) plan.picture?.let { irisPicture(ctx, view, job, it, view.depth + layers.size + 1, fog) }
        else plan.picture?.takeIf {
            drawPicture(ctx, view, job, it, view.depth + layers.size, layers.size, plan.tail, target, shared, recursive, fog,
                fogColor, layerFog?.lastOrNull())
        }?.let { PortalEndImage.copyOf(target, it.rect, depth = true) }
        if (plan.picture != null) {
            target.bindWrite(true)
            GL11.glEnable(GL11.GL_STENCIL_TEST)
            RenderSystem.enableDepthTest()
            applyScissor(layers.first().rect)
            clearLayers(fogColor)
            RenderSystem.setShaderFogStart(view.fog?.start ?: fog.start)
            RenderSystem.setShaderFogEnd(view.fog?.end ?: fog.end)
        }

        fun maskFor(index: Int): PortalMaskProjection? {
            if (index == 0) return PortalMaskProjection.of(view, job)
            (val eye, val rotation, val projection) = layers[index - 1]
            return PortalMaskProjection.of(job.a, eye, rotation, projection)
        }

        for (index in layers.indices) {
            val layer = layers[index]
            val depth = view.depth + index + 1

            val shaded = if (irisMode) {
                GL11.glDisable(GL11.GL_STENCIL_TEST)
                RenderSystem.colorMask(true, true, true, true)
                RenderSystem.depthMask(true)
                val out = targetFor(view.depth + 1, view.target, 1f)
                withCameraAt(ctx.camera, layer.eye, layer.rotation) {
                    withBentIrisCulling(ctx, twist != null) {
                        irisDestinationBody(ctx.withBaseProjection(layer.projection), out, layer.eye,
                            layer.rotation, job, depth, stencilCopy = true, portalRect = layer.rect)
                    }
                }
                if (!IrisPortalFrames.hasDepth) return false
                target.bindWrite(true)
                GL11.glEnable(GL11.GL_STENCIL_TEST)
                RenderSystem.enableDepthTest()
                out
            } else null
            applyScissor(layer.rect)
            promote(layer.opening, index, index == 0, fog.color, maskFor(index))

            stencil(GL11.GL_EQUAL, index + 1, write = false)
            RenderSystem.depthFunc(GL11.GL_ALWAYS)
            RenderSystem.depthMask(true)
            RenderSystem.colorMask(true, true, true, true)
            if (shaded != null) {
                val surface = layerFog?.get(index)?.let { f ->

                    SurfaceFog(Fog(f[0], f[1], 0, fogColor.copyOf(4).also { it[3] = 1f }),
                        Matrix4f(layer.projection).mul(layer.rotation).invert(), target.width, target.height,
                        fadeStart = f[2])
                } ?: SurfaceFog(Fog(0f, 0f, 0, fog.color), view.projection, target.width, target.height)
                if (!PortalSurfaceProgram.draw(layer.opening, shaded.colorTextureId, 0.5f, 0.5f,
                        0.5f, 0.5f, surface, shaded.depthTextureId)) return false
                continue
            }
            val fogged = layerFog?.get(index)

            val layerSky = skyFill.takeIf { fogged == null || fogged[2] < 0.5f }
            repeatPolygon(layer.opening, true, layerSky, fogColor)
            RenderSystem.enableCull()
            applyViewState(layer.rotation, layer.projection)
            applyLayerFog(view, fogged)

            val p = layer.eye
            if (!shared) {
                ctx.terrain.setPass(layerKey(view, job, index), layer.rotation, recursive)
                prepared[index] = ctx.terrain.prepare(ctx.lr, ctx.level, p, layer.frustum, twistBounds)
                if (!ctx.terrain.beginFace(ctx.lr, ctx.level, p, layer.frustum, prepared[index], job.planeB, twistBounds)) return false
            }
            try {
                withCameraAt(ctx.camera, p, layer.rotation) {
                    drawLayerOpaque(ctx, job, layer, depth, index, target, twist = twist)
                }
            } finally {
                if (!shared) ctx.terrain.endFace(ctx.lr)
            }
        }

        val noFog = job.a?.noFog == true
        val tail = plan.tail?.takeIf { repeatedFogTail || noFog }
        if (tail != null) {
            applyScissor(layers.last().rect)
            promote(tail, layers.size, false, fog.color, maskFor(layers.size))
            stencil(GL11.GL_EQUAL, layers.size + 1, write = false)
            RenderSystem.depthFunc(GL11.GL_ALWAYS)
            RenderSystem.depthMask(true)
            RenderSystem.colorMask(true, true, true, true)
            repeatPolygon(tail, true, null, fogColor)
        }

        if (!irisMode && (repeatedTranslucent || repeatedParticleLayers > 0))
            drawLayersTranslucent(ctx, view, job, layers, tail, shared, prepared, recursive, fog, target, layerFog)
        if (noFog && tail != null) {
            closeWithImage(view, job, plan, tail, target, picture, maskFor(layers.size))
        }
        return true
    } finally {
        GL11.glDisable(GL11.GL_STENCIL_TEST)
        front.restore()
        back.restore()
        GL11.glClearStencil(0)
        if (!shared) ctx.terrain.setPass(null, null, recursive)
        RenderSystem.setShaderFogStart(fog.start)
        RenderSystem.setShaderFogEnd(fog.end)
        RenderSystem.setShaderColor(1f, 1f, 1f, 1f)
        RenderSystem.depthFunc(GL11.GL_LEQUAL)
        RenderSystem.depthMask(true)
        RenderSystem.colorMask(true, true, true, true)
        RenderSystem.enableCull()
        applyViewState(view.view, view.projection)
    }
}

private fun pixels(poly: List<Vector3f>, target: RenderTarget): Float = max(
    (poly.maxOf { it.x } - poly.minOf { it.x }) * target.width, (poly.maxOf { it.y } - poly.minOf { it.y }) * target.height
) * 0.5f

private fun PortalRenderer.detailed(job: Job, opening: List<Vector3f>, target: RenderTarget): Boolean =
    job.a?.noFog == true && pixels(opening, target) >= detailPixels

private const val PICTURE_SCALE = 4f
private const val PICTURE_MIN_PIXELS = 64f

private const val PICTURE_MIN_WALL_PIXELS = 8f
private const val PICTURE_MIN_SIDE_PIXELS = 3f

private fun PortalRenderer.withPicture(ctx: Ctx, view: View, job: Job, plan: RepeatPlan): RepeatPlan {
    if (job.a?.noFog != true || plan.tail == null) return plan
    (val eye, val rotation, val projection, val opening) = plan.layers.last()
    val room = pictureRoom(ctx, view.target, job, eye, rotation, projection, opening) ?: return plan
    return RepeatPlan(plan.layers, plan.tail, room)
}

private fun PortalRenderer.pictureRoom(
    ctx: Ctx, screen: RenderTarget, job: Job, eye: Vec3, rotation: Matrix4f, projection: Matrix4f, opening: List<Vector3f>,
): RepeatLayer? {
    val entrance = PortalEndImage.quad(job.planeA.corners.map(job.transform::point), eye, rotation, projection)
    val box = PortalEndImage.box(entrance) ?: return null
    val w = screen.width
    val h = screen.height

    val screenPixels = max(1f, max((box[2] - box[0]) * w, (box[3] - box[1]) * h) * 0.5f)
    val next = PortalEndImage.quad(job.planeA.corners, eye, rotation, projection)
    val wallPixels = PortalEndImage.wallShare(entrance, next, w, h) * min((box[2] - box[0]) * w, (box[3] - box[1]) * h) * 0.5f
    val sidePixels = PortalEndImage.thinnestWall(entrance, next, w, h)
    val forWalls = if (wallPixels > 0f) PICTURE_MIN_WALL_PIXELS / wallPixels else 0f
    val forSides = if (sidePixels > 0f) PICTURE_MIN_SIDE_PIXELS / sidePixels else 0f
    val scale = maxOf(PICTURE_SCALE, PICTURE_MIN_PIXELS / screenPixels, max(forWalls, forSides))
    val sx = min(scale, 1.96f / max(1e-4f, box[2] - box[0]))
    val sy = min(scale, 1.96f / max(1e-4f, box[3] - box[1]))
    val window = Matrix4f().m00(sx).m11(sy).m30(-(box[0] + box[2]) * 0.5f * sx).m31(-(box[1] + box[3]) * 0.5f * sy)
    val halfX = (ceil((box[2] - box[0]) * sx * 0.25f * w).toInt() + 2).coerceAtMost(w / 2)
    val halfY = (ceil((box[3] - box[1]) * sy * 0.25f * h).toInt() + 2).coerceAtMost(h / 2)

    val base = withFarScaled(ctx.baseProjection)
    val twist = geometryTwist(job)
    val frustum = if (twist != null) bentFrustum(ctx, twist, eye, rotation, base, box)
    else Frustum(rotation, Matrix4f(window).mul(base)).also { it.prepare(eye.x, eye.y, eye.z) }
    return RepeatLayer(eye, rotation, Matrix4f(window).mul(projection), opening,
        intArrayOf(w / 2 - halfX, h / 2 - halfY, halfX * 2, halfY * 2), frustum)
}

private val WHOLE_SCREEN = listOf(Vector3f(-1f, -1f, 0f), Vector3f(1f, -1f, 0f), Vector3f(1f, 1f, 0f), Vector3f(-1f, 1f, 0f))

private const val MAX_END_ROOMS = 8
private const val MAX_IRIS_END_ROOMS = 2
private var endRoomsFrame = -1
private var endRooms = 0

internal fun PortalRenderer.closeWithRoom(ctx: Ctx, view: View, job: Job, opening: List<Vector3f>): Boolean {
    val entry = job.a ?: return false
    if (!entry.noFog || entry.isInfinite || job.mirror || job.world != null || ctx.world != null ||
        view.foreign != 0 || debugStage < 4 || opening.size < 3 || !samePortal(entry, view.via?.a) ||
        stencilPassActive || ImmPtlCompat.isRenderingPortal()) return false
    if (endRoomsFrame != frame) {
        endRoomsFrame = frame
        endRooms = 0
    }
    if (endRooms >= if (irisMode) MAX_IRIS_END_ROOMS else MAX_END_ROOMS) return false
    val room = pictureRoom(ctx, view.target, job, view.pos, view.view, view.projection, opening) ?: return false
    val target = if (irisMode) null
    else PortalStencilTarget.repeatTarget(view.target.width, view.target.height) ?: return false
    endRooms++

    val recursive = PortalTerrain.RecursivePass(job.planeB, ctx.baseProjection, -1f, 1f, -1f, 1f)
    val front = StencilFaceState(false)
    val back = StencilFaceState(true)
    val fog = Fog.capture()
    val fogColor = view.fog?.color ?: fog.color
    val roomFog = layerFogs(ctx, view, job, RepeatPlan(listOf(room), opening))?.lastOrNull()
    var image: RenderTarget? = null

    ctx.mc.profiler.push("portal_end_room")
    stencilPassActive = true
    try {
        if (target == null) image = irisPicture(ctx, view, job, room, view.depth + 1, fog)
        else IrisCompat.withLevelPipeline(ctx.lr) {
            target.bindWrite(true)
            GL11.glEnable(GL11.GL_STENCIL_TEST)
            RenderSystem.enableDepthTest()
            if (drawPicture(ctx, view, job, room, view.depth, view.depth, opening, target, false, recursive, fog, fogColor,
                    roomFog)) {
                image = PortalEndImage.copyOf(target, room.rect, depth = true)
            }
        }
    } finally {
        stencilPassActive = false
        GL11.glDisable(GL11.GL_STENCIL_TEST)
        front.restore()
        back.restore()
        GL11.glClearStencil(0)
        ctx.terrain.setPass(null, null)
        RenderSystem.setShaderFogStart(fog.start)
        RenderSystem.setShaderFogEnd(fog.end)
        RenderSystem.setShaderColor(1f, 1f, 1f, 1f)
        RenderSystem.depthFunc(GL11.GL_LEQUAL)
        RenderSystem.depthMask(true)
        RenderSystem.colorMask(true, true, true, true)
        RenderSystem.enableCull()
        view.target.bindWrite(true)
        applyScissor(view.scissor)
        applyViewState(view.view, view.projection)
        ctx.mc.profiler.pop()
    }

    val picture = image ?: return false
    val corners = job.planeA.corners
    val next = PortalEndImage.quad(corners, room.eye, room.rotation, room.projection)
    val entrance = PortalEndImage.quad(corners.map(job.transform::point), room.eye, room.rotation, room.projection)
    return withImageState {
        PortalEndImage.draw(opening, PortalEndImage.quad(corners, view.pos, view.view, view.projection), entrance, next, picture,
            PortalEndImage.boundsOf(room.rect, picture), PortalMaskProjection.of(view, job), markedHoles = true,
            rays = PortalEndImage.rays(corners, job.transform, room.eye, room.rotation, room.projection))
    }
}

private fun PortalRenderer.closeWithImage(
    view: View, job: Job, plan: RepeatPlan, tail: List<Vector3f>, target: TextureTarget, copied: RenderTarget?,
    mask: PortalMaskProjection?,
) {
    val layers = plan.layers

    fun quad(index: Int): Matrix3d {
        if (index == 0) return PortalEndImage.quad(job.planeA.corners, view.pos, view.view, view.projection)
        (val eye, val rotation, val projection) = layers[index - 1]
        return PortalEndImage.quad(job.planeA.corners, eye, rotation, projection)
    }

    val room = plan.picture
    val image: RenderTarget
    val rect: IntArray
    val picture: Matrix3d
    val next: Matrix3d

    if (room != null && copied != null) {
        image = copied
        rect = room.rect
        next = PortalEndImage.quad(job.planeA.corners, room.eye, room.rotation, room.projection)
        picture = PortalEndImage.quad(job.planeA.corners.map(job.transform::point), room.eye, room.rotation, room.projection)
    } else {
        val first = (layers.size * endImageDepth).roundToInt().coerceIn(0, layers.size - 1)
        val source = (first until layers.size).firstOrNull { PortalEndImage.onScreen(quad(it)) } ?: (layers.size - 1)
        rect = layers[source].rect
        image = PortalEndImage.copyOf(target, rect)
        picture = quad(source)
        next = quad(layers.size)
    }

    target.bindWrite(true)
    applyScissor(layers.last().rect)
    GL11.glEnable(GL11.GL_STENCIL_TEST)
    stencil(GL11.GL_EQUAL, layers.size + 1, write = false)
    RenderSystem.enableDepthTest()
    RenderSystem.depthFunc(GL11.GL_ALWAYS)
    RenderSystem.depthMask(false)
    RenderSystem.colorMask(true, true, true, true)
    RenderSystem.disableBlend()
    RenderSystem.disableCull()
    PortalEndImage.draw(tail, quad(layers.size), picture, next, image, PortalEndImage.boundsOf(rect, image), mask,
        markedHoles = copied != null, rays = if (room == null || copied == null) null
        else PortalEndImage.rays(job.planeA.corners, job.transform, room.eye, room.rotation, room.projection))
}

private fun PortalRenderer.drawPicture(
    ctx: Ctx, view: View, job: Job, room: RepeatLayer, depth: Int, index: Int, tail: List<Vector3f>?, target: TextureTarget,
    shared: Boolean, recursive: PortalTerrain.RecursivePass, fog: Fog, fogColor: FloatArray, roomFog: FloatArray?,
): Boolean {
    if (tail == null) return false
    val p = room.eye
    val rotation = room.rotation
    val projection = room.projection

    val twist = geometryTwist(job)
    val twistBounds = boundsFor(ctx, twist)

    applyScissor(room.rect)
    clearLayers(fogColor)
    stencil(GL11.GL_EQUAL, 0, write = false)
    RenderSystem.disableCull()
    RenderSystem.disableBlend()
    RenderSystem.depthFunc(GL11.GL_ALWAYS)
    repeatPolygon(WHOLE_SCREEN, true, null, fogColor)
    RenderSystem.enableCull()
    applyViewState(rotation, projection)
    applyLayerFog(view, roomFog)

    if (!shared) {
        PortalTerrain.reach = PortalTerrain.reachOf(view.depth + 1, vanillaExitDistance(ctx, job, p))
        ctx.terrain.setPass(layerKey(view, job, index), rotation, recursive)
        val prepared = ctx.terrain.prepare(ctx.lr, ctx.level, p, room.frustum, twistBounds)
        if (!ctx.terrain.beginFace(ctx.lr, ctx.level, p, room.frustum, prepared, job.planeB, twistBounds)) return false
    }
    try {
        withCameraAt(ctx.camera, p, rotation) {
            val details = detailed(job, tail, view.target)
            drawLayerOpaque(ctx, job, room, depth, index, target, details, twist)
            if (repeatedTranslucent) interpolated(ctx, twist, p) {
                ctx.acc.`bp$RenderSectionLayer`(RenderType.translucent(), p.x, p.y, p.z, rotation, projection)
                ctx.acc.`bp$RenderSectionLayer`(RenderType.tripwire(), p.x, p.y, p.z, rotation, projection)
            }
            if (details) drawLayerParticles(ctx, job, room, target)
        }
    } finally {
        if (!shared) ctx.terrain.endFace(ctx.lr)
    }

    return markHoles(view, job, room, target, fog)
}

private fun PortalRenderer.markHoles(view: View, job: Job, room: RepeatLayer, target: TextureTarget, fog: Fog): Boolean {
    target.bindWrite(false)
    applyScissor(room.rect)
    RenderSystem.colorMask(false, false, false, true)
    GL11.glClearColor(0f, 0f, 0f, 1f)
    GL11.glClear(GL11.GL_COLOR_BUFFER_BIT)
    val next = projectQuad(openCorners(job.a, job.planeA, room.eye), room.eye, room.rotation, room.projection, true)
    if (next != null) {
        RenderSystem.disableCull()
        RenderSystem.disableBlend()
        RenderSystem.enableDepthTest()
        RenderSystem.depthMask(false)
        RenderSystem.depthFunc(GL11.GL_LEQUAL)

        repeatPolygon(WHOLE_SCREEN, true, null, fog.color, alpha = 0.75f)
        repeatPolygon(wallDepthPoly(next, wallDepthCorrection(job.planeA, room.eye, Matrix4f(room.projection).mul(room.rotation),
            target.width, target.height, wallBacking(job, view.pos))), false, null, fog.color, alpha = 0f)
    }
    RenderSystem.colorMask(true, true, true, true)
    RenderSystem.depthMask(true)
    return next != null
}

private fun PortalRenderer.irisPicture(ctx: Ctx, view: View, job: Job, room: RepeatLayer, depth: Int, fog: Fog): RenderTarget? {
    GL11.glDisable(GL11.GL_STENCIL_TEST)

    RenderSystem.colorMask(true, true, true, true)
    RenderSystem.depthMask(true)

    val out = targetFor(view.depth + 1, view.target, 1f)

    withCameraAt(ctx.camera, room.eye, room.rotation) {
        withBentIrisCulling(ctx, geometryTwist(job) != null) {
            irisDestinationBody(ctx.withBaseProjection(room.projection), out, room.eye, room.rotation, job, depth,
                stencilCopy = true, portalRect = room.rect)
        }
    }

    if (out.width != view.target.width || out.height != view.target.height) return null
    if (!IrisPortalFrames.hasDepth || !markHoles(view, job, room, out, fog)) return null

    return PortalEndImage.copyOf(out, room.rect, depth = true)
}

private fun PortalRenderer.drawLayerParticles(ctx: Ctx, job: Job, layer: RepeatLayer, target: TextureTarget) {
    ctx.mc.profiler.push("repeated_particles")
    target.bindWrite(false)
    applyScissor(layer.rect)
    applyViewState(layer.rotation, layer.projection)
    SelfParticles.hiding = job.a?.noSelfRender == true && ctx.camera.entity.level() === ctx.level

    try {
        PlatformRendering.renderParticles(ctx.mc.particleEngine, ctx.mc.gameRenderer.lightTexture(), ctx.camera,
            ctx.deltaTracker.gameTimeDeltaTicks, layer.frustum
        ) { true }
    } finally {
        SelfParticles.hiding = false
        target.bindWrite(false)
        applyScissor(layer.rect)
        RenderSystem.depthMask(true)
        RenderSystem.disableBlend()
        ctx.mc.profiler.pop()
    }
}

private inline fun interpolated(ctx: Ctx, twist: PortalGeometryInterpolation.Twist?, eye: Vec3, draw: () -> Unit) {
    if (twist == null) return draw()
    PortalGeometryInterpolation.begin(twist, eye, ctx.level)
    try {
        draw()
    } finally {
        PortalGeometryInterpolation.end()
    }
}

private fun PortalRenderer.drawLayerOpaque(
    ctx: Ctx, job: Job, layer: RepeatLayer, depth: Int, index: Int, target: TextureTarget,
    details: Boolean = detailed(job, layer.opening, target), twist: PortalGeometryInterpolation.Twist? = null,
) {
    val p = layer.eye
    val rotation = layer.rotation
    val projection = layer.projection

    interpolated(ctx, twist, p) {
        ctx.acc.`bp$RenderSectionLayer`(RenderType.solid(), p.x, p.y, p.z, rotation, projection)
        ctx.acc.`bp$RenderSectionLayer`(RenderType.cutoutMipped(), p.x, p.y, p.z, rotation, projection)
        ctx.acc.`bp$RenderSectionLayer`(RenderType.cutout(), p.x, p.y, p.z, rotation, projection)

        for (custom in BlockRenderLayers.layers.values) {
            ctx.acc.`bp$RenderSectionLayer`(custom, p.x, p.y, p.z, rotation, projection)
        }
    }

    val bufs = ctx.mc.renderBuffers().bufferSource()
    try {
        if (repeatedClipCaps && !job.mirror && capsEnabled(job.a, job.b)) {
            ctx.mc.profiler.push("repeated_caps")
            try {
                resetLayerDrawState(ctx, layer, target)
                drawClipCaps(job, p, rotation, projection, bufs)
            } finally {
                ctx.mc.profiler.pop()
            }
        }

        if ((index >= repeatedObjectLayers && !details) || debugStage < 4) return
        val region = if (depth <= objectsMaxDepth) null else tunnelRegion(job)
        if (depth > objectsMaxDepth && !(deepTunnelObjects && region != null)) return
        ctx.mc.profiler.push("repeated_objects")
        try {
            resetLayerDrawState(ctx, layer, target)
            renderObjects(
                ctx, p, job.transform, layer.frustum, job.planeA, region,
                hideSelf = job.a?.noSelfRender == true,
                depth = depth, exit = job.planeB, view = rotation,
            )
        } finally {
            ctx.mc.profiler.pop()
        }
    } finally {
        bufs.endBatch()
        resetLayerDrawState(ctx, layer, target)
    }
}

private fun PortalRenderer.resetLayerDrawState(ctx: Ctx, layer: RepeatLayer, target: TextureTarget) {
    target.bindWrite(false)

    applyScissor(layer.rect)

    applyViewState(layer.rotation, layer.projection)

    RenderSystem.disableBlend()
    RenderSystem.defaultBlendFunc()
    RenderSystem.enableCull()
    RenderSystem.depthMask(true)
    RenderSystem.colorMask(true, true, true, true)
    RenderSystem.disablePolygonOffset()
    RenderSystem.setShaderColor(1f, 1f, 1f, 1f)

    if (ctx.level.effects().constantAmbientLight()) Lighting.setupNetherLevel() else Lighting.setupLevel()

    val active = GlStateManager._getActiveTexture()

    for (unit in 0..2) {
        GL33.glBindSampler(unit, 0)
        GlStateManager._activeTexture(GL13.GL_TEXTURE0 + unit)
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0)
        GlStateManager._bindTexture(0)
    }

    GlStateManager._activeTexture(active)
    ctx.mc.gameRenderer.lightTexture().turnOnLightLayer()
}

private fun PortalRenderer.drawLayersTranslucent(
    ctx: Ctx, view: View, job: Job, layers: List<RepeatLayer>, tail: List<Vector3f>?, shared: Boolean,
    prepared: Array<Any?>, recursive: PortalTerrain.RecursivePass, fog: Fog, target: TextureTarget,
    layerFog: Array<FloatArray?>?,
) {
    val twist = geometryTwist(job)
    val twistBounds = boundsFor(ctx, twist)
    ctx.mc.profiler.push("repeated_translucent_particles")

    try {
        for (index in layers.indices.reversed()) {

            (val p = eye, val rotation, val projection, val rect, val frustum) = layers[index]
            val particles = index < repeatedParticleLayers || detailed(job, layers[index].opening, target)

            if (!repeatedTranslucent && !particles) continue
            val next = if (index + 1 < layers.size) layers[index + 1].opening else tail

            applyScissor(rect)

            if (next != null) {
                RenderSystem.disableCull()
                RenderSystem.disableBlend()
                RenderSystem.colorMask(false, false, false, false)
                RenderSystem.depthMask(true)
                RenderSystem.depthFunc(GL11.GL_ALWAYS)

                stencil(GL11.GL_LESS, index + 1, write = false)

                repeatPolygon(next, false, null, fog.color)

                RenderSystem.colorMask(true, true, true, true)
            }

            stencil(GL11.GL_LEQUAL, index + 1, write = false)

            RenderSystem.enableCull()
            applyViewState(rotation, projection)
            applyLayerFog(view, layerFog?.get(index))

            val terrain = repeatedTranslucent && (shared || run {
                ctx.terrain.setPass(layerKey(view, job, index), rotation, recursive)
                ctx.terrain.beginFace(ctx.lr, ctx.level, p, frustum, prepared[index], job.planeB, twistBounds)
            })

            try {
                withCameraAt(ctx.camera, p, rotation) {
                    if (terrain) interpolated(ctx, twist, p) {
                        ctx.acc.`bp$RenderSectionLayer`(RenderType.translucent(), p.x, p.y, p.z, rotation, projection)
                        ctx.acc.`bp$RenderSectionLayer`(RenderType.tripwire(), p.x, p.y, p.z, rotation, projection)
                    }

                    if (particles) drawLayerParticles(ctx, job, layers[index], target)
                }
            } finally {
                if (terrain && !shared) ctx.terrain.endFace(ctx.lr)
            }
        }
    } finally {
        ctx.mc.profiler.pop()
    }
}