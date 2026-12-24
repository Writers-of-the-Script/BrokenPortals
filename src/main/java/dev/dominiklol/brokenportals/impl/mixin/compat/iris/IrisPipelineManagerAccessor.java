package dev.dominiklol.brokenportals.impl.mixin.compat.iris;

import net.irisshaders.iris.pipeline.PipelineManager;
import net.irisshaders.iris.pipeline.WorldRenderingPipeline;
import net.irisshaders.iris.shaderpack.materialmap.NamespacedId;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.function.Function;

@Mixin(value = PipelineManager.class, remap = false)
public interface IrisPipelineManagerAccessor {
    @Accessor("pipelineFactory")
    Function<NamespacedId, WorldRenderingPipeline> bp$getPipelineFactory();
}
