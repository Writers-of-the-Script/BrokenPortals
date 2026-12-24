package dev.dominiklol.brokenportals.impl.mixin.client.features.portal;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.dominiklol.brokenportals.impl.action.PortalMotions;
import dev.dominiklol.brokenportals.impl.client.handling.PortalBuilderClient;
import dev.dominiklol.brokenportals.impl.client.handling.ActionBuilderClient;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.GameRenderer;
import net.thebrokenscript.brokencore.api.network.PacketSender;
import net.thebrokenscript.brokencore.impl.compat.immersivePtl.ImmPtlCompat;
import dev.dominiklol.brokenportals.impl.server.PortalTeleport;
import dev.dominiklol.brokenportals.impl.client.renderer.PortalRenderer;
import dev.dominiklol.brokenportals.impl.registry.BPPackets;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
public abstract class GameRendererPortalMixin {
    @Shadow
    public abstract Camera getMainCamera();

    @WrapOperation(
        method = "render",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/gui/Gui;render(Lnet/minecraft/client/gui/GuiGraphics;Lnet/minecraft/client/DeltaTracker;)V"
        )
    )
    private void bp$renderBuilderGuide(Gui gui, GuiGraphics graphics, DeltaTracker deltaTracker, Operation<Void> original) {
        original.call(gui, graphics, deltaTracker);
        PortalBuilderClient.renderGuide(graphics);
        ActionBuilderClient.renderGuide(graphics);
    }

    @Inject(
        method = "renderLevel",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/LevelRenderer;renderLevel(Lnet/minecraft/client/DeltaTracker;ZLnet/minecraft/client/Camera;Lnet/minecraft/client/renderer/GameRenderer;Lnet/minecraft/client/renderer/LightTexture;Lorg/joml/Matrix4f;Lorg/joml/Matrix4f;)V",
            shift = At.Shift.AFTER
        )
    )
    private void bp$flushPortalComposites(DeltaTracker deltaTracker, CallbackInfo ci) {
        PortalRenderer.flushDeferredComposites();
    }

    @Inject(method = "renderLevel", at = @At("HEAD"))
    private void bp$frameTeleport(DeltaTracker deltaTracker, CallbackInfo ci) {
        if (ImmPtlCompat.isRenderingPortal()) return;

        float partialTick = deltaTracker.getGameTimeDeltaPartialTick(true);
        PortalMotions.clientFrame(partialTick);

        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null) return;
        PortalTeleport.clientFrame(player, this.getMainCamera(), partialTick, request -> {
            PacketSender.INSTANCE.sendToServer(BPPackets.PORTAL_TELEPORT_PACKET.of(request));
            return kotlin.Unit.INSTANCE;
        });
    }
}
