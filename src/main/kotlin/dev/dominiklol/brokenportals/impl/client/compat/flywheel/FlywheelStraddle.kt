package dev.dominiklol.brokenportals.impl.client.compat.flywheel

import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.logging.LogUtils
import dev.dominiklol.brokenportals.impl.client.compat.sable.SubLevelStraddleClient
import dev.engine_room.flywheel.api.backend.RenderContext
import dev.engine_room.flywheel.api.visual.*
import dev.engine_room.flywheel.api.visualization.VisualEmbedding
import dev.engine_room.flywheel.api.visualization.VisualizationManager
import dev.engine_room.flywheel.api.visualization.VisualizerRegistry
import dev.engine_room.flywheel.backend.engine.embed.EmbeddedEnvironment
import dev.engine_room.flywheel.impl.task.SerialTaskExecutor
import dev.engine_room.flywheel.impl.visual.TickableVisualContextImpl
import dev.engine_room.flywheel.impl.visualization.VisualManagerImpl
import dev.engine_room.flywheel.lib.visual.SimpleDynamicVisual
import dev.engine_room.flywheel.lib.visual.SimpleTickableVisual
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer
import dev.ryanhcode.sable.companion.math.Pose3d
import dev.ryanhcode.sable.companion.math.Pose3dc
import dev.ryanhcode.sable.neoforge.mixinterface.compatibility.flywheel.BlockEntityStorageExtension
import dev.ryanhcode.sable.neoforge.mixinterface.compatibility.flywheel.EmbeddedEnvironmentExtension
import dev.ryanhcode.sable.sublevel.ClientSubLevel
import net.minecraft.client.Camera
import net.minecraft.core.Vec3i
import net.minecraft.world.level.block.entity.BlockEntity
import net.minecraft.world.level.block.entity.BlockEntityType
import org.joml.*
import org.lwjgl.opengl.*
import org.lwjgl.system.MemoryUtil
import java.util.*

@Suppress("NonExtendableApiUsage")
object FlywheelStraddle {
    private val LOG = LogUtils.getLogger()

    const val SSBO_BINDING = 8

    @JvmField
    var enabled = true

    @Volatile
    @JvmField
    var vertexPatched = false

    @Volatile
    @JvmField
    var fullscreenPatched = false

    private val clipReady: Boolean get() = enabled && vertexPatched && fullscreenPatched

    private val planes = IdentityHashMap<EmbeddedEnvironment, Vector4f>()

    @JvmStatic
    fun planeOf(environment: EmbeddedEnvironment): Vector4f? = if (planes.isEmpty()) null else planes[environment]

    private var buffer = 0
    private var clipOn = false

    @JvmStatic
    fun beforeDraw() {
        if (!vertexPatched) return
        uploadPlanes()
        if (!clipReady || planes.isEmpty()) return
        GL11.glEnable(GL30.GL_CLIP_DISTANCE1)
        clipOn = true
    }

    @JvmStatic
    fun afterDraw() {
        if (!clipOn) return
        GL11.glDisable(GL30.GL_CLIP_DISTANCE1)
        clipOn = false
    }

