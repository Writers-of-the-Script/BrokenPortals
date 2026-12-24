package dev.dominiklol.brokenportals.impl.mixin.client.features.portal;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.AbstractClientPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(AbstractClientPlayer.class)
public interface AbstractClientPlayerLevelAccessor {
    @Mutable
    @Accessor("clientLevel")
    void bp$setClientLevel(ClientLevel level);
}
