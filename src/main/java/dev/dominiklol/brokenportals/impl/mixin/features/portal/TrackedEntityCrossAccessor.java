package dev.dominiklol.brokenportals.impl.mixin.features.portal;

import net.minecraft.server.level.ServerEntity;
import net.minecraft.server.network.ServerPlayerConnection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.Set;

@Mixin(targets = "net.minecraft.server.level.ChunkMap$TrackedEntity")
public interface TrackedEntityCrossAccessor {
    @Accessor("seenBy")
    Set<ServerPlayerConnection> bp$getSeenBy();

    @Accessor("serverEntity")
    ServerEntity bp$getServerEntity();
}
