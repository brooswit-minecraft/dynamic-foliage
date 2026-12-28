package io.github.brooswitminecraft.dynamicfoliage;

import com.mojang.logging.LogUtils;
import io.github.brooswitminecraft.dynamicfoliage.sable.FoliageDrag;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.event.config.ModConfigEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.TagsUpdatedEvent;
import org.slf4j.Logger;

@Mod(DynamicFoliage.MOD_ID)
public final class DynamicFoliage {
    public static final String MOD_ID = "dynamicfoliage";
    public static final Logger LOGGER = LogUtils.getLogger();

    public DynamicFoliage(final IEventBus modBus, final ModContainer container) {
        // A server setting is sent to every client that joins, so both sides agree on what is solid.
        container.registerConfig(ModConfig.Type.SERVER, FoliageSettings.SPEC);
        modBus.addListener(ModConfigEvent.Loading.class, event -> settingsChanged(event, false));
        modBus.addListener(ModConfigEvent.Reloading.class, event -> settingsChanged(event, false));
        modBus.addListener(ModConfigEvent.Unloading.class, event -> settingsChanged(event, true));

        NeoForge.EVENT_BUS.addListener(TagsUpdatedEvent.class, event -> FoliageBlocks.refresh());
        FoliageDrag.register(NeoForge.EVENT_BUS);
        io.github.brooswitminecraft.dynamicfoliage.litter.LeafLitter.register(modBus, NeoForge.EVENT_BUS);
    }

    private static void settingsChanged(final ModConfigEvent event, final boolean unloading) {
        if (event.getConfig().getSpec() == FoliageSettings.SPEC) {
            FoliageSettings.update(unloading);
            FoliageBlocks.refresh();
        }
    }
}
