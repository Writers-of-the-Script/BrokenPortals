package dev.dominiklol.brokenportals.impl.client.gui

import dev.dominiklol.brokenportals.impl.action.*
import dev.dominiklol.brokenportals.impl.block.PortalActionBlockEntity
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
import dev.dominiklol.brokenportals.impl.client.handling.PortalActionClient
import dev.dominiklol.brokenportals.impl.client.handling.PortalActionSounds
import dev.dominiklol.brokenportals.impl.registry.BPPackets
import net.minecraft.client.gui.components.Button
import net.minecraft.client.gui.components.CycleButton
import net.minecraft.client.gui.components.EditBox
import net.minecraft.client.gui.components.Tooltip
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.network.chat.Component
import net.minecraft.resources.ResourceLocation
import net.minecraft.world.phys.AABB
import net.thebrokenscript.brokencore.api.network.PacketSender
import net.thebrokenscript.brokencore.api.util.Side
import net.thebrokenscript.brokencore.api.util.SideOnly
import kotlin.math.abs

@SideOnly(Side.CLIENT)
class PortalActionScreen(state: ActionState) : PortalTabbedScreen(Component.literal("Portal Action")) {
    var pos: BlockPos = BlockPos.of(state.pos)
        private set

    var dimension: String = state.dim
        private set

    private var hasTarget = false
    private val areas = mutableListOf<ActionBox>()
    private var areaIndex = 0
    private var targetDim = ""
    private var doRoll = false
    private var doRight = false
    private var doUp = false
    private var doFront = false
    private var doWidth = false
    private var doHeight = false
    private var relative = false
    private var partner = false
    private var continuous = false
    private var loopEnabled = false
    private val looping get() = continuous && loopEnabled
    private var single = false
    private var easeType = 1
    private var easeMode = PortalEasing.IN_OUT
    private var hasSound = false
    private var soundSearch = ""
    private var soundPage = 0
    private val afterActions = mutableListOf<ActionAfter>()
    private var afterIndex = 0
    private var choiceIndex = 0
    private var choosingEffect = false
    private var addingEffect = false

    override val tabs = listOf("Trigger", "Target", "Motion", "Loop", "Timing", "Sound", "After")

    init {
        load(state)
    }

    fun receive(state: ActionState) {
        load(state)
        localMessage = null
        needsRebuild = true
    }

    private fun load(s: ActionState) {
        pos = BlockPos.of(s.pos)
        dimension = s.dim
        (val boxes, val target, val m = move, val timing, val sound, val loop, val name, val after) = s.config
        text[ACTION_NAME] = name
        choosingEffect = false
        choiceIndex = 0
        afterActions.clear()
        afterActions.addAll(after)
        afterIndex = afterIndex.coerceIn(0, afterActions.lastIndex.coerceAtLeast(0))

        areas.clear()
        areas.addAll(boxes)
        areaIndex = areaIndex.coerceIn(0, areas.lastIndex.coerceAtLeast(0))
        showArea(areas.getOrElse(areaIndex) { ActionBox.DEFAULT })

        hasTarget = target.set
        val tp = BlockPos.of(target.pos)
        text[TX] = tp.x.toString(); text[TY] = tp.y.toString(); text[TZ] = tp.z.toString()
        targetDim = target.dim

        doRoll = m.doRoll; text[ROLL] = fmt(m.roll)
        doRight = m.doRight; text[RIGHT] = fmt(m.right)
        doUp = m.doUp; text[UP] = fmt(m.up)
        doFront = m.doFront; text[FRONT] = fmt(m.front)
        doWidth = m.doWidth; text[WIDTH] = fmt(m.width)
        doHeight = m.doHeight; text[HEIGHT] = fmt(m.height)
        relative = m.relative
        partner = m.partner
        continuous = m.continuous
        single = m.single

        loopEnabled = loop.enabled
        text[LOOP_SECONDS] = fmt(loop.seconds)
        text[START_ROLL] = fmt(loop.roll)
        text[START_RIGHT] = fmt(loop.right)
        text[START_UP] = fmt(loop.up)
        text[START_FRONT] = fmt(loop.front)
        text[START_WIDTH] = fmt(loop.width)
        text[START_HEIGHT] = fmt(loop.height)

        text[SECONDS] = fmt(timing.seconds)
        easeType = timing.easeType
        easeMode = timing.easeMode

        hasSound = sound.set
        text[SOUND] = sound.id
        text[SVOL] = fmt(sound.volume)
        text[SPITCH] = fmt(sound.pitch)

        status = s.status
    }

    private fun showArea(area: ActionBox) {
        text[SX] = fmt(area.sizeX); text[SY] = fmt(area.sizeY); text[SZ] = fmt(area.sizeZ)
        text[OX] = fmt(area.offsetX); text[OY] = fmt(area.offsetY); text[OZ] = fmt(area.offsetZ)
    }

