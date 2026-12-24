package dev.dominiklol.brokenportals.impl.mixin.client.features.portal;

import com.mojang.blaze3d.vertex.VertexBuffer;
import net.minecraft.client.CloudStatus;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import javax.annotation.Nullable;

@Mixin(LevelRenderer.class)
public interface LevelRendererCloudAccessor {
    @Accessor("cloudBuffer") @Nullable
    VertexBuffer bp$getCloudBuffer();
    @Accessor("cloudBuffer") void bp$setCloudBuffer(@Nullable VertexBuffer buffer);

    @Accessor("prevCloudX") int bp$getPrevCloudX();
    @Accessor("prevCloudX") void bp$setPrevCloudX(int v);
    @Accessor("prevCloudY") int bp$getPrevCloudY();
    @Accessor("prevCloudY") void bp$setPrevCloudY(int v);
    @Accessor("prevCloudZ") int bp$getPrevCloudZ();
    @Accessor("prevCloudZ") void bp$setPrevCloudZ(int v);

    @Accessor("prevCloudColor") Vec3 bp$getPrevCloudColor();
    @Accessor("prevCloudColor") void bp$setPrevCloudColor(Vec3 v);

    @Accessor("prevCloudsType") @Nullable CloudStatus bp$getPrevCloudsType();
    @Accessor("prevCloudsType") void bp$setPrevCloudsType(@Nullable CloudStatus v);

    @Accessor("generateClouds") boolean bp$getGenerateClouds();
    @Accessor("generateClouds") void bp$setGenerateClouds(boolean v);
}
