package dev.dominiklol.brokenportals.impl.block

import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.server.level.ServerLevel
import net.minecraft.util.RandomSource
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResult
import net.minecraft.world.ItemInteractionResult
import net.minecraft.world.entity.Pose
import net.minecraft.world.entity.LivingEntity
import dev.dominiklol.brokenportals.api.PortalShape
import dev.dominiklol.brokenportals.api.PortalOrientation
import dev.dominiklol.brokenportals.api.PortalSide
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.context.BlockPlaceContext
import net.minecraft.world.level.BlockGetter
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.*
import net.minecraft.world.level.block.entity.BlockEntity
import net.minecraft.world.level.block.entity.BlockEntityTicker
import net.minecraft.world.level.block.entity.BlockEntityType
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.block.state.StateDefinition
import net.minecraft.world.level.block.state.properties.BooleanProperty
import net.minecraft.world.level.block.state.properties.DirectionProperty
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.shapes.CollisionContext
import net.minecraft.world.phys.shapes.EntityCollisionContext
import net.minecraft.world.phys.shapes.Shapes
import net.minecraft.world.phys.shapes.VoxelShape
import net.thebrokenscript.brokencore.api.dsl.c
import net.thebrokenscript.brokencore.api.platform.PlatformUtil
import dev.dominiklol.brokenportals.api.surface.PortalApi
import dev.dominiklol.brokenportals.api.client.ClientPortalRegistry
import dev.dominiklol.brokenportals.impl.compat.simulated.PortalSubLevelGuard
import dev.dominiklol.brokenportals.impl.client.handling.PortalEditorClient
import dev.dominiklol.brokenportals.impl.registry.BPBlockEntities
import dev.dominiklol.brokenportals.impl.registry.BPItems

class PortalControllerBlock(properties: Properties) : Block(properties), EntityBlock {
    init {
        registerDefaultState(
            defaultBlockState().setValue(FRONT, Direction.SOUTH).setValue(TOP, Direction.UP).setValue(MIRRORED, false)
        )
    }

    override fun createBlockStateDefinition(builder: StateDefinition.Builder<Block, BlockState>) {
        super.createBlockStateDefinition(builder)
        builder.add(FRONT, TOP, MIRRORED)
    }

    override fun rotate(state: BlockState, rotation: Rotation): BlockState =
        state.setValue(FRONT, rotation.rotate(state.getValue(FRONT)))
            .setValue(TOP, rotation.rotate(state.getValue(TOP)))

    override fun mirror(state: BlockState, mirror: Mirror): BlockState {
        if (mirror == Mirror.NONE) return state
        return state.setValue(FRONT, mirror.mirror(state.getValue(FRONT)))
            .setValue(TOP, mirror.mirror(state.getValue(TOP))).setValue(MIRRORED, !state.getValue(MIRRORED))
    }

    override fun getStateForPlacement(context: BlockPlaceContext): BlockState? {
        val front = context.clickedFace
        val top = if (front.axis == Direction.Axis.Y) context.horizontalDirection else Direction.UP
        val state = defaultBlockState().setValue(FRONT, front).setValue(TOP, top)
        return PortalSubLevelGuard.placementState(context, state)
    }

    override fun setPlacedBy(level: Level, pos: BlockPos, state: BlockState, placer: LivingEntity?, stack: ItemStack) {
        super.setPlacedBy(level, pos, state, placer, stack)
        if (level !is ServerLevel) return
        val portal = PortalApi.find(level.server, level.dimension(), pos) ?: return
        if (portal.shape != null) return
        val shape = PortalShape.centered(1.0, 1.0)
        val depth = PortalApi.backingDepth(level, pos, PortalOrientation.of(state), shape)
        PortalApi.setShape(portal, if (depth > 0) shape.copy(offsetFront = -0.5, thickness = depth.toDouble()) else shape)
        if (depth > 0) {
            PortalApi.setSide(portal, PortalSide.FRONT)
            PortalApi.setPassThrough(portal, true)
        }
    }