    private fun editedArea(): ActionBox? {
        fun number(key: String, fallback: Double): Double? {
            val value = text[key]?.trim().orEmpty()
            return if (value.isEmpty()) fallback else value.toDoubleOrNull()?.takeIf { it.isFinite() }
        }
        val sx = number(SX, 3.0) ?: return null
        val sy = number(SY, 3.0) ?: return null
        val sz = number(SZ, 3.0) ?: return null
        if (sx <= 0.0 || sy <= 0.0 || sz <= 0.0) return null
        return ActionBox(sx, sy, sz, number(OX, 0.0) ?: return null,
            number(OY, 0.0) ?: return null, number(OZ, 0.0) ?: return null)
    }

    private fun keepAreaEdit(): Boolean {
        if (areas.isEmpty()) return true
        val draft = editedArea()
        if (draft == null) {
            localMessage = StatusLine.error("Enter valid offsets and positive sizes for area ${areaIndex + 1}")
            return false
        }
        areas[areaIndex] = draft
        return true
    }

    private fun selectArea(index: Int) {
        areaIndex = index.coerceIn(0, areas.lastIndex.coerceAtLeast(0))
        showArea(areas.getOrElse(areaIndex) { ActionBox.DEFAULT })
        localMessage = null
        needsRebuild = true
    }

    fun setTarget(target: BlockPos, dim: String) {
        hasTarget = true
        text[TX] = target.x.toString(); text[TY] = target.y.toString(); text[TZ] = target.z.toString()
        targetDim = dim
        localMessage = StatusLine.info("Picked ${target.toShortString()}. Press Apply to save")
        needsRebuild = true
    }

    fun setPostTarget(target: BlockPos, dim: String) {
        val action = afterActions.getOrNull(afterIndex) ?: return
        val ref = ActionTarget(true, target.asLong(), dim)
        if (action.effect.multiple) {
            if (ref in action.choices) {
                localMessage = StatusLine.warn("Already in the list")
                return
            }
            choiceIndex = action.choices.size
            afterActions[afterIndex] = action.copy(choices = action.choices + ref)
        } else afterActions[afterIndex] = action.copy(target = ref)
        localMessage = StatusLine.info("Picked completion target at ${target.toShortString()}. Press Apply to save")
        needsRebuild = true
    }

    fun copyBoxFrom(source: BlockPos) {
        needsRebuild = true
        if (source == pos) {
            localMessage = StatusLine.warn("That's this action block")
            return
        }
        val other = minecraft?.level?.getBlockEntity(source) as? PortalActionBlockEntity
        if (other == null) {
            localMessage = StatusLine.error("No action block at ${source.toShortString()}")
            return
        }

        val here = minecraft?.level?.getBlockEntity(pos) as? PortalActionBlockEntity
        if (here == null) {
            localMessage = StatusLine.error("This Action block is unavailable")
            return
        }

        val sourceArea = other.triggerAreas.firstOrNull()
        if (sourceArea == null) {
            localMessage = StatusLine.error("The source action has no trigger areas")
            return
        }
        val copied = here.localTriggerArea(other.triggerBounds(sourceArea))
        if (areas.isEmpty()) areas.add(copied)
        showArea(copied)

        val max = PortalActionBlockEntity.MAX_OFFSET
        localMessage = if (abs(copied.offsetX) > max || abs(copied.offsetY) > max || abs(copied.offsetZ) > max) {
            StatusLine.warn("Copied, but it's over $max blocks away: the offset will be clamped and the boxes won't match")
        } else {
            StatusLine.info("Copied the first area from ${source.toShortString()}. Press Apply to save")
        }
    }

    override fun header() = "Portal action ${pos.toShortString()}"

    override fun clientStatus(): List<StatusLine> = buildList {
        if (!doRoll && !doRight && !doUp && !doFront && !doWidth && !doHeight && afterActions.isEmpty())
            add(StatusLine.warn("Nothing to animate: tick a channel on the Motion tab"))
        if (!hasTarget) add(StatusLine.warn("No target controller (Target tab)"))
    }

    override fun buildTab(index: Int) {
        when (index) {
            TAB_TRIGGER -> triggerTab()
            TAB_TARGET -> targetTab()
            TAB_MOTION -> motionTab()
            TAB_LOOP -> loopTab()
            TAB_TIMING -> timingTab()
            TAB_SOUND -> soundTab()
            TAB_AFTER -> afterTab()
        }
    }

