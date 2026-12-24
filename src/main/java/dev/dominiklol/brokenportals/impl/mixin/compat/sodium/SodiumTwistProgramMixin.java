package dev.dominiklol.brokenportals.impl.mixin.compat.sodium;

import dev.dominiklol.brokenportals.impl.client.renderer.PortalGeometryInterpolation;
import net.caffeinemc.mods.sodium.client.render.chunk.ShaderChunkRenderer;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = ShaderChunkRenderer.class, remap = false)
public abstract class SodiumTwistProgramMixin {
    @Inject(method = "begin", at = @At("RETURN"))
    private void bp$twistTerrainProgram(CallbackInfo ci) {
        if (PortalGeometryInterpolation.isActive()) {
            PortalGeometryInterpolation.onSodiumTerrainProgram(GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM));
        }
    }
}