    private fun uploadPlanes() {
        if (!GL.getCapabilities().OpenGL43) return
        var max = 0
        if (enabled) for (e in planes.keys) max = maxOf(max, e.matrixIndex)
        val data = MemoryUtil.memCallocFloat((max + 1) * 4)
        try {
            if (enabled) for ((e, p) in planes) {
                val i = e.matrixIndex * 4
                data.put(i, p.x).put(i + 1, p.y).put(i + 2, p.z).put(i + 3, p.w)
            }
            if (buffer == 0) buffer = GL15.glGenBuffers()
            GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, buffer)
            GL15.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, data, GL15.GL_STREAM_DRAW)
            GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, 0)
            GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, SSBO_BINDING, buffer)
        } finally {
            MemoryUtil.memFree(data)
        }
    }

    private class Copy(val be: BlockEntity, val visual: BlockEntityVisual<*>)

    private class ImageSet(val embedding: VisualEmbedding, val copies: MutableList<Copy>)

    @JvmRecord
    private data class Key(val sub: UUID, val portal: Long)

    private val images = HashMap<Key, ImageSet>()
    private var manager: VisualizationManager? = null

    private val noSections = SectionTrackedVisual.SectionCollector { }

    private object Everything : DistanceUpdateLimiter {
        override fun shouldUpdate(distanceSquared: Double) = true
    }

    private val everywhere = FrustumIntersection(Matrix4f().scaling(1.0e-7f))

    private class FrameCtx(val cam: Camera, val pt: Float) : DynamicVisual.Context {
        override fun camera() = cam
        override fun frustum() = everywhere
        override fun partialTick() = pt
        override fun limiter(): DistanceUpdateLimiter = Everything
    }

    @JvmStatic
    fun preFrame(manager: VisualizationManager, ctx: RenderContext) {
        if (manager !== this.manager) {
            forgetAll()
            this.manager = manager
        }
        planes.clear()
        if (!enabled || SubLevelStraddleClient.isEmpty()) {
            if (images.isNotEmpty()) dropAll()
            return
        }
        val level = ctx.level()
        val container = SubLevelContainer.getContainer(level) ?: return dropAll()
        val storage = ((manager.blockEntities() as? VisualManagerImpl<*, *>)?.storage as? BlockEntityStorageExtension) ?: return
        val origin = manager.renderOrigin()

        val live = HashSet<Key>()
        for (sub in container.allSubLevels) {
            if (sub !is ClientSubLevel || sub.isRemoved) continue
            val views = SubLevelStraddleClient.viewsOf(sub) ?: continue
            if (views.isEmpty()) continue
            val info = storage.`sable$getEmbeddingInfo`(sub) ?: continue
            val real = info.embedding()
            val pose = sub.renderPose()
            val r = embeddingMatrix(pose, origin, real.renderOrigin())

            (real as? EmbeddedEnvironment)?.let { planes[it] = plane(views[0].real, origin) }

            for (view in views) {
                val key = Key(sub.uniqueId, view.portal)
                live += key
                val set = images.getOrPut(key) { create(real, info.blockEntities(), ctx.partialTick()) }

                val imagePose = Pose3d(pose)
                view.q.transform(imagePose.position()).add(view.t)
                imagePose.orientation().premul(view.q)
                val i = embeddingMatrix(imagePose, origin, real.renderOrigin())
                val child = Matrix4f(r).invertAffine().mul(i)
                set.embedding.transforms(child, child.normal(Matrix3f()))

                (set.embedding as? EmbeddedEnvironmentExtension)?.`sable$setLightingInfo`(
                    sceneMatrix(sub, real.renderOrigin()), container.getLightingSceneId(sub), sub.latestSkyLightScale / 15.0f,
                )
                (set.embedding as? EmbeddedEnvironment)?.let { planes[it] = plane(view.image, origin) }

                set.copies.removeIf { c ->
                    if (!c.be.isRemoved) false else { c.visual.delete(); true }
                }
                val fc = FrameCtx(ctx.camera(), ctx.partialTick())
                for (c in set.copies) frame(c.visual, fc)
            }
        }

        val it = images.entries.iterator()
        while (it.hasNext()) {
            val (key, set) = it.next()
            if (key !in live) {
                delete(set)
                it.remove()
            }
        }
    }

    @JvmStatic
    fun tick() {
        if (images.isEmpty()) return
        for (set in images.values) for (c in set.copies) {
            val v = c.visual
            try {
                when (v) {
                    is SimpleTickableVisual -> v.tick(TickableVisualContextImpl.INSTANCE)
                    is TickableVisual -> v.planTick().execute(SerialTaskExecutor.INSTANCE, TickableVisualContextImpl.INSTANCE)
                }
            } catch (e: Throwable) {
                LOG.debug("[portal] flywheel copy tick failed", e)
            }
        }
    }

    @JvmStatic
    fun forgetAll() {
        for (set in images.values) set.embedding.delete()
        images.clear()
        planes.clear()
    }

    private fun dropAll() {
        for (set in images.values) delete(set)
        images.clear()
    }

    private fun create(real: VisualEmbedding, blockEntities: List<BlockEntity>, pt: Float): ImageSet {
        val embedding = real.createEmbedding(real.renderOrigin())
        val copies = ArrayList<Copy>()
        for (be in blockEntities) {
            if (be.isRemoved) continue
            @Suppress("UNCHECKED_CAST")
            val visualizer = VisualizerRegistry.getVisualizer(be.type as BlockEntityType<BlockEntity>)
                ?: continue
            try {
                val visual = visualizer.createVisual(embedding, be, pt)
                if (visual is SectionTrackedVisual) visual.setSectionCollector(noSections)
                if (visual is LightUpdatedVisual) visual.updateLight(pt)
                copies += Copy(be, visual)
            } catch (e: Throwable) {
                LOG.debug("[portal] flywheel copy of {} failed", be.blockPos, e)
            }
        }
        return ImageSet(embedding, copies)
    }

    private fun frame(v: BlockEntityVisual<*>, ctx: DynamicVisual.Context) {
        try {
            when (v) {
                is SimpleDynamicVisual -> v.beginFrame(ctx)
                is DynamicVisual -> v.planFrame().execute(SerialTaskExecutor.INSTANCE, ctx)
            }
        } catch (e: Throwable) {
            LOG.debug("[portal] flywheel copy frame failed", e)
        }
    }

    private fun delete(set: ImageSet) {
        for (c in set.copies) {
            try {
                c.visual.delete()
            } catch (e: Throwable) {
                LOG.debug("[portal] flywheel copy delete failed", e)
            }
        }
        set.embedding.delete()
    }

    private fun embeddingMatrix(pose: Pose3dc, parentOrigin: Vec3i, localOrigin: Vec3i): Matrix4f {
        val p = pose.position()
        val rp = pose.rotationPoint()
        return Matrix4f()
            .setTranslation((p.x() - parentOrigin.x).toFloat(), (p.y() - parentOrigin.y).toFloat(), (p.z() - parentOrigin.z).toFloat())
            .rotate(Quaternionf().set(pose.orientation()))
            .translate(-(rp.x() - localOrigin.x).toFloat(), -(rp.y() - localOrigin.y).toFloat(), -(rp.z() - localOrigin.z).toFloat())
    }

    private fun sceneMatrix(sub: ClientSubLevel, localOrigin: Vec3i): Matrix4f {
        val c = sub.plot.centerChunk
        return Matrix4f().translation(
            (localOrigin.x - c.minBlockX).toFloat(), localOrigin.y.toFloat(), (localOrigin.z - c.minBlockZ).toFloat(),
        )
    }

    private fun plane(clip: SubLevelStraddleClient.Clip, origin: Vec3i): Vector4f {
        val n = clip.n
        val w = n.x * (origin.x - clip.p.x) + n.y * (origin.y - clip.p.y) + n.z * (origin.z - clip.p.z)
        return Vector4f(n.x.toFloat(), n.y.toFloat(), n.z.toFloat(), w.toFloat())
    }

    @JvmStatic
    fun ssboUsable(): Boolean {
        if (!RenderSystem.isOnRenderThread()) return true
        val caps = GL.getCapabilities()
        if (!caps.OpenGL43) return false
        return GL11.glGetInteger(GL43.GL_MAX_SHADER_STORAGE_BUFFER_BINDINGS) > SSBO_BINDING &&
            GL11.glGetInteger(GL43.GL_MAX_VERTEX_SHADER_STORAGE_BLOCKS) >= 8
    }
}