    private fun afterTab() {
        val action = afterActions.getOrNull(afterIndex)

        fun select(index: Int) {
            choiceIndex = 0
            afterIndex = index.coerceIn(0, afterActions.lastIndex.coerceAtLeast(0))
            needsRebuild = true
        }

        fun move(index: Int) {
            val current = afterActions.removeAt(afterIndex)
            afterActions.add(index, current)
            select(index)
        }

        fun button(label: String, x: Int, rowIndex: Int, width: Int, enabled: Boolean, click: () -> Unit) {
            addRenderableWidget(Button.builder(Component.literal(label)) { click() }
                .bounds(left + x, row(rowIndex), width, 20).build()).active = enabled
        }

        val pairs = listOf(ActionPost.DISABLE_PAIR, ActionPost.ENABLE_PAIR)
        val entry = listOf(ActionPost.EXIT_ONLY_TARGET, ActionPost.ALLOW_TARGET_ENTRY)
        val visibility = listOf(ActionPost.HIDE_TARGET, ActionPost.SHOW_TARGET)

        if (choosingEffect) {
            val effects = listOf(
                pairs.first(), entry.first(), visibility.first(),
                ActionPost.SET_ENTRANCE, ActionPost.CLEAR_ENTRANCE, ActionPost.RESTORE,
                ActionPost.ACTIVATE_ACTION, ActionPost.RANDOM, ActionPost.CYCLE,
                ActionPost.WAIT, ActionPost.CROSSING, ActionPost.REARM,
                ActionPost.EMIT_EVENT
            )
            for ([i, effect] in effects.withIndex()) {
                val label = when (effect) {
                    in pairs -> "Portal pair"
                    in entry -> "Portal entry"
                    in visibility -> "Visibility"
                    else -> effect.label
                }
                button(label, i % 3 * 121, i / 3, 118, true) {
                    val entry = ActionAfter(effect, ticks = if (effect == ActionPost.WAIT) 20 else 0)
                    if (addingEffect) {
                        afterActions += entry
                        select(afterActions.lastIndex)
                    } else {
                        if (action?.effect != effect) afterActions[afterIndex] = entry
                        select(afterIndex)
                    }
                    choosingEffect = false
                }
            }
            button("Cancel", 242, 5, 118, true) {
                choosingEffect = false
                needsRebuild = true
            }
            return
        }

        button("Previous", 0, 0, 62, afterIndex > 0) { select(afterIndex - 1) }
        button("Next", 68, 0, 44, afterIndex < afterActions.lastIndex) { select(afterIndex + 1) }
        hint(if (action == null) "No steps" else "${afterIndex + 1} of ${afterActions.size}", left + 120, row(0))
        button("Add", 214, 0, 52, afterActions.size < PortalActionBlockEntity.MAX_AFTER_ACTIONS) {
            addingEffect = true
            choosingEffect = true
            needsRebuild = true
        }
        button("Remove", 272, 0, 86, action != null) {
            afterActions.removeAt(afterIndex)
            select(afterIndex)
        }
        if (action == null) {
            hint("Add a step to run after motion or directly on trigger.", left, row(2))
            return
        }

        val effect = action.effect
        fun edit(change: ActionAfter.() -> ActionAfter) {
            afterActions[afterIndex] = afterActions[afterIndex].change()
        }
        button(effect.label, 0, 1, 200, true) {
            addingEffect = false
            choosingEffect = true
            needsRebuild = true
        }
        button("Earlier", 206, 1, 72, afterIndex > 0) { move(afterIndex - 1) }
        button("Later", 284, 1, 74, afterIndex < afterActions.lastIndex) { move(afterIndex + 1) }

        if (effect == ActionPost.EMIT_EVENT) {
            addLabel("Event name", left, row(2))
            val field = EditBox(font, left + 80, row(2), 276, 18, Component.literal("Event name"))
            field.setMaxLength(64)
            field.value = action.event
            field.setResponder { edit { copy(event = it) } }
            addRenderableWidget(field)
            hint("Fires BPEvents.ACTION_EVENT on the server at this step.", left, row(3))
            return
        }

        if (effect.targeted) {
            choiceIndex = choiceIndex.coerceIn(0, action.choices.lastIndex.coerceAtLeast(0))
            val ref = if (effect.multiple) action.choices.getOrNull(choiceIndex) else action.target
            val label = when {
                ref == null -> "No choices"
                ref.set -> BlockPos.of(ref.pos).toShortString() + if (ref.dim == dimension) "" else " in ${ref.dim}"
                effect.allowsSelf -> "This action block"
                effect.actionBlock -> "Pick an Action Block"
                else -> "Using motion target"
            }
            if (effect.multiple) {
                val count = action.choices.size
                button("<", 0, 2, 22, choiceIndex > 0) { choiceIndex--; needsRebuild = true }
                button(">", 26, 2, 22, choiceIndex + 1 < count) { choiceIndex++; needsRebuild = true }
                hint(if (count == 0) label else "${choiceIndex + 1}/$count   $label", left + 56, row(2))
                button(if (effect.actionBlock) "Add action" else "Add entrance", 0, 3, 114, count < ActionAfter.MAX_CHOICES) {
                    PortalActionClient.startPostPick(this, effect.actionBlock)
                }
                button("Drop choice", 118, 3, 98, count > 0) {
                    edit { copy(choices = choices.filterIndexed { i, _ -> i != choiceIndex }) }
                    needsRebuild = true
                }
                if (effect == ActionPost.SET_ENTRANCE) {
                    addRenderableWidget(CycleButton.builder<ChoiceMode> { Component.literal(it.label) }
                        .withValues(ChoiceMode.entries).withInitialValue(action.mode)
                        .create(left + 220, row(3), 138, 20, Component.literal("Order")) { _, value ->
                            edit { copy(mode = value) }
                        }).active = count > 1
                }
            } else {
                hint(label, left, row(2))
                val pick = when {
                    effect.actionBlock -> "Pick Action Block"
                    effect.route -> "Pick master"
                    else -> "Pick controller"
                }
                button(pick, 0, 3, 150, true) { PortalActionClient.startPostPick(this, effect.actionBlock) }
                val resetLabel = when {
                    effect.allowsSelf -> "Use this action"
                    effect.actionBlock -> "Clear target"
                    else -> "Use motion target"
                }
                button(resetLabel, 156, 3, 202, action.target.set) {
                    edit { copy(target = ActionTarget(false, 0L, "")) }
                    needsRebuild = true
                }
            }
        }

        val variants = when (effect) {
            in pairs -> pairs
            in entry -> entry
            in visibility -> visibility
            else -> emptyList()
        }
        if (variants.isNotEmpty()) {
            addRenderableWidget(CycleButton.builder<ActionPost> { Component.literal(it.label) }
                .withValues(variants).withInitialValue(effect)
                .create(left, row(4), 358, 20, Component.literal("Operation")) { _, value ->
                    edit { copy(effect = value) }
                    needsRebuild = true
                })
        }
        if (effect.timed) {
            val label = when (effect) {
                ActionPost.CROSSING -> "Timeout ticks"
                ActionPost.RESTORE -> "Restore ticks"
                else -> "Wait ticks"
            }
            val field = EditBox(font, left + 86, row(4), 68, 18, Component.literal(label))
            addLabel(label, left, row(4))
            field.setMaxLength(5)
            field.setFilter { value -> value.isEmpty() || (value.toIntOrNull() ?: -1) in 0..ActionAfter.MAX_TICKS }
            field.value = action.ticks.toString()
            field.setResponder { value -> edit { copy(ticks = value.toIntOrNull() ?: 0) } }
            addRenderableWidget(field)
        }
        if (effect.route || effect == ActionPost.CROSSING) {
            val crossing = effect == ActionPost.CROSSING
            val scopes = if (crossing) listOf(RouteScope.PLAYER, RouteScope.GLOBAL) else RouteScope.entries
            val offset = if (crossing) 160 else 0
            addRenderableWidget(CycleButton.builder<RouteScope> { Component.literal(it.label) }
                .withValues(scopes).withInitialValue(action.scope)
                .create(left + offset, row(4), 358 - offset, 20, Component.literal("Scope")) { _, value ->
                    edit { copy(scope = value) }
                })
        }
        if (effect.launches) addRenderableWidget(checkbox("Await completion", action.await, left, row(4)) { value ->
            edit { copy(await = value) }
        })
        hint(when (effect) {
            ActionPost.WAIT -> "20 ticks = 1 second. Maximum 12000 ticks."
            ActionPost.CROSSING -> "Cross through the selected entrance. 0 waits indefinitely."
            ActionPost.RESTORE -> "0 resets instantly. Uses the selected action’s easing."
            ActionPost.SET_ENTRANCE -> "Pick entrances linked to one master. One pick sets a fixed route."
            ActionPost.CLEAR_ENTRANCE -> "Player clears personal memory. Everyone clears all routes."
            ActionPost.REARM -> "Allows the next trigger entry without undoing motion."
            ActionPost.RANDOM -> "Picks a different action each time when possible."
            ActionPost.CYCLE -> "Runs one choice per activation in the order added."
            else -> if (continuous) "Runs when continuous motion stops" else "Steps run in order"
        }, left, row(5))
    }

