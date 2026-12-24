package dev.dominiklol.brokenportals.impl.client.block

import com.mojang.blaze3d.vertex.PoseStack
import net.minecraft.client.renderer.LevelRenderer
import net.minecraft.client.renderer.MultiBufferSource
import net.minecraft.client.renderer.RenderType
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer
import net.minecraft.client.renderer.debug.DebugRenderer
import net.minecraft.core.BlockPos
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import net.thebrokenscript.brokencore.api.dsl.MC
import dev.dominiklol.brokenportals.impl.block.PortalActionBlockEntity
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
import dev.dominiklol.brokenportals.impl.client.renderer.PortalRenderer
import dev.dominiklol.brokenportals.impl.registry.BPItems

class PortalActionBER : BlockEntityRenderer<PortalActionBlockEntity> {
    override fun shouldRenderOffScreen(blockEntity: PortalActionBlockEntity) = true

    override fun render(
        be: PortalActionBlockEntity, partialTick: Float, poseStack: PoseStack, bufferSource: MultiBufferSource,
        packedLight: Int, packedOverlay: Int
    ) {
        if (PortalRenderer.isRenderingPortal()) return
        val player = MC.player ?: return
        if (player.handSlots.none { it.`is`(BPItems.LINKER) || it.`is`(BPItems.ACTION_BUILDER) }) return

        val origin = Vec3.atLowerCornerOf(be.blockPos)

        val block = AABB(BlockPos.ZERO).inflate(-0.2)
        DebugRenderer.renderFilledBox(poseStack, bufferSource, block, 0.2f, 0.8f, 1f, 0.35f)
        val lines = bufferSource.getBuffer(RenderType.lines())
        LevelRenderer.renderLineBox(poseStack, lines, block, 0.3f, 0.85f, 1f, 1f)

        for (area in be.triggerAreas) {
            LevelRenderer.renderLineBox(poseStack, lines, be.triggerBounds(area).move(origin.reverse()), 0.2f, 1f, 0.5f, 1f)
        }

        val target = be.target ?: return
        if (be.targetDim != null && be.targetDim != be.level?.dimension()) return
        val controller = be.level?.getBlockEntity(target) as? PortalControllerBlockEntity
        val to = (controller?.portalBox?.center ?: Vec3.atCenterOf(target)).subtract(origin)
        val pose = poseStack.last()
        val d = to.subtract(0.5, 0.5, 0.5).normalize()
        lines.addVertex(pose, 0.5f, 0.5f, 0.5f).setColor(0.3f, 0.85f, 1f, 1f).setNormal(pose, d.x.toFloat(), d.y.toFloat(), d.z.toFloat())
        lines.addVertex(pose, to.x.toFloat(), to.y.toFloat(), to.z.toFloat()).setColor(0.3f, 0.85f, 1f, 1f)
            .setNormal(pose, d.x.toFloat(), d.y.toFloat(), d.z.toFloat())
    }

    override fun getViewDistance() = 256
}
