package dev.dominiklol.brokenportals.impl.mixin.client.compat.sable.crossdim;

import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import dev.dominiklol.brokenportals.impl.client.compat.sable.CrossDimShipRender;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LevelRenderer.class)
public abstract class LevelRendererCrossDimShipMixin {
    @Shadow
    @Nullable
    private ClientLevel level;

    @Inject(
        method = "renderSectionLayer",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/ShaderInstance;clear()V")
    )
    private void bp$crossDimShips(RenderType layer, double x, double y, double z, Matrix4f modelView, Matrix4f projection,
                                   CallbackInfo ci, @Local ShaderInstance shader) {
        CrossDimShipRender.afterLayer(this.level, layer, shader, x, y, z, modelView, projection);
    }
}