    override fun onPlace(state: BlockState, level: Level, pos: BlockPos, oldState: BlockState, movedByPiston: Boolean) {
        super.onPlace(state, level, pos, oldState, movedByPiston)
        if (!oldState.`is`(this)) PortalSubLevelGuard.onPlaced(this, level, pos)
    }

    override fun tick(state: BlockState, level: ServerLevel, pos: BlockPos, random: RandomSource) {
        super.tick(state, level, pos, random)
        PortalSubLevelGuard.checkPlaced(level, pos)
    }

    override fun newBlockEntity(pos: BlockPos, state: BlockState): BlockEntity =
        BPBlockEntities.PORTAL_CONTROLLER.create(pos, state)

    override fun <T : BlockEntity> getTicker(
        level: Level, state: BlockState, type: BlockEntityType<T>
    ): BlockEntityTicker<T>? {
        if (level.isClientSide) return null
        return BlockEntityTicker { lvl, _, _, be ->
            (be as? PortalControllerBlockEntity)?.serverTick(lvl as ServerLevel)
        }
    }

    override fun useItemOn(
        stack: ItemStack,
        state: BlockState,
        level: Level,
        pos: BlockPos,
        player: Player,
        hand: InteractionHand,
        hitResult: BlockHitResult
    ): ItemInteractionResult {
        if (stack.`is`(BPItems.LINKER)) return ItemInteractionResult.SKIP_DEFAULT_BLOCK_INTERACTION
        val roll = stack.`is`(Items.COMPASS)
        val turn = stack.`is`(Items.CLOCK)
        val offset = stack.`is`(Items.STICK)
        val oneWay = stack.`is`(Items.ARROW)
        if (!roll && !turn && !offset && !oneWay) return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION
        if (level.isClientSide) return ItemInteractionResult.SUCCESS
        if (PlatformUtil.isProduction()) return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION

        val be = level.getBlockEntity(pos) as? PortalControllerBlockEntity ?: return ItemInteractionResult.FAIL

        if (oneWay) {
            val partner = be.partner()
            when {
                PortalApi.isOneWay(be) -> {
                    PortalApi.setTwoWay(be)
                    player.sendSystemMessage("Two-way".c)
                }

                partner == null -> {
                    player.sendSystemMessage("Not linked (or the other end isn't loaded)".c)
                }

                player.isShiftKeyDown -> {
                    PortalApi.setOneWay(partner, be)
                    player.sendSystemMessage("One-way: in through ${partner.blockPos.toShortString()}, out here".c)
                }

                else -> {
                    PortalApi.setOneWay(be, partner)
                    player.sendSystemMessage("One-way: in here, out through ${partner.blockPos.toShortString()}".c)
                }
            }
            return ItemInteractionResult.SUCCESS
        }

        if (offset) {
            val forward = be.planeForward
            val step = when (hitResult.direction) {
                forward -> -OFFSET_STEP
                forward.opposite -> OFFSET_STEP
                else -> 0.0
            }
            if (step != 0.0) {
                be.planeOffset += step
                be.markChanged()
            }
            player.sendSystemMessage("Plane offset: ${"%.4f".format(be.planeOffset)} (front: $forward)".c)
            return ItemInteractionResult.SUCCESS
        }

        val front = state.getValue(FRONT)
        val top = state.getValue(TOP)
        val newState = if (roll) state.setValue(TOP, top.getClockWise(front.axis)) else state.setValue(
            FRONT, front.getClockWise(top.axis)
        )

        be.reorient(newState)
        player.sendSystemMessage("Orientation: ${be.orientation}".c)
        return ItemInteractionResult.SUCCESS
    }

