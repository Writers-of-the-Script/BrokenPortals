package dev.dominiklol.brokenportals.impl.mixin.client.features.portal;

import dev.dominiklol.brokenportals.impl.ClientMixin;
import net.minecraft.world.entity.projectile.AbstractArrow;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@ClientMixin
@Mixin(AbstractArrow.class)
public interface AbstractArrowAccessor {
    @Accessor("inGround")
    void bp$setInGround(boolean value);
}
