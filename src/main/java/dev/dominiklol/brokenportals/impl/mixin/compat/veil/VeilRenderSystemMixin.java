package dev.dominiklol.brokenportals.impl.mixin.compat.veil;

import foundry.veil.Veil;
import foundry.veil.api.client.render.VeilRenderSystem;
import foundry.veil.api.client.render.shader.program.ShaderProgram;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.resources.ResourceLocation;
import dev.dominiklol.brokenportals.impl.phys.PortalCollision;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(VeilRenderSystem.class)
public class VeilRenderSystemMixin {
    @Unique
    private static final ResourceLocation BLIT_SCREEN_EFFECT_SHADER = Veil.veilPath("core/blit_screen_effect");

    @Inject(
        method = "setShader(Lnet/minecraft/resources/ResourceLocation;)Lfoundry/veil/api/client/render/shader/program/ShaderProgram;",
        at = @At("HEAD"),
        cancellable = true)
    private static void pt$noOverlay(ResourceLocation shader, CallbackInfoReturnable<ShaderProgram> cir) {
        LocalPlayer player = Minecraft.getInstance().player;
        if (shader.equals(BLIT_SCREEN_EFFECT_SHADER) && player != null && PortalCollision.inOpening(player)) {
            cir.setReturnValue(null);
        }
    }

}
