package dev.dominiklol.brokenportals.impl.mixin.features.portal;

import com.mojang.blaze3d.vertex.PoseStack;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.*;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(LevelRenderer.class)
public interface LevelRendererAccessor {
    @Accessor("renderBuffers")
    RenderBuffers bp$getRenderBuffers();

    @Accessor("visibleSections")
    ObjectArrayList<SectionRenderDispatcher.RenderSection> bp$VisibleSections();

    @Mutable
    @Accessor("visibleSections")
    void bp$SetVisibleSections(ObjectArrayList<SectionRenderDispatcher.RenderSection> sections);

    @Accessor("viewArea")
    ViewArea bp$ViewArea();

    @Invoker("renderSectionLayer")
    void bp$RenderSectionLayer(
        RenderType renderType,
        double x,
        double y,
        double z,
        Matrix4f frustumMatrix,
        Matrix4f projectionMatrix
    );

    @Nullable
    @Accessor("transparencyChain")
    PostChain bp$getTransparencyChain();

    @Invoker("renderSnowAndRain")
    void bp$renderSnowAndRain(LightTexture lightTexture, float partialTick, double camX, double camY, double camZ);

    @Invoker("renderWorldBorder")
    void bp$renderWorldBorder(Camera camera);

    @Invoker("renderDebug")
    void bp$renderDebug(PoseStack poseStack, MultiBufferSource buffer, Camera camera);

    @Accessor("ticks")
    int bp$ticks();
}
