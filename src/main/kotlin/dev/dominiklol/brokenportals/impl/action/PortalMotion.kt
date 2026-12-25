package dev.dominiklol.brokenportals.impl.action

import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.Tag
import net.minecraft.world.phys.Vec3

class PortalMotion(
    val owner: Long,
    val continuous: Boolean,
    val roll: Double,
    val shift: Vec3,
    val start: Long,
    val duration: Int,
    val easeType: Int,
    val easeMode: Int,
    val loop: LoopStart? = null,
    val size: Vec3 = Vec3.ZERO,
) {
    data class LoopStart(val roll: Double, val shift: Vec3, val configKey: Int? = null, val size: Vec3 = Vec3.ZERO)

    internal val resizes = size != Vec3.ZERO || (loop?.size ?: Vec3.ZERO) != Vec3.ZERO

    internal var completed = false

    private var lastLoopCycle: Long? = null
    private val loopPeriod get() = duration.coerceAtLeast(2)

    internal fun loopTick(time: Long): Int = ((time - start).coerceAtLeast(0L) % loopPeriod).toInt()

    fun wrappedSinceLastSample(time: Double): Boolean {
        if (loop == null) return false
        val cycle = (elapsed(time) / loopPeriod).toLong()
        val previous = lastLoopCycle
        lastLoopCycle = cycle
        return previous != null && previous != cycle
    }

    fun progress(time: Double): Double = if (duration <= 0) 1.0 else ((time - start) / duration).coerceIn(0.0, 1.0)

    fun done(time: Double) = !continuous && progress(time) >= 1.0

    private fun elapsed(time: Double) = (time - start).coerceAtLeast(0.0)

    private fun amount(time: Double): Double = when {
        loop != null -> {
            val period = loopPeriod
            val phase = elapsed(time) % period / period
            PortalEasing.ease(easeType, easeMode, phase).coerceIn(0.0, 1.0)
        }
        continuous -> elapsed(time) / 20.0
        else -> PortalEasing.ease(easeType, easeMode, progress(time))
    }

    fun rollAt(time: Double): Double {
        val r = roll * amount(time)
        return when {
            loop != null -> loop.roll + r
            continuous -> r % 360.0
            else -> r
        }
    }

    fun shiftAt(time: Double): Vec3 {
        val movement = shift.scale(amount(time))
        return loop?.shift?.add(movement) ?: movement
    }

    fun sizeAt(time: Double): Vec3 {
        val change = size.scale(amount(time))
        return loop?.size?.add(change) ?: change
    }

    fun save(): CompoundTag = CompoundTag().apply {
        putLong("owner", owner)
        if (continuous) putBoolean("continuous", true)
        putDouble("roll", roll)
        putDouble("r", shift.x); putDouble("u", shift.y); putDouble("f", shift.z)
        putDouble("width", size.x)
        putDouble("height", size.y)
        putLong("start", start)
        putInt("duration", duration)
        putByte("ease", easeType.toByte())
        putByte("mode", easeMode.toByte())
        loop?.let { (val roll1 = roll, val shift1 = shift, val configKey, val size1 = size) ->
            put("loop", CompoundTag().apply {
                putDouble("roll", roll1)
                putDouble("r", shift1.x)
                putDouble("u", shift1.y)
                putDouble("f", shift1.z)
                putDouble("width", size1.x)
                putDouble("height", size1.y)
                configKey?.let { key -> putInt("configKey", key) }
            })
        }
    }

    companion object {
        fun load(tag: CompoundTag) = PortalMotion(
            tag.getLong("owner"),
            tag.getBoolean("continuous"),
            tag.getDouble("roll"),
            Vec3(tag.getDouble("r"), tag.getDouble("u"), tag.getDouble("f")),
            tag.getLong("start"),
            tag.getInt("duration"),
            tag.getByte("ease").toInt(),
            tag.getByte("mode").toInt(),
            tag.getCompound("loop").takeIf { tag.contains("loop", Tag.TAG_COMPOUND.toInt()) }?.let { loop ->
                LoopStart(loop.getDouble("roll"), Vec3(loop.getDouble("r"), loop.getDouble("u"), loop.getDouble("f")),
                    if (loop.contains("configKey")) loop.getInt("configKey") else null,
                    Vec3(loop.getDouble("width"), loop.getDouble("height"), 0.0))
            },
            Vec3(tag.getDouble("width"), tag.getDouble("height"), 0.0),
        )
    }
}
