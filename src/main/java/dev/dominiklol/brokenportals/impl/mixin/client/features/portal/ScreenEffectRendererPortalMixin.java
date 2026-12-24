package dev.dominiklol.brokenportals.impl.mixin.client.features.portal;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.ScreenEffectRenderer;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import dev.dominiklol.brokenportals.impl.phys.PortalCollision;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ScreenEffectRenderer.class)
public abstract class ScreenEffectRendererPortalMixin {
    @Inject(method = "renderTex", at = @At("HEAD"), cancellable = true)
    private static void bp$noOverlayInPortal(TextureAtlasSprite texture, PoseStack poseStack, CallbackInfo ci) {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player != null && PortalCollision.inOpening(player)) ci.cancel();
    }
}