    override fun useWithoutItem(
        state: BlockState, level: Level, pos: BlockPos, player: Player, hitResult: BlockHitResult
    ): InteractionResult {
        if (player.isCreative && !player.isShiftKeyDown && player.mainHandItem.isEmpty) {
            if (level.isClientSide) PortalEditorClient.onControllerUsed(pos)
            return InteractionResult.sidedSuccess(level.isClientSide)
        }

        if (level.isClientSide && !PlatformUtil.isProduction() && player.pose != Pose.CROUCHING) {
            val be = level.getBlockEntity(pos) as? PortalControllerBlockEntity
            val registered = be != null && ClientPortalRegistry.snapshot(level).any { it === be }
            val partner = be?.linkedPos?.let { level.getBlockEntity(it) as? PortalControllerBlockEntity }
            player.displayClientMessage(
                "[client] registered=$registered linked=${be?.linkedPos?.toShortString()} size=${be?.boxSize?.toShortString()} partnerLoaded=${partner != null} exitOnly=${be?.exitOnly}".c,
                false
            )
            return InteractionResult.PASS
        }
        if (level.isClientSide || PlatformUtil.isProduction()) return InteractionResult.PASS

        if (player.pose == Pose.CROUCHING) {
            if (player.handSlots.none { it.`is`(BPItems.LINKER) }) {
                val be = level.getBlockEntity(pos) as? PortalControllerBlockEntity ?: return InteractionResult.PASS
                be.noRender = !be.noRender
                player.sendSystemMessage("Set noRender to: ${be.noRender}".c)
                be.markChanged()
            }
        } else {
            val ent = level.getBlockEntity(pos) as? PortalControllerBlockEntity ?: return InteractionResult.PASS
            val linked = ent.linkedPos?.toShortString()?.let { p ->
                if (ent.isCrossDimension) "$p in ${ent.linkedDim?.location()}" else p
            } ?: "Unknown"

            player.sendSystemMessage(
                "Linked pos: $linked; Size: ${ent.sizeDescription}; ${ent.orientation}; exitOnly: ${ent.exitOnly}".c
            )
        }

        return InteractionResult.PASS
    }

    override fun getRenderShape(state: BlockState) = RenderShape.INVISIBLE

    override fun getShape(state: BlockState, level: BlockGetter, pos: BlockPos, context: CollisionContext): VoxelShape {
        val gun = (level.getBlockEntity(pos) as? PortalControllerBlockEntity)?.isGunPortal == true
        return if (gun) linkerOnlyShape(context) else portalEditorShape(context)
    }

    override fun getCollisionShape(
        state: BlockState, level: BlockGetter, pos: BlockPos, context: CollisionContext
    ): VoxelShape = Shapes.empty()

    companion object {
        val FRONT: DirectionProperty = DirectionProperty.create("front")
        val TOP: DirectionProperty = DirectionProperty.create("top")
        val MIRRORED: BooleanProperty = BooleanProperty.create("mirrored")
        const val OFFSET_STEP = 1.0 / 32.0
    }

    private fun portalEditorShape(context: CollisionContext): VoxelShape {
        if (context is EntityCollisionContext) {
            val ent = context.entity

            if (ent is Player) {
                if (ent.mainHandItem.`is`(BPItems.LINKER) || ent.offhandItem.`is`(BPItems.LINKER) || ent.isCreative) {
                    return Shapes.block()
                }
            }
        }

        return if (context.isHoldingItem(BPItems.LINKER.get())) Shapes.block() else Shapes.empty()
    }

    private fun linkerOnlyShape(context: CollisionContext): VoxelShape {
        if (context is EntityCollisionContext) {
            val player = context.entity as? Player
            if (player != null && (player.mainHandItem.`is`(BPItems.LINKER) || player.offhandItem.`is`(BPItems.LINKER))) {
                return Shapes.block()
            }
        }
        return if (context.isHoldingItem(BPItems.LINKER.get())) Shapes.block() else Shapes.empty()
    }
}