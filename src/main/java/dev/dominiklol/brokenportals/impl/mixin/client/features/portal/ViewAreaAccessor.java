package dev.dominiklol.brokenportals.impl.mixin.client.features.portal;

import net.minecraft.client.renderer.ViewArea;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.core.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

import javax.annotation.Nullable;

@Mixin(ViewArea.class)
public interface ViewAreaAccessor {
    @Invoker("getRenderSectionAt")
    @Nullable
    SectionRenderDispatcher.RenderSection bp$getRenderSectionAt(BlockPos pos);
}
