package dev.dominiklol.brokenportals.impl.client.compat.sodium

import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSection
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSectionManager
import net.caffeinemc.mods.sodium.client.render.chunk.TaskQueueType
import java.util.*
import kotlin.collections.iterator
import java.util.ArrayDeque as JArrayDeque

class SodiumPortalTasks {
    private val pending = EnumMap<TaskQueueType, JArrayDeque<RenderSection>>(TaskQueueType::class.java)
    private val queued = ReferenceOpenHashSet<RenderSection>()

    fun add(lists: Map<TaskQueueType, JArrayDeque<RenderSection>>): Int {
        for ((type, sections) in lists) {
            if (sections.isEmpty()) continue
            val target = pending.getOrPut(type) { JArrayDeque() }
            for (s in sections) {
                if (target.size >= MAX_PER_QUEUE) break
                if (queued.add(s)) target.add(s)
            }
        }
        return queued.size
    }

    fun drainInto(taskLists: MutableMap<TaskQueueType, JArrayDeque<RenderSection>>) {
        if (queued.isEmpty()) return
        for ((type, sections) in pending) {
            if (sections.isEmpty()) continue
            taskLists.getOrPut(type) { JArrayDeque() }.addAll(sections)
            sections.clear()
        }
        queued.clear()
    }

    companion object {
        private const val MAX_PER_QUEUE = 256

        fun of(rsm: RenderSectionManager): SodiumPortalTasks = (rsm as PortalTaskHolder).`bp$portalTasks`()
    }
}

