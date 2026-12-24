package dev.dominiklol.brokenportals.impl.mixin.features.portal;

import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import net.minecraft.server.level.ChunkMap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(ChunkMap.class)
public interface ChunkMapEntitiesAccessor {
    @Accessor("entityMap")
    Int2ObjectMap<?> bp$getEntityMap();
}
