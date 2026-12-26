package packprobe;

import com.google.gson.Gson;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.common.NeoForge;

/** Test only: holds the forward key when told to, and writes where this client sees every player. */
@Mod(value = "packprobe", dist = Dist.CLIENT)
public final class PackProbe {
    private static final Path ORDER = Path.of("order.txt");
    private int ticks;
    private int walking;
    private int open;
    private boolean ready;

    public PackProbe() {
        NeoForge.EVENT_BUS.addListener(this::tick);
    }

    private void tick(ClientTickEvent.Post event) {
        Minecraft game = Minecraft.getInstance();
        if (game.level == null || game.player == null) {
            return;
        }
        ticks++;
        // Immersive Vehicles greets a new player with a screen; close it as a player would.
        open = game.screen != null && game.screen.getClass().getName().startsWith("mcinterface") ? open + 1 : 0;
        if (open == 40) {
            game.setScreen(null);
        }
        try {
            if (!ready) {
                if (ticks < 100 || game.levelRenderer.countRenderedSections() < 4) {
                    return;
                }
                ready = true;
                Files.writeString(Path.of("mods.json"), new Gson().toJson(ModList.get().getMods().stream().map(mod -> mod.getModId()).sorted().toList()));
            }
            if (ticks % 5 == 0) {
                StringBuilder lines = new StringBuilder();
                for (AbstractClientPlayer player : game.level.players()) {
                    lines.append(String.format(Locale.ROOT, "%d,%s,%.3f,%.3f,%.3f%n", ticks, player.getGameProfile().getName(), player.getZ(), player.getX(), player.getY()));
                }
                Files.writeString(Path.of("seen.csv"), lines, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
                if (Files.exists(ORDER)) {
                    String[] order = Files.readString(ORDER).trim().split(" ");
                    Files.delete(ORDER);
                    if (order[0].equals("quit")) {
                        game.stop();
                        return;
                    }
                    walking = Integer.parseInt(order[1]);
                }
            }
        } catch (IOException error) {
            throw new IllegalStateException(error);
        }
        if (walking > 0) {
            game.options.keyUp.setDown(--walking > 0);
        }
    }
}
