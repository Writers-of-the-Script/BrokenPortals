/*
 * Portions derived from IPSable (ipl.sable.atlas.IplFusedStep),
 * Copyright the IPSable authors, licensed under the Apache License 2.0. Modified for BrokenPortals.
 */
package dev.dominiklol.brokenportals.impl.compat.sable.physics

import dev.ryanhcode.sable.api.physics.PhysicsPipeline
import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer
import dev.ryanhcode.sable.platform.SableEventPublishPlatform
import dev.ryanhcode.sable.sublevel.system.SubLevelPhysicsSystem
import net.minecraft.CrashReport
import net.minecraft.ReportedException
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import dev.dominiklol.brokenportals.impl.compat.sable.natives.PortalRapierNatives
import dev.dominiklol.brokenportals.impl.mixin.compat.sable.phys.RapierPipelineAccess
import dev.dominiklol.brokenportals.impl.mixin.compat.sable.phys.SubLevelPhysicsSystemAccess
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import java.util.*
import java.util.concurrent.CopyOnWriteArrayList
import java.util.function.Consumer

@Suppress("UnstableApiUsage")
object PortalFusedStep {
    private val LOG: Logger = LoggerFactory.getLogger("TBS/SableFusedStep")
    private const val RAPIER_PIPELINE = "dev.ryanhcode.sable.physics.impl.rapier.RapierPhysicsPipeline"

    private var driving = false
    private var stepArmed = false
    private var lastFusedTick = Long.MIN_VALUE
    private var loggedPause = false
    private var loggedSubsteps = false

    private val systemTickSeen: MutableMap<SubLevelPhysicsSystem, Long> = WeakHashMap()
    private val lastPoseRecorded: MutableMap<SubLevelPhysicsSystem, Long> = WeakHashMap()
    private val postStep: MutableList<Consumer<MinecraftServer>> = CopyOnWriteArrayList()
    private val systemsByChart: MutableMap<Int, SubLevelPhysicsSystem> = HashMap()

    fun addPostStepListener(listener: Consumer<MinecraftServer>) {
        postStep.add(listener)
    }

    fun active() = PortalRapierNatives.isAvailable

    fun sceneHandle(level: ServerLevel?): Long {
        val sys = SubLevelPhysicsSystem.get(level)
        return if (sys == null) 0 else sceneHandle(sys.pipeline)
    }

    fun sceneHandle(pipeline: PhysicsPipeline?): Long {
        if (pipeline !is RapierPipelineAccess) return 0

        return try {
            pipeline.`bp$sceneHandle`()
        } catch (_: NullPointerException) {
            0
        }
    }

    @JvmStatic
    fun onSystemTick(system: SubLevelPhysicsSystem) {
        if (!active()) return

        systemTickSeen[system] = system.level.server.tickCount.toLong()
    }

    @JvmStatic
    fun onTickPipelinePhysics(system: SubLevelPhysicsSystem): Boolean {
        if (!active()) return false

        val server = system.level.server
        val tick = server.tickCount.toLong()

        if (tick != lastFusedTick) {
            lastFusedTick = tick

            try {
                drive(server, tick)
            } finally {
                SubLevelPhysicsSystem.currentlySteppingSystem = system
            }
        }

        return true
    }

    @JvmStatic
    fun lastPoseAlreadyRecorded(system: SubLevelPhysicsSystem): Boolean {
        if (!active()) return false

        val t = lastPoseRecorded[system]

        return t != null && t == system.level.server.tickCount.toLong()
    }

    @JvmStatic
    fun systemForCallback(): SubLevelPhysicsSystem? {
        if (!driving || !SubLevelPhysicsSystem.IN_PHYSICS_STEP || systemsByChart.isEmpty()) return null

        val chart = PortalRapierNatives.callbackChart()

        if (chart < 0) return null

        return systemsByChart[chart]
    }

    @JvmStatic
    fun mayStepWorld(): Boolean {
        return !driving || stepArmed
    }

