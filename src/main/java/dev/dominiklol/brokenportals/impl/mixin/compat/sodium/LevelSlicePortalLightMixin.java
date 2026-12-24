package dev.dominiklol.brokenportals.impl.mixin.compat.sodium;

import net.caffeinemc.mods.sodium.client.world.LevelSlice;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.Level;
import dev.dominiklol.brokenportals.impl.client.light.PortalLightLevel;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

@Mixin(value = LevelSlice.class, remap = false)
public abstract class LevelSlicePortalLightMixin implements PortalLightLevel {
    @Shadow
    @Final
    private ClientLevel level;

    @Override
    public Level bp$portalLevel() {
        return level;
    }
}
