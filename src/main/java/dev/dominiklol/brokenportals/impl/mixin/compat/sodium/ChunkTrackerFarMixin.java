package dev.dominiklol.brokenportals.impl.mixin.compat.sodium;

import net.caffeinemc.mods.sodium.client.render.chunk.map.ChunkTracker;
import net.minecraft.client.multiplayer.ClientLevel;
import dev.dominiklol.brokenportals.impl.client.compat.sodium.SodiumTrackers;
import dev.dominiklol.brokenportals.impl.client.far.FarChunkCacheExt;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = ChunkTracker.class, remap = false)
public abstract class ChunkTrackerFarMixin {
    @Shadow
    public abstract void onChunkStatusAdded(int x, int z, int flags);

    @Unique
    private boolean bp$restoring;

    @Inject(method = "onChunkStatusRemoved", at = @At("RETURN"))
    private void bp$keepFarChunks(int x, int z, int flags, CallbackInfo ci) {
        if (this.bp$restoring) return;
        ClientLevel level = SodiumTrackers.levelOf((ChunkTracker) (Object) this);
        if (level == null || !(level.getChunkSource() instanceof FarChunkCacheExt ext)) return;
        if (ext.bp$far().get(x, z) == null) return;
        this.bp$restoring = true;
        try {
            this.onChunkStatusAdded(x, z, 3);
        } finally {
            this.bp$restoring = false;
        }
    }
}