    private fun soundTab() {
        var y = row(0)
        addRenderableWidget(checkbox("Sound", hasSound, left, y) {
            hasSound = it
            needsRebuild = true
        })
        val idBox = EditBox(font, left + 80, y + 1, PANEL_W - 80 - 70, 18, Component.literal("Sound id"))
        idBox.setMaxLength(256)
        idBox.setFilter { s -> s.all { it.isLetterOrDigit() || it in "_-.:/" } }
        idBox.value = text[SOUND] ?: ""
        idBox.setResponder { text[SOUND] = it }
        idBox.active = hasSound
        idBox.setEditable(hasSound)
        addRenderableWidget(idBox)
        addRenderableWidget(
            Button.builder(Component.literal("Preview")) { previewSound() }
                .bounds(left + PANEL_W - 64, y, 64, 20).build()
        ).active = hasSound

        y = row(1)
        numberField("Volume", SVOL, left, y, hasSound, labelW = 50, boxW = 50)
        numberField("Pitch", SPITCH, left + 120, y, hasSound, labelW = 40, boxW = 50)
        hint("pitch 0.5 – 2", left + 220, y)

        y = row(2)
        val sounds = (BuiltInRegistries.SOUND_EVENT.keySet() +
            (minecraft?.soundManager?.availableSounds ?: emptyList())).map { it.toString() }.distinct().sorted()
        val search = EditBox(font, left, y + 1, 200, 18, Component.literal("Search sounds"))

        search.setMaxLength(256)
        search.setHint(Component.literal("Search registered sounds"))
        search.value = soundSearch
        search.active = hasSound
        search.setEditable(hasSound)
        addRenderableWidget(search)

        val results = ArrayList<Button>(3)
        var matches = emptyList<String>()
        lateinit var previous: Button
        lateinit var next: Button
        lateinit var count: Button

        fun refreshList() {
            val pages = ((matches.size + 2) / 3).coerceAtLeast(1)
            soundPage = soundPage.coerceIn(0, pages - 1)
            for ([i, button] in results.withIndex()) {
                val id = matches.getOrNull(soundPage * 3 + i)
                button.active = hasSound && id != null
                button.visible = id != null || i == 0
                button.message = Component.literal(if (id == null) "No matching sounds" else font.plainSubstrByWidth(id, PANEL_W - 12))
                button.tooltip = id?.let { Tooltip.create(Component.literal(it)) }
            }
            previous.active = hasSound && soundPage > 0
            next.active = hasSound && soundPage + 1 < pages
            count.message = Component.literal("${soundPage + 1}/$pages (${matches.size})")
        }

        fun filter() {
            matches = sounds.filter { it.contains(soundSearch.trim(), ignoreCase = true) }
            refreshList()
        }

        previous = addRenderableWidget(Button.builder(Component.literal("<")) { soundPage--; refreshList() }
            .bounds(left + 204, y, 22, 20).build())
        count = addRenderableWidget(Button.builder(Component.empty()) {}.bounds(left + 230, y, 104, 20).build())
        count.active = false
        next = addRenderableWidget(Button.builder(Component.literal(">")) { soundPage++; refreshList() }
            .bounds(left + 338, y, 22, 20).build())

        repeat(3) { i ->
            results += addRenderableWidget(Button.builder(Component.empty()) {
                matches.getOrNull(soundPage * 3 + i)?.let { id -> idBox.value = id; text[SOUND] = id }
            }.bounds(left, row(3 + i), PANEL_W, 20).build())
        }
        search.setResponder { soundSearch = it; soundPage = 0; filter() }
        filter()
    }

