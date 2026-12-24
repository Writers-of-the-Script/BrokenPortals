package dev.dominiklol.brokenportals.impl.client.crossdim

import com.mojang.logging.LogUtils
import dev.dominiklol.brokenportals.api.PortalTransform
import dev.dominiklol.brokenportals.api.client.ClientPortalRegistry
import dev.dominiklol.brokenportals.impl.client.compat.sable.CrossDimShipRender
import dev.dominiklol.brokenportals.impl.client.far.FarSections
import dev.dominiklol.brokenportals.impl.client.renderer.PortalRenderer
import dev.dominiklol.brokenportals.impl.client.terrain.PortalTerrain
import dev.dominiklol.brokenportals.impl.crossdim.DimOpenPayload
import dev.dominiklol.brokenportals.impl.mixin.client.features.portal.*
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.renderer.LevelRenderer
import net.minecraft.client.renderer.RenderBuffers
import net.minecraft.core.registries.Registries
import net.minecraft.network.protocol.Packet
import net.minecraft.network.protocol.game.ClientGamePacketListener
import net.minecraft.resources.ResourceKey
import net.minecraft.world.level.Level
import net.minecraft.world.phys.Vec3

object ClientDimensions {
    private val LOGGER = LogUtils.getLogger()

    private const val SECTION_BUILDERS = 2

    class World internal constructor(
        val dim: ResourceKey<Level>,
        val level: ClientLevel,
        val renderer: LevelRenderer
    ) {
        internal var drivenFrame = Int.MIN_VALUE
        var closed = false
            internal set

        internal var particles: ParticleState? = null

        var focus: Vec3? = null
            internal set

        var back: PortalTransform? = null

        var isHome = false
            internal set
    }

    @JvmStatic
    var current: World? = null
        private set

    @JvmStatic
    fun allLevels(): List<ClientLevel> = listOfNotNull(home) + worlds.values.map { it.level }

    private val worlds = HashMap<ResourceKey<Level>, World>()

    private val buffers = HashMap<ResourceKey<Level>, RenderBuffers>()

    private val rendererPool = HashMap<ResourceKey<Level>, LevelRenderer>()

    @JvmField
    var logTimings = false

    private var packetNanos = 0L
    private var packetCount = 0

    private var home: ClientLevel? = null
    private var depth = 0

    private var original: LevelRenderer? = null

    private fun captureOriginal() {
        if (original == null) original = Minecraft.getInstance().levelRenderer
    }

    @JvmStatic
    fun get(dim: ResourceKey<Level>?): World? = if (dim == null) null else worlds[dim]

    private var homeView: World? = null

    @JvmStatic
    fun homeView(): World? {
        if (!isSwapped) {
            val mc = Minecraft.getInstance()
            val level = mc.level
            if (level == null) {
                homeView = null
                return null
            }
            val cur = homeView
            if (cur == null || cur.level !== level || cur.renderer !== mc.levelRenderer) {
                homeView = World(level.dimension(), level, mc.levelRenderer).also { it.isHome = true }
            }
        }
        return homeView
    }

    @JvmStatic
    fun worldFor(dim: ResourceKey<Level>): World? = worlds[dim] ?: homeView()?.takeIf { it.dim == dim }

    val all: Collection<World> get() = worlds.values

    @JvmStatic
    val isSwapped: Boolean get() = depth > 0

    private var otherDepth = 0

    @JvmStatic
    val inOtherDimension: Boolean get() = otherDepth > 0

    private var homeParticles: ParticleState? = null
    private var homeParticleLevel: ClientLevel? = null

    private fun checkHome() {
        val mc = Minecraft.getInstance()
        val main = mc.level
        if (isSwapped || main === home) return
        clear()
        home?.let { FarSections.forget(it); ClientPortalRegistry.forget(it) }
        home = main
        if (main == null) {
            restoreOriginalRenderer()
            clearPool()
        }
    }

    private fun clearPool() {
        for (r in rendererPool.values) {
            try {
                r.close()
            } catch (e: Exception) {
                LOGGER.warn("[portal] closing pooled renderer failed", e)
            }
        }
        rendererPool.clear()
    }

