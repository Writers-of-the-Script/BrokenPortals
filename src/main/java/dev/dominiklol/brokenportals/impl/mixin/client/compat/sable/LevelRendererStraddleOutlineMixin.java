package dev.dominiklol.brokenportals.impl.mixin.client.compat.sable;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import kotlin.Pair;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.state.BlockState;
import dev.ryanhcode.sable.sublevel.ClientSubLevel;
import dev.dominiklol.brokenportals.impl.client.compat.sable.StraddlePick;
import dev.dominiklol.brokenportals.impl.client.compat.sable.SubLevelStraddleClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = LevelRenderer.class, priority = 2100)
public abstract class LevelRendererStraddleOutlineMixin {
    @WrapOperation(
        method = "renderLevel",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/LevelRenderer;renderHitOutline(Lcom/mojang/blaze3d/vertex/PoseStack;Lcom/mojang/blaze3d/vertex/VertexConsumer;Lnet/minecraft/world/entity/Entity;DDDLnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;)V"
        )
    )
    private void bp$outlineOnImage(
        LevelRenderer self, PoseStack pose, VertexConsumer consumer, Entity entity, double camX, double camY, double camZ,
        BlockPos pos, BlockState state, Operation<Void> original
    ) {
        Pair<ClientSubLevel, SubLevelStraddleClient.View> onImage = StraddlePick.outlineView(pos);
        if (onImage == null) {
            original.call(self, pose, consumer, entity, camX, camY, camZ, pos, state);
            return;
        }
        SubLevelStraddleClient.drawImage(onImage.getFirst(), onImage.getSecond(),
            () -> original.call(self, pose, consumer, entity, camX, camY, camZ, pos, state));
    }
}
