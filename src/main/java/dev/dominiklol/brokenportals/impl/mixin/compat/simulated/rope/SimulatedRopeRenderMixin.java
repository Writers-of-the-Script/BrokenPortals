package dev.dominiklol.brokenportals.impl.mixin.compat.simulated.rope;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import com.simibubi.create.foundation.blockEntity.SmartBlockEntity;
import dev.simulated_team.simulated.content.blocks.rope.RopeStrandHolderBehavior;
import dev.simulated_team.simulated.content.blocks.rope.strand.client.ClientRopePoint;
import dev.simulated_team.simulated.content.blocks.rope.strand.client.RopeStrandRenderer;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraft.client.renderer.MultiBufferSource;
import dev.dominiklol.brokenportals.impl.client.compat.simulated.RopeSeamRender;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.List;

@Mixin(value = RopeStrandRenderer.class, remap = false)
public abstract class SimulatedRopeRenderMixin {
    @WrapMethod(method = "render")
    private static void bp$throughPortals(SmartBlockEntity be, RopeStrandHolderBehavior ropeHolder, float partialTick,
                                           PoseStack ps, MultiBufferSource buffer, Operation<Void> original) {
        RopeSeamRender.render(be, ropeHolder, () -> original.call(be, ropeHolder, partialTick, ps, buffer));
    }

    @WrapOperation(
        method = "render",
        at = @At(
            value = "INVOKE",
            target = "Ldev/simulated_team/simulated/content/blocks/rope/strand/client/RopeStrandRenderer;buildRenderPoints(FLjava/util/List;)Lit/unimi/dsi/fastutil/objects/ObjectArrayList;"
        )
    )
    private static ObjectArrayList<RopeStrandRenderer.RopeRenderPoint> bp$piece(
        float partialTick, List<ClientRopePoint> inputPoints,
        Operation<ObjectArrayList<RopeStrandRenderer.RopeRenderPoint>> original
    ) {
        return RopeSeamRender.points(() -> original.call(partialTick, inputPoints));
    }
}