    private fun restoreOriginalRenderer() {
        val mc = Minecraft.getInstance()
        val orig = original ?: return
        val current = mc.levelRenderer
        if (current === orig) return
        try {
            current.setLevel(null)
            current.close()
        } catch (e: Exception) {
            LOGGER.warn("[portal] closing promoted renderer failed", e)
        }
        (mc as MinecraftLevelRendererAccessor).`bp$setLevelRenderer`(orig)
    }

    internal fun swapMain(target: World): World {
        check(!isSwapped) { "swapMain called inside within()/renderWithin(); it must run outside of them" }

        captureOriginal()
        val mc = Minecraft.getInstance()
        val oldLevel = mc.level ?: error("no main level")
        val oldRenderer = mc.levelRenderer

        worlds.remove(target.dim)
        val old = World(oldLevel.dimension(), oldLevel, oldRenderer)
        old.particles = ParticleState.capture(mc.particleEngine)
        old.focus = mc.gameRenderer.mainCamera.position
        worlds[old.dim] = old
        (target.particles ?: ParticleState.fresh(mc.particleEngine)).applyTo(mc.particleEngine, target.level)
        target.particles = null

        mc.level = target.level
        (mc as MinecraftLevelRendererAccessor).`bp$setLevelRenderer`(target.renderer)
        (mc.connection as ClientPacketListenerLevelAccessor?)?.`bp$setLevel`(target.level)
        target.renderer.resize(mc.window.width, mc.window.height)
        home = target.level

        mc.entityRenderDispatcher.setLevel(target.level)
        mc.blockEntityRenderDispatcher.level = target.level

        PortalRenderer.invalidatePairs()
        return old
    }

    fun open(p: DimOpenPayload) {
        checkHome()
        captureOriginal()
        val mc = Minecraft.getInstance()
        val main = mc.level ?: return
        val conn = mc.connection ?: return
        if (p.dim == main.dimension()) return

        val existing = worlds[p.dim]
        if (existing != null && !existing.closed && existing.level.dimensionTypeRegistration().`is`(p.type)) {
            existing.level.chunkSource.updateViewCenter(p.centerX, p.centerZ)
            LOGGER.debug("[portal] {} already open, reusing it", p.dim.location())
            return
        }

        val t0 = System.nanoTime()
        close(p.dim)
        val t1 = System.nanoTime()

        val type = conn.registryAccess().registryOrThrow(Registries.DIMENSION_TYPE).getHolder(p.type).orElse(null)
        if (type == null) {
            LOGGER.warn("[portal] unknown dimension type {} for {}", p.type.location(), p.dim.location())
            return
        }

        val acc = conn as ClientPacketListenerLevelAccessor
        val data = ClientLevel.ClientLevelData(main.levelData.difficulty, main.levelData.isHardcore, p.flat)
        val pooled = rendererPool.remove(p.dim)
        val renderer = pooled ?: run {
            val renderBuffers = buffers.getOrPut(p.dim) { RenderBuffers(SECTION_BUILDERS) }
            LevelRenderer(mc, mc.entityRenderDispatcher, mc.blockEntityRenderDispatcher, renderBuffers)
                .also { it.onResourceManagerReload(mc.resourceManager) }
        }
        val t2 = System.nanoTime()
        val level = ClientLevel(
            conn, data, p.dim, type,
            acc.`bp$getServerChunkRadius`(), acc.`bp$getServerSimulationDistance`(),
            { mc.profiler }, renderer, p.debug, p.hashedSeed
        )
        level.chunkSource.updateViewCenter(p.centerX, p.centerZ)
        level.gameTime = main.gameTime
        level.dayTime = main.dayTime
        val t3 = System.nanoTime()

        renderer.setLevel(level)
        mc.entityRenderDispatcher.setLevel(main)
        val t4 = System.nanoTime()

        worlds[p.dim] = World(p.dim, level, renderer).also {
            it.particles = ParticleState.fresh(mc.particleEngine)
            it.focus = Vec3((p.centerX shl 4) + 8.0, 64.0, (p.centerZ shl 4) + 8.0)
        }
        PortalRenderer.dimensionChanged(p.dim)
        if (logTimings) LOGGER.info(
            "[portal] opened {}: close old {} ms, renderer {} ms ({}), level {} ms, setLevel {} ms",
            p.dim.location(), ms(t1 - t0), ms(t2 - t1), if (pooled != null) "pooled" else "new", ms(t3 - t2), ms(t4 - t3)
        )
        LOGGER.debug("[portal] opened client copy of {}", p.dim.location())
    }

