package dev.dominiklol.brokenportals.impl.mixin.features.portal;

import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.PlayerChunkSender;
import net.minecraft.world.level.ChunkPos;
import dev.dominiklol.brokenportals.impl.crossdim.SeamlessDimServer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(PlayerChunkSender.class)
public abstract class PlayerChunkSenderSeamlessMixin {
    @Shadow @Final private LongSet pendingChunks;

    @Inject(method = "dropChunk", at = @At("HEAD"), cancellable = true)
    private void bp$keepForSeamlessSwitch(ServerPlayer player, ChunkPos pos, CallbackInfo ci) {
        if (this.pendingChunks.contains(pos.toLong())) return;
        if (SeamlessDimServer.keepChunk(player, pos)) ci.cancel();
    }
}