    private fun previewSound() {
        needsRebuild = true
        val id = ResourceLocation.tryParse(text[SOUND]?.trim().orEmpty())

        if (id == null || text[SOUND].isNullOrBlank()) {
            localMessage = StatusLine.error("Sound id isn't valid")
            return
        }

        val mc = minecraft ?: return
        val volume = (readNumber(SVOL, 1.0) ?: 1.0).coerceIn(0.0, 1.0).toFloat()
        val pitch = (readNumber(SPITCH, 1.0) ?: 1.0).coerceIn(0.5, 2.0).toFloat()

        if (mc.soundManager.getSoundEvent(id) == null) {
            localMessage = StatusLine.warn("No sound called $id")
            return
        }

        PortalActionSounds.preview(id, volume, pitch)
        localMessage = StatusLine.info("Previewing $id")
    }

    private fun triggerTab() {
        val hasArea = areas.isNotEmpty()
        var y = row(0)
        numberField("Size X", SX, left, y, hasArea)
        numberField("Size Y", SY, left + 120, y, hasArea)
        numberField("Size Z", SZ, left + 240, y, hasArea)

        y = row(1)
        numberField("Offs. X", OX, left, y, hasArea)
        numberField("Offs. Y", OY, left + 120, y, hasArea)
        numberField("Offs. Z", OZ, left + 240, y, hasArea)

        y = row(2)
        addRenderableWidget(Button.builder(Component.literal("Previous")) {
            if (keepAreaEdit()) selectArea(areaIndex - 1)
        }.bounds(left, y, 68, 20).build()).active = areaIndex > 0
        hint(if (hasArea) "Area ${areaIndex + 1} of ${areas.size}" else "No trigger areas", left + 78, y)
        addRenderableWidget(Button.builder(Component.literal("Next")) {
            if (keepAreaEdit()) selectArea(areaIndex + 1)
        }.bounds(left + 180, y, 52, 20).build()).active = areaIndex < areas.lastIndex

        y = row(3)
        addRenderableWidget(Button.builder(Component.literal("Add area")) {
            if (keepAreaEdit()) {
                areas += ActionBox.DEFAULT
                selectArea(areas.lastIndex)
            }
        }.bounds(left, y, 92, 20).build()).active = areas.size < PortalActionBlockEntity.MAX_TRIGGER_AREAS
        addRenderableWidget(Button.builder(Component.literal("Remove area")) {
            areas.removeAt(areaIndex)
            selectArea(areaIndex)
        }.bounds(left + 100, y, 92, 20).build()).active = hasArea
        addRenderableWidget(Button.builder(Component.literal("Copy from block")) {
            PortalActionClient.startBoxPick(this)
        }.bounds(left + 200, y, 120, 20).build())
        hint(
            if (continuous) "Runs while any area is occupied" else "Fires when the areas go from empty to occupied",
            left, row(4),
        )
    }

