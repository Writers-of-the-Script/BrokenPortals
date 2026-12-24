package dev.dominiklol.brokenportals.impl.mixin.client.features.portal;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.state.BlockState;
import dev.dominiklol.brokenportals.impl.client.light.PortalLight;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(LevelRenderer.class)
public abstract class LevelRendererPortalLightMixin {
    @ModifyReturnValue(
        method = "getLightColor(Lnet/minecraft/world/level/BlockAndTintGetter;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/core/BlockPos;)I",
        at = @At("RETURN")
    )
    private static int bp$portalLight(int packed, BlockAndTintGetter level, BlockState state, BlockPos pos) {
        return PortalLight.apply(level, pos, packed);
    }
}
