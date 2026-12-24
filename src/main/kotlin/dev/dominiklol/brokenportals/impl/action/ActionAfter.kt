package dev.dominiklol.brokenportals.impl.action

import io.wispforest.endec.Endec
import io.wispforest.endec.StructEndec
import io.wispforest.endec.impl.StructEndecBuilder
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.ListTag
import net.minecraft.nbt.Tag

enum class RouteScope(val label: String) {
    PLAYER("Triggering player"), DEFAULT("Master default"), GLOBAL("Everyone")
}

enum class ChoiceMode(val label: String) {
    NEXT("Next"), PREVIOUS("Previous"), RANDOM("Random")
}

data class ActionAfter(
    val effect: ActionPost = ActionPost.NONE,
    val target: ActionTarget = ActionTarget(false, 0L, ""),
    val event: String = "",
    val ticks: Int = 0,
    val await: Boolean = false,
    val scope: RouteScope = RouteScope.PLAYER,
    val mode: ChoiceMode = ChoiceMode.NEXT,
    val choices: List<ActionTarget> = emptyList(),
) {
    fun targets() = when {
        effect.multiple -> choices
        effect.targeted -> listOf(target)
        else -> emptyList()
    }

    fun mapTargets(map: (ActionTarget) -> ActionTarget) =
        copy(target = if (target.set) map(target) else target, choices = choices.map(map))

    fun save() = CompoundTag().apply {
        putString("effect", effect.name)
        if (target.set) {
            putLong("targetRel", target.pos)
            if (target.dim.isNotEmpty()) putString("targetDim", target.dim)
        }

        if (event.isNotEmpty()) putString("event", event)
        if (ticks > 0) putInt("ticks", ticks)
        if (await) putBoolean("await", true)

        putString("scope", scope.name)
        putString("mode", mode.name)

        if (choices.isNotEmpty()) put("choices", ListTag().apply {
            for ((val pos, val dim) in choices) add(CompoundTag().apply {
                putLong("pos", pos)
                putString("dim", dim)
            })
        })
    }

    companion object {
        const val MAX_CHOICES = 32
        const val MAX_TICKS = 12000

        fun load(tag: CompoundTag, legacy: Boolean = false): ActionAfter? {
            val effect = ActionPost.fromId(tag.getString(if (legacy) "postAction" else "effect"))
            if (effect == ActionPost.NONE) return null

            val key = if (legacy) "postTargetRel" else "targetRel"
            val dim = tag.getString(if (legacy) "postTargetDim" else "targetDim")
            val target = ActionTarget(tag.contains(key, Tag.TAG_LONG.toInt()), tag.getLong(key), dim)

            val choices = tag.getList("choices", Tag.TAG_COMPOUND.toInt()).take(MAX_CHOICES).map {
                val entry = it as CompoundTag
                ActionTarget(true, entry.getLong("pos"), entry.getString("dim"))
            }

            return ActionAfter(effect, target, tag.getString("event").take(64),
                tag.getInt("ticks").coerceIn(0, MAX_TICKS), tag.getBoolean("await"),
                RouteScope.entries.find { it.name == tag.getString("scope") } ?: RouteScope.PLAYER,
                ChoiceMode.entries.find { it.name == tag.getString("mode") } ?: ChoiceMode.NEXT, choices)
        }

        val ENDEC: StructEndec<ActionAfter> = StructEndecBuilder.of(
            ActionPost.ENDEC.fieldOf("effect", ActionAfter::effect),
            ActionTarget.ENDEC.fieldOf("target", ActionAfter::target),
            Endec.STRING.fieldOf("event", ActionAfter::event),
            Endec.INT.fieldOf("ticks", ActionAfter::ticks),
            Endec.BOOLEAN.fieldOf("await", ActionAfter::await),
            Endec.STRING.xmap(RouteScope::valueOf, RouteScope::name).fieldOf("scope", ActionAfter::scope),
            Endec.STRING.xmap(ChoiceMode::valueOf, ChoiceMode::name).fieldOf("mode", ActionAfter::mode),
            ActionTarget.ENDEC.listOf().fieldOf("choices", ActionAfter::choices),
            ::ActionAfter,
        )
    }
}
