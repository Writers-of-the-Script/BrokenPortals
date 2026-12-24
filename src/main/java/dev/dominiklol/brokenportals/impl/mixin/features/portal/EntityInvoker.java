package dev.dominiklol.brokenportals.impl.mixin.features.portal;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(Entity.class)
public interface EntityInvoker {
    @Invoker("setLevel")
    void bp$setLevel(Level level);

    @Invoker("unsetRemoved")
    void bp$unsetRemoved();
}