    private fun targetTab() {
        var y = row(0)
        addRenderableWidget(checkbox("Target", hasTarget, left, y) {
            hasTarget = it
            needsRebuild = true
        })
        numberField("X", TX, left + 90, y, hasTarget, labelW = 12, boxW = 60)
        numberField("Y", TY, left + 180, y, hasTarget, labelW = 12, boxW = 60)
        numberField("Z", TZ, left + 270, y, hasTarget, labelW = 12, boxW = 60)

        y = row(1)
        addRenderableWidget(
            CycleButton.builder<String> { Component.literal(it) }
                .withValues(dimensionIds(targetDim, dimension))
                .withInitialValue(targetDim.ifEmpty { dimension })
                .create(left, y, 230, 20, Component.literal("Dim")) { _, v -> targetDim = v }
        ).active = hasTarget
        addRenderableWidget(
            Button.builder(Component.literal("Pick in world")) { PortalActionClient.startPick(this) }
                .bounds(left + 238, y, PANEL_W - 238, 20).build()
        )

        y = row(2)
        addRenderableWidget(checkbox("Partner too", partner, left, y) { partner = it })
        hint("also animate the linked partner", left + 110, y)

        y = row(3)
        addLabel("Action name", left, y + 6)
        val name = EditBox(font, left + 82, y + 1, PANEL_W - 82, 18, Component.literal("Action name"))
        name.setMaxLength(PortalActionBlockEntity.MAX_NAME_LENGTH)
        name.value = text[ACTION_NAME].orEmpty()
        name.setResponder { text[ACTION_NAME] = it }
        addRenderableWidget(name)
        hint("Relative or single actions emit an event when named", left, row(4))
    }

    private fun motionTab() {
        val unit = if (continuous && !looping) "/s" else ""

        var y = row(0)
        addRenderableWidget(checkbox("Continuous", continuous, left, y) {
            continuous = it
            needsRebuild = true
        })
        addRenderableWidget(checkbox("Single", single, left + 110, y) { single = it })
        hint(when {
            looping -> "end values for the range"
            continuous -> "values per second"
            else -> "first trigger entry only"
        }, left + 190, y)

        y = row(1)
        channel("Roll °$unit", doRoll, ROLL, left, y) { doRoll = it }
        channel("Right$unit", doRight, RIGHT, left + 180, y) { doRight = it }

        y = row(2)
        channel("Up$unit", doUp, UP, left, y) { doUp = it }
        channel("Front$unit", doFront, FRONT, left + 180, y) { doFront = it }

        y = row(3)
        channel("Width$unit", doWidth, WIDTH, left, y) { doWidth = it }
        channel("Height$unit", doHeight, HEIGHT, left + 180, y) { doHeight = it }
        y = row(4)

        addRenderableWidget(Button.builder(Component.literal("No motion")) {
            doRoll = false
            doRight = false
            doUp = false
            doFront = false
            doWidth = false
            doHeight = false
            continuous = false
            loopEnabled = false
            needsRebuild = true
        }.bounds(left, row(5), 98, 20).build())
        hint("Run only the After list", left + 106, row(5))

        val rate = continuous && !looping
        addRenderableWidget(checkbox("Relative", relative || rate, left, y) { relative = it })
            .active = !rate
        hint(
            when {
                rate -> "continuous always adds to the current value"
                looping && relative -> "range offsets from the portal's starting pose"
                looping -> "range uses exact values"
                relative -> "adds to the current value"
                else -> "moves to these exact values"
            },
            left + 110, y,
        )
    }

    private fun loopTab() {
        addRenderableWidget(checkbox("Loop range", loopEnabled, left, row(0)) {
            loopEnabled = it
            needsRebuild = true
        }).active = continuous
        numberField("Cycle s", LOOP_SECONDS, left + 210, row(0), looping, labelW = 62, boxW = 70)

        rangeRow("Roll °", doRoll, START_ROLL, ROLL, row(1))
        rangeRow("Right", doRight, START_RIGHT, RIGHT, row(2))
        rangeRow("Up", doUp, START_UP, UP, row(3))
        rangeRow("Front", doFront, START_FRONT, FRONT, row(4))

        sizeRangeRow("Width", doWidth, START_WIDTH, WIDTH, left, row(5))
        sizeRangeRow("Height", doHeight, START_HEIGHT, HEIGHT, left + 180, row(5))
    }

