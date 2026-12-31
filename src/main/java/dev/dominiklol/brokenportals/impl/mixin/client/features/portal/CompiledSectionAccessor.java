package dev.dominiklol.brokenportals.impl.mixin.client.features.portal;

import com.mojang.blaze3d.vertex.MeshData;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(SectionRenderDispatcher.CompiledSection.class)
public interface CompiledSectionAccessor {
    @Nullable
    @Accessor("transparencyState")
    MeshData.SortState bp$getTransparencyState();
}