    fun close(dim: ResourceKey<Level>) {
        val w = worlds.remove(dim) ?: return
        w.closed = true
        ClientPortalRegistry.forget(w.level)
        val mc = Minecraft.getInstance()
        val t0 = System.nanoTime()
        try {
            FarSections.forget(w.level)
            w.renderer.setLevel(null)
            mc.entityRenderDispatcher.setLevel(mc.level)
            if (w.renderer !== original) rendererPool.put(dim, w.renderer)?.close()
            w.level.close()
        } catch (e: Exception) {
            LOGGER.warn("[portal] closing client copy of {} failed", dim.location(), e)
        }
        PortalRenderer.dimensionChanged(dim)
        if (logTimings) LOGGER.info("[portal] closed {} in {} ms", dim.location(), ms(System.nanoTime() - t0))
    }

    private fun ms(nanos: Long) = "%.2f".format(nanos / 1_000_000.0)

    fun clear() {
        for (dim in worlds.keys.toList()) close(dim)
    }

    private var reloading = false

    @JvmStatic
    fun onAllChanged(lr: LevelRenderer) {
        if (reloading || isSwapped) return
        val main = Minecraft.getInstance().levelRenderer
        if (lr !== main) return
        reloading = true
        try {
            clearPool()
            for (w in worlds.values) if (w.renderer !== lr) w.renderer.allChanged()
        } finally {
            reloading = false
        }
    }

    fun handle(dim: ResourceKey<Level>, packet: Packet<*>) {
        checkHome()
        val w = worlds[dim] ?: mainWorld(dim) ?: return
        val conn = Minecraft.getInstance().connection ?: return
        val t0 = if (logTimings) System.nanoTime() else 0L
        CrossDimShipRender.withSectionLevel(w.level) {
            within(w) {
                try {
                    @Suppress("UNCHECKED_CAST")
                    (packet as Packet<ClientGamePacketListener>).handle(conn)
                } catch (e: Exception) {
                    LOGGER.warn("[portal] failed to apply {} to {}", packet.javaClass.simpleName, dim.location(), e)
                }
            }
        }
        if (logTimings) {
            packetNanos += System.nanoTime() - t0
            packetCount++
        }
    }

    private fun mainWorld(dim: ResourceKey<Level>): World? {
        val mc = Minecraft.getInstance()
        val main = mc.level ?: return null
        if (main.dimension() != dim) return null
        return World(dim, main, mc.levelRenderer).also { it.isHome = true }
    }

    fun tick() {
        checkHome()
        if (logTimings && packetNanos > 2_000_000L) {
            LOGGER.info("[portal] other-dimension packets this tick: {} in {} ms", packetCount, ms(packetNanos))
        }
        packetNanos = 0L
        packetCount = 0
        val main = Minecraft.getInstance().level ?: return
        for (w in worlds.values.toList()) {
            within(w) {
                w.level.gameTime = main.gameTime
                w.level.dayTime = main.dayTime
                w.level.tickEntities()
                w.level.pollLightUpdates()
                w.level.chunkSource.lightEngine.runLightUpdates()
                Minecraft.getInstance().particleEngine.tick()
                if (!Minecraft.getInstance().isPaused) CrossDimShipRender.tickShips(w.level)
            }
        }
    }

    fun drive(w: World, frame: Int, vPos: Vec3, terrain: PortalTerrain) {
        if (w.drivenFrame == frame) return
        w.drivenFrame = frame
        w.focus = vPos
        terrain.driveSecondary(w.renderer, w.level, vPos)
    }