    private fun sizeRangeRow(label: String, enabled: Boolean, start: String, end: String, x: Int, y: Int) {
        hint(label, x, y)
        numberField("", start, x + 43, y, looping && enabled, labelW = 0, boxW = 58)
        hint("→", x + 104, y)
        numberField("", end, x + 116, y, looping && enabled, labelW = 0, boxW = 58)
    }

    private fun rangeRow(label: String, enabled: Boolean, start: String, end: String, y: Int) {
        hint(label, left, y)
        numberField("Start", start, left + 65, y, looping && enabled, labelW = 46, boxW = 75)
        numberField("End", end, left + 205, y, looping && enabled, labelW = 42, boxW = 75)
    }

    private fun timingTab() {
        var y = row(0)
        numberField(if (continuous) "Test s" else "Seconds", SECONDS, left, y, true, labelW = 50, boxW = 50)
        hint(if (continuous) "how long Apply + test runs it" else "duration of the move", left + 110, y)

        y = row(1)
        addRenderableWidget(
            CycleButton.builder<Int> { Component.literal(PortalEasing.TYPES[it]) }
                .withValues(PortalEasing.TYPES.indices.toList())
                .withInitialValue(easeType.coerceIn(0, PortalEasing.TYPES.size - 1))
                .create(left, y, 176, 20, Component.literal("Easing")) { _, v -> easeType = v }
        ).active = !continuous || looping
        addRenderableWidget(
            CycleButton.builder<Int> { Component.literal(PortalEasing.MODES[it]) }
                .withValues(PortalEasing.MODES.indices.toList())
                .withInitialValue(easeMode.coerceIn(0, PortalEasing.MODES.size - 1))
                .create(left + 184, y, PANEL_W - 184, 20, Component.literal("Mode")) { _, v -> easeMode = v }
        ).active = !continuous || looping

        if (continuous && !looping) {
            y = row(2)
            hint("easing doesn't apply to continuous motion", left, y)
        }
    }

    private fun channel(label: String, on: Boolean, key: String, x: Int, y: Int, set: (Boolean) -> Unit) {
        addRenderableWidget(checkbox(label, on, x, y) {
            set(it)
            needsRebuild = true
        })
        numberField("", key, x + 90, y, on, labelW = 0, boxW = 80)
    }

    override fun buildFooter(y: Int) {
        addRenderableWidget(
            Button.builder(Component.literal("Refresh")) { requestRefresh() }.bounds(left, y, 60, 20).build()
        )
        addRenderableWidget(
            Button.builder(Component.literal("Reset")) { reset() }.bounds(left + 64, y, 56, 20).build()
        )
        addRenderableWidget(
            Button.builder(Component.literal("Apply + test")) { apply(test = true) }.bounds(left + 124, y, 84, 20).build()
        )
        addRenderableWidget(
            Button.builder(Component.literal("Cancel")) { onClose() }.bounds(left + PANEL_W - 148, y, 64, 20).build()
        )
        addRenderableWidget(
            Button.builder(Component.literal("Apply")) { apply(test = false) }.bounds(left + PANEL_W - 80, y, 80, 20).build()
        )
    }

    private fun reset() {
        localMessage = StatusLine.info("Resetting…")
        PacketSender.sendToServer(BPPackets.ACTION_RESET_PACKET.of(ActionRequest(pos.asLong())))
    }

    private fun requestRefresh() {
        localMessage = StatusLine.info("Refreshing…")
        PacketSender.sendToServer(BPPackets.ACTION_REQUEST_PACKET.of(ActionRequest(pos.asLong())))
    }

    private fun apply(test: Boolean) {
        val config = buildConfig() ?: return
        localMessage = StatusLine.info(if (test) "Applying and firing…" else "Applying…")
        PacketSender.sendToServer(BPPackets.ACTION_APPLY_PACKET.of(ActionApply(pos.asLong(), config, test)))
    }

