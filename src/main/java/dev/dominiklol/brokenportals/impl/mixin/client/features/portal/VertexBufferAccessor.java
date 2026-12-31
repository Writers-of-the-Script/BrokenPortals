package dev.dominiklol.brokenportals.impl.mixin.client.features.portal;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(VertexBuffer.class)
public interface VertexBufferAccessor {
    @Accessor("indexBufferId")
    int bp$getIndexBufferId();

    @Accessor("indexCount")
    int bp$getIndexCount();

    @Accessor("indexType")
    VertexFormat.IndexType bp$getIndexType();

    @Nullable
    @Accessor("sequentialIndices")
    RenderSystem.AutoStorageIndexBuffer bp$getSequentialIndices();
}
