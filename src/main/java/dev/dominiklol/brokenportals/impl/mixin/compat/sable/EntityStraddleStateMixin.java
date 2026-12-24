package dev.dominiklol.brokenportals.impl.mixin.compat.sable;

import net.minecraft.world.entity.Entity;
import dev.dominiklol.brokenportals.impl.compat.sable.StraddleEntityExt;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(Entity.class)
public abstract class EntityStraddleStateMixin implements StraddleEntityExt {
    @Unique private Object bp$straddleTrack;
    @Unique private Object bp$straddleRider;

    @Override
    public Object bp$getStraddleTrack() {
        return bp$straddleTrack;
    }

    @Override
    public void bp$setStraddleTrack(Object track) {
        bp$straddleTrack = track;
    }

    @Override
    public Object bp$getStraddleRider() {
        return bp$straddleRider;
    }

    @Override
    public void bp$setStraddleRider(Object rider) {
        bp$straddleRider = rider;
    }
}
