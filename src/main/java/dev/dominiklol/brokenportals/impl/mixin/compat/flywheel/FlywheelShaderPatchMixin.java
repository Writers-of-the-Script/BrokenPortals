package dev.dominiklol.brokenportals.impl.mixin.compat.flywheel;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.engine_room.flywheel.backend.glsl.LoadResult;
import net.minecraft.resources.ResourceLocation;
import dev.dominiklol.brokenportals.impl.client.compat.flywheel.FlywheelShaderPatch;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.function.Function;

@Mixin(targets = "dev.engine_room.flywheel.backend.glsl.ShaderSources$SourceFinder", remap = false)
public abstract class FlywheelShaderPatchMixin {
    @WrapOperation(
        method = "readResource",
        at = @At(
            value = "INVOKE",
            target = "Ldev/engine_room/flywheel/backend/glsl/SourceFile;parse(Ljava/util/function/Function;Lnet/minecraft/resources/ResourceLocation;Ljava/lang/String;)Ldev/engine_room/flywheel/backend/glsl/LoadResult;"
        )
    )
    private LoadResult bp$patch(
        Function<ResourceLocation, LoadResult> sourceFinder, ResourceLocation name, String stringSource, Operation<LoadResult> original
    ) {
        return original.call(sourceFinder, name, FlywheelShaderPatch.patch(name, stringSource));
    }
}
