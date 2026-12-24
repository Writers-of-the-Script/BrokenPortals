package dev.dominiklol.brokenportals.impl.mixin.client.features.portal;

import dev.dominiklol.brokenportals.impl.client.crossdim.ClientDimensions;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import dev.dominiklol.brokenportals.impl.client.far.FarChunkCacheExt;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = ClientLevel.class, priority = 900)
public abstract class ClientLevelFarUnloadMixin {

    @Inject(method = "shouldTickDeath", at = @At("HEAD"), cancellable = true)
    private void bp$tickPortalEntityDeath(Entity entity, CallbackInfoReturnable<Boolean> cir) {
        ClientLevel self = (ClientLevel) (Object) this;
        ClientDimensions.World remote = ClientDimensions.getCurrent();
        if (remote == null || remote.getClosed() || remote.getLevel() != self || entity.level() != self) return;

        ChunkPos pos = entity.chunkPosition();
        if (self.getChunkSource().getChunk(pos.x, pos.z, ChunkStatus.FULL, false) != null) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "unload", at = @At("HEAD"), cancellable = true)
    private void bp$ignoreStaleUnload(LevelChunk chunk, CallbackInfo ci) {
        ClientLevel self = (ClientLevel) (Object) this;
        if (!(self.getChunkSource() instanceof FarChunkCacheExt ext)) return;
        LevelChunk owner = ext.bp$far().get(chunk.getPos().x, chunk.getPos().z);
        if (owner != null && owner != chunk) {
            chunk.clearAllBlockEntities();
            ci.cancel();
        }
    }
}
