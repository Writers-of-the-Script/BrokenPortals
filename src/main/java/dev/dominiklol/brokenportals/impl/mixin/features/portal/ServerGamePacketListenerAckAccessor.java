package dev.dominiklol.brokenportals.impl.mixin.features.portal;

import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(ServerGamePacketListenerImpl.class)
public interface ServerGamePacketListenerAckAccessor {
    @Accessor("ackBlockChangesUpTo") int bp$getAckBlockChangesUpTo();
    @Accessor("ackBlockChangesUpTo") void bp$setAckBlockChangesUpTo(int value);
}
