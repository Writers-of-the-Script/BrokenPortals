package dev.dominiklol.brokenportals.impl.mixin.client.features.portal;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(ClientPacketListener.class)
public interface ClientPacketListenerLevelAccessor {
    @Accessor("level")
    ClientLevel bp$getLevel();

    @Accessor("level")
    void bp$setLevel(ClientLevel level);

    @Accessor("serverChunkRadius")
    int bp$getServerChunkRadius();

    @Accessor("serverSimulationDistance")
    int bp$getServerSimulationDistance();
}
