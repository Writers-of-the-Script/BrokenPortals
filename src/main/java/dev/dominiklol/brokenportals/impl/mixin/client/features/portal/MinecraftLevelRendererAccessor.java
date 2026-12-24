package dev.dominiklol.brokenportals.impl.mixin.client.features.portal;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(Minecraft.class)
public interface MinecraftLevelRendererAccessor {
    @Mutable
    @Accessor("levelRenderer")
    void bp$setLevelRenderer(LevelRenderer renderer);
}