    private fun buildConfig(): ActionConfig? {
        fun number(key: String, name: String, used: Boolean, fallback: Double): Double? {
            if (!used) return readNumber(key, fallback) ?: fallback
            return readNumber(key, fallback) ?: run {
                localMessage = StatusLine.error("$name isn't a number")
                null
            }
        }

        fun int(key: String, name: String, fallback: Int): Int? = readInt(key, fallback) ?: run {
            localMessage = StatusLine.error("$name isn't a number")
            null
        }

        if (!keepAreaEdit()) return null

        val targetPos = if (hasTarget) {
            BlockPos(
                int(TX, "Target X", pos.x) ?: return null,
                int(TY, "Target Y", pos.y) ?: return null,
                int(TZ, "Target Z", pos.z) ?: return null,
            )
        } else pos

        val move = ActionMove(
            doRoll, number(ROLL, "Roll", doRoll, 0.0) ?: return null,
            doRight, number(RIGHT, "Right", doRight, 0.0) ?: return null,
            doUp, number(UP, "Up", doUp, 0.0) ?: return null,
            doFront, number(FRONT, "Front", doFront, 0.0) ?: return null,
            relative, partner, continuous, single,
            doWidth, number(WIDTH, "Width", doWidth, 0.0) ?: return null,
            doHeight, number(HEIGHT, "Height", doHeight, 0.0) ?: return null,
        )
        val seconds = number(SECONDS, "Seconds", true, 1.0) ?: return null
        if (seconds < 0.0) {
            localMessage = StatusLine.error("Seconds can't be negative")
            return null
        }
        val cycle = number(LOOP_SECONDS, "Cycle duration", looping, 2.0) ?: return null
        if (looping && cycle < ActionLoop.MIN_SECONDS) {
            localMessage = StatusLine.error("Cycle duration must be at least ${ActionLoop.MIN_SECONDS} s")
            return null
        }
        val loop = ActionLoop(
            loopEnabled, cycle,
            number(START_ROLL, "Start roll", looping && doRoll, 0.0) ?: return null,
            number(START_RIGHT, "Start right", looping && doRight, 0.0) ?: return null,
            number(START_UP, "Start up", looping && doUp, 0.0) ?: return null,
            number(START_FRONT, "Start front", looping && doFront, 0.0) ?: return null,
            number(START_WIDTH, "Start width", looping && doWidth, 0.0) ?: return null,
            number(START_HEIGHT, "Start height", looping && doHeight, 0.0) ?: return null,
        )

        val soundId = text[SOUND]?.trim().orEmpty()
        if (hasSound && ResourceLocation.tryParse(soundId) == null) {
            localMessage = StatusLine.error("Sound id isn't valid")
            return null
        }
        val sound = ActionSound(
            hasSound, soundId,
            number(SVOL, "Volume", hasSound, 1.0) ?: return null,
            number(SPITCH, "Pitch", hasSound, 1.0) ?: return null,
        )

        return ActionConfig(
            areas.toList(),
            ActionTarget(hasTarget, targetPos.asLong(), targetDim.ifEmpty { dimension }),
            move,
            ActionTiming(seconds, easeType, easeMode),
            sound,
            loop,
            text[ACTION_NAME].orEmpty(),
            afterActions.filter { it.effect != ActionPost.NONE },
        )
    }

    fun previewAreas(): List<Pair<AABB, Boolean>> {
        val action = minecraft?.level?.getBlockEntity(pos) as? PortalActionBlockEntity ?: return emptyList()
        val draft = editedArea()
        return areas.mapIndexedNotNull { index, area ->
            val active = index == areaIndex
            val value = if (active) draft ?: return@mapIndexedNotNull null else area
            action.triggerBounds(value) to active
        }
    }

    fun targetBox(): AABB? {
        if (!hasTarget) return null
        val level = minecraft?.level ?: return null
        if (targetDim.isNotEmpty() && targetDim != level.dimension().location().toString()) return null
        val x = text[TX]?.toDoubleOrNull()?.toInt() ?: return null
        val y = text[TY]?.toDoubleOrNull()?.toInt() ?: return null
        val z = text[TZ]?.toDoubleOrNull()?.toInt() ?: return null
        val p = BlockPos(x, y, z)
        val c = level.getBlockEntity(p) as? PortalControllerBlockEntity
        return c?.portalBox ?: AABB(p).inflate(0.05)
    }

    companion object {
        private const val TAB_TRIGGER = 0
        private const val TAB_TARGET = 1
        private const val TAB_MOTION = 2
        private const val TAB_LOOP = 3
        private const val TAB_TIMING = 4

        private const val ACTION_NAME = "actionName"
        private const val SX = "sx"; private const val SY = "sy"; private const val SZ = "sz"
        private const val OX = "ox"; private const val OY = "oy"; private const val OZ = "oz"
        private const val TX = "tx"; private const val TY = "ty"; private const val TZ = "tz"
        private const val ROLL = "roll"; private const val RIGHT = "right"; private const val UP = "up"; private const val FRONT = "front"
        private const val SECONDS = "seconds"
        private const val LOOP_SECONDS = "loopSeconds"
        private const val START_ROLL = "startRoll"
        private const val START_RIGHT = "startRight"
        private const val START_UP = "startUp"
        private const val START_FRONT = "startFront"
        private const val WIDTH = "width"
        private const val HEIGHT = "height"
        private const val START_WIDTH = "startWidth"
        private const val START_HEIGHT = "startHeight"

        private const val TAB_SOUND = 5
        private const val TAB_AFTER = 6
        private const val SOUND = "sound"; private const val SVOL = "svol"; private const val SPITCH = "spitch"
    }
}
