package dev.dominiklol.brokenportals.impl.mixin.compat.sodium;

import net.caffeinemc.mods.sodium.client.render.chunk.RenderSection;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSectionManager;
import net.caffeinemc.mods.sodium.client.render.chunk.TaskQueueType;
import dev.dominiklol.brokenportals.impl.client.compat.sodium.PortalTaskHolder;
import dev.dominiklol.brokenportals.impl.client.compat.sodium.SodiumPortalTasks;
import org.jetbrains.annotations.NotNull;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.ArrayDeque;
import java.util.Map;

@Mixin(value = RenderSectionManager.class, remap = false)
public abstract class RenderSectionManagerMixin implements PortalTaskHolder {
    @Shadow
    private Map<TaskQueueType, ArrayDeque<RenderSection>> taskLists;

    @Unique
    private final SodiumPortalTasks bp$portalTasks = new SodiumPortalTasks();

    @Override
    public @NotNull SodiumPortalTasks bp$portalTasks() {
        return bp$portalTasks;
    }

    @Inject(method = "updateChunks", at = @At("HEAD"))
    private void bp$queuePortalBuilds(boolean updateImmediately, CallbackInfo ci) {
        bp$portalTasks.drainInto(this.taskLists);
    }
}

