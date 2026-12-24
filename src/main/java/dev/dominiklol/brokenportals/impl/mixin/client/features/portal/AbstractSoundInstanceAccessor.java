package dev.dominiklol.brokenportals.impl.mixin.client.features.portal;

import net.minecraft.client.resources.sounds.AbstractSoundInstance;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(AbstractSoundInstance.class)
public interface AbstractSoundInstanceAccessor {
    @Accessor("x") void bp$setX(double x);
    @Accessor("y") void bp$setY(double y);
    @Accessor("z") void bp$setZ(double z);
}