    private fun drive(server: MinecraftServer, tick: Long) {
        val entries: MutableList<Entry> = ArrayList<Entry>()
        var anyPaused = false

        for (level in server.allLevels) {
            val container = SubLevelContainer.getContainer(level) ?: continue
            val sys = SubLevelPhysicsSystem.get(level) ?: continue

            if (sys.paused) {
                anyPaused = true
                continue
            }

            entries.add(Entry(level, sys, container))
        }

        if (entries.isEmpty()) return

        if (anyPaused && !loggedPause) {
            loggedPause = true
            LOG.info("A dimension has Sable physics paused; with the shared physics world its bodies keep simulating (logged once)")
        }

        val substeps = entries.first().sys.config.substepsPerTick

        for (e in entries) {
            if (e.sys.config.substepsPerTick != substeps && !loggedSubsteps) {
                loggedSubsteps = true
                LOG.warn("substepsPerTick differs between dimensions; using {} for all (logged once)", substeps)
            }
        }

        val dt = 1.0 / 20.0 / substeps
        var lastRapier = -1

        for (i in entries.indices) {
            if (RAPIER_PIPELINE == entries[i].sys.pipeline.javaClass.getName()) lastRapier = i
        }

        val lastRapierIndex = lastRapier

        systemsByChart.clear()
        for (e in entries) {
            val handle = sceneHandle(e.sys.pipeline)

            if (handle == 0L) continue

            val chart = PortalRapierNatives.sceneChart(handle)

            if (chart >= 0) systemsByChart[chart] = e.sys
        }

        for ((_, sys, container) in entries) {
            val seen = systemTickSeen[sys]

            if (seen != null && seen == tick) continue

            for (sub in container!!.allSubLevels) {
                if (!sub.isRemoved) sub.updateLastPose()
            }

            lastPoseRecorded[sys] = tick
        }

        driving = true

        try {
            for (e in entries) guarded(e) { e.sys.pipeline.prePhysicsTicks() }

            for (s in 0..<substeps) {
                for (e in entries) {
                    (e.sys as SubLevelPhysicsSystemAccess).`bp$setCurrentSubstep`(s)

                    guarded(e) { preSubstep(e, dt) }
                }

                SubLevelPhysicsSystem.IN_PHYSICS_STEP = true

                try {
                    for (i in entries.indices) {
                        val e = entries[i]
                        val arm = i == lastRapierIndex

                        guarded(e) {
                            stepArmed = arm

                            try {
                                e.sys.pipeline.physicsTick(dt)
                            } finally {
                                stepArmed = false
                            }
                        }
                    }
                } finally {
                    SubLevelPhysicsSystem.IN_PHYSICS_STEP = false
                }

                for (e in entries) guarded(e) { postSubstep(e, dt) }
            }

            for (e in entries) {
                (e.sys as SubLevelPhysicsSystemAccess).`bp$setCurrentSubstep`(substeps)
                guarded(e) { e.sys.pipeline.postPhysicsTicks() }
            }
        } finally {
            driving = false
            stepArmed = false
        }

        for (listener in postStep) {
            try {
                listener.accept(server)
            } catch (ex: RuntimeException) {
                LOG.error("Post-step listener failed", ex)
            }
        }
    }

    private fun preSubstep(e: Entry, dt: Double) {
        val sys = e.sys
        val subs = e.container!!.allSubLevels

        for (sub in subs) if (!sub.isRemoved) sub.prePhysicsTickBegin()
        for (sub in subs) if (!sub.isRemoved) sub.updateMergedMassData(sys.partialPhysicsTick.toFloat())
        for (sub in subs) if (!sub.isRemoved) sub.prePhysicsTick(sys, sys.getPhysicsHandle(sub), dt)

        SableEventPublishPlatform.INSTANCE.prePhysicsTick(sys, dt)

        for (sub in subs) if (!sub.isRemoved) sub.applyQueuedForces(sys, sys.getPhysicsHandle(sub), dt)
    }

    private fun postSubstep(e: Entry, dt: Double) {
        val sys = e.sys
        val access: SubLevelPhysicsSystemAccess = sys as SubLevelPhysicsSystemAccess

        e.container!!.processSubLevelRemovals()
        access.`bp$updateAllPoses`(e.container)

        val wakeUps = access.`bp$queuedWakeUps`()

        for (obj in wakeUps) obj.wakeUp()

        wakeUps.clear()
        SableEventPublishPlatform.INSTANCE.postPhysicsTick(sys, dt)
    }

    private fun guarded(e: Entry, phase: Runnable) {
        SubLevelPhysicsSystem.currentlySteppingSystem = e.sys

        try {
            phase.run()
        } catch (ex: ReportedException) {
            throw ex
        } catch (ex: Exception) {
            val report = CrashReport.forThrowable(ex, "Sable ticking physics (TBS fused step)")
            val category = report.addCategory("Current physics state")

            category.setDetail("Dimension", e.level!!.dimension())

            throw ReportedException(report)
        }
    }

    @JvmRecord
    private data class Entry(
        val level: ServerLevel?, val sys: SubLevelPhysicsSystem, val container: ServerSubLevelContainer?
    )
}
