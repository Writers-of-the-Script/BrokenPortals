package dev.dominiklol.brokenportals.impl.mixin.compat.sodium;

import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import net.caffeinemc.mods.sodium.client.render.chunk.map.ChunkTracker;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(value = ChunkTracker.class, remap = false)
public interface ChunkTrackerAccessor {
    @Accessor("chunkStatus")
    Long2IntOpenHashMap bp$getChunkStatus();
}