    inline fun <T> within(w: World, block: () -> T): T {
        val saved = enter(w)
        try {
            return block()
        } finally {
            exit(saved)
        }
    }

    inline fun <T> renderWithin(w: World, partialTick: Float, block: () -> T): T {
        val mc = Minecraft.getInstance()
        val saved = enter(w)
        val beLevel = mc.blockEntityRenderDispatcher.level
        try {
            if (!w.isHome) syncCullingFrustum(saved.renderer, w.renderer)
            mc.entityRenderDispatcher.setLevel(w.level)
            mc.blockEntityRenderDispatcher.level = w.level
            refreshLightmap(partialTick)
            return block()
        } finally {
            exit(saved)
            mc.entityRenderDispatcher.setLevel(mc.level)
            mc.blockEntityRenderDispatcher.level = beLevel
            refreshLightmap(partialTick)
        }
    }

    class Saved(
        val level: ClientLevel?,
        val renderer: LevelRenderer,
        val connLevel: ClientLevel?,
        val particles: ParticleState?,
        val particleLevel: ClientLevel?,
        val cameraPos: Vec3?,
        val current: World?,
        val countsOther: Boolean = particles != null,
    )

    @PublishedApi
    internal fun enter(w: World): Saved {
        val mc = Minecraft.getInstance()
        val conn = mc.connection as ClientPacketListenerLevelAccessor?
        val engine = mc.particleEngine
        val homeSwap = w.isHome && otherDepth > 0 && homeParticles != null
        val other = w.particles != null
        val swapParticles = other || homeSwap
        val camera = mc.gameRenderer.mainCamera
        val focus = w.focus
        val saved = Saved(
            mc.level, mc.levelRenderer, conn?.`bp$getLevel`(),
            if (swapParticles) ParticleState.capture(engine) else null,
            if (swapParticles) ParticleState.levelOf(engine) else null,
            if (other && focus != null) camera.position else null,
            current,
            countsOther = other,
        )
        mc.level = w.level
        (mc as MinecraftLevelRendererAccessor).`bp$setLevelRenderer`(w.renderer)
        conn?.`bp$setLevel`(w.level)
        if (homeSwap) {
            homeParticles!!.applyTo(engine, homeParticleLevel ?: w.level)
        } else if (other) {
            if (otherDepth == 0) {
                homeParticles = saved.particles
                homeParticleLevel = saved.particleLevel
            }
            w.particles!!.applyTo(engine, w.level)
            if (focus != null) (camera as CameraAccessor).`bp$SetPosition`(focus)
            otherDepth++
            current = w
        }
        depth++
        return saved
    }

    @PublishedApi
    internal fun exit(saved: Saved) {
        depth--
        if (saved.countsOther && --otherDepth == 0) {
            homeParticles = null
            homeParticleLevel = null
        }
        val mc = Minecraft.getInstance()
        mc.level = saved.level
        (mc as MinecraftLevelRendererAccessor).`bp$setLevelRenderer`(saved.renderer)
        (mc.connection as ClientPacketListenerLevelAccessor?)?.`bp$setLevel`(saved.connLevel)
        saved.particles?.applyTo(mc.particleEngine, saved.particleLevel)
        saved.cameraPos?.let { (mc.gameRenderer.mainCamera as CameraAccessor).`bp$SetPosition`(it) }
        current = saved.current
    }

    @PublishedApi
    internal fun syncCullingFrustum(from: LevelRenderer, to: LevelRenderer) {
        val main = (from as LevelRendererFrustumAccessor).`bp$getCullingFrustum`() ?: return
        (to as LevelRendererFrustumAccessor).`bp$setCullingFrustum`(main)
    }

    @PublishedApi
    internal fun refreshLightmap(partialTick: Float) {
        val lightTexture = Minecraft.getInstance().gameRenderer.lightTexture()
        (lightTexture as LightTextureAccessor).`bp$setUpdateLightTexture`(true)
        lightTexture.updateLightTexture(partialTick)
    }
}