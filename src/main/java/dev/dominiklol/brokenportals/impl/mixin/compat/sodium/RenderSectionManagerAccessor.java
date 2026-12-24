package dev.dominiklol.brokenportals.impl.mixin.compat.sodium;

import it.unimi.dsi.fastutil.longs.Long2ReferenceMap;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSection;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSectionManager;
import net.caffeinemc.mods.sodium.client.render.chunk.lists.SectionCollector;
import net.caffeinemc.mods.sodium.client.render.chunk.lists.SortedRenderLists;
import net.caffeinemc.mods.sodium.client.render.chunk.translucent_sorting.SortBehavior;
import net.caffeinemc.mods.sodium.client.render.chunk.tree.RemovableMultiForest;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(value = RenderSectionManager.class, remap = false)
public interface RenderSectionManagerAccessor {
    @Accessor("renderLists")
    void bp$setRenderLists(SortedRenderLists lists);

    @Accessor("sortBehavior")
    SortBehavior bp$getSortBehavior();

    @Accessor("lastUpdatedFrame")
    int bp$getLastUpdatedFrame();

    @Accessor("renderableSectionTree")
    RemovableMultiForest bp$getRenderableSectionTree();

    @Accessor("sectionByPosition")
    Long2ReferenceMap<RenderSection> bp$getSectionByPosition();

    @Accessor("renderDistance")
    int bp$getRenderDistance();

    @Accessor("sectionCollector")
    void bp$setSectionCollector(SectionCollector collector);

    @Accessor("lastSectionCollector")
    void bp$setLastSectionCollector(SectionCollector collector);
}

