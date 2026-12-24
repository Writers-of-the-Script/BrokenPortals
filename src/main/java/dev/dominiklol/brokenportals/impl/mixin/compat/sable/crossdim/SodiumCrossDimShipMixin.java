package dev.dominiklol.brokenportals.impl.mixin.compat.sable.crossdim;

import net.caffeinemc.mods.sodium.client.render.chunk.ChunkRenderMatrices;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.RenderType;
import dev.dominiklol.brokenportals.impl.client.compat.sable.CrossDimShipRender;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(targets = "net.caffeinemc.mods.sodium.client.render.SodiumWorldRenderer", remap = false)
public abstract class SodiumCrossDimShipMixin {
    @Shadow
    private ClientLevel level;

    @Inject(method = "drawChunkLayer", at = @At("TAIL"), require = 0)
    private void bp$crossDimShips(RenderType renderLayer, ChunkRenderMatrices matrices, double x, double y, double z, CallbackInfo ci) {
        CrossDimShipRender.afterSodiumLayer(
            this.level, renderLayer, new Matrix4f(matrices.modelView()), new Matrix4f(matrices.projection()), x, y, z
        );
    }
}
