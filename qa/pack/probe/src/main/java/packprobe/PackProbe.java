package packprobe;

import com.google.gson.Gson;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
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
    private int anvil;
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
                    if (order[0].equals("anvil")) {
                        BlockPos pos = new BlockPos(Integer.parseInt(order[1]), Integer.parseInt(order[2]), Integer.parseInt(order[3]));
                        game.gameMode.useItemOn(game.player, InteractionHand.MAIN_HAND, new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false));
                        anvil = 1;
                        return;
                    }
                    walking = Integer.parseInt(order[1]);
                }
            }
            if (anvil > 0) {
                anvil(game);
            }
        } catch (IOException error) {
            throw new IllegalStateException(error);
        }
        if (walking > 0) {
            game.options.keyUp.setDown(--walking > 0);
        }
    }

    /** The clicks of somebody at an anvil: boots in, book in, take what comes out, close. */
    private void anvil(Minecraft game) throws IOException {
        anvil++;
        if (!(game.player.containerMenu instanceof AnvilMenu menu)) {
            if (anvil > 200) {
                Files.writeString(Path.of("anvil.txt"), "no anvil opened, but " + game.screen);
                anvil = 0;
            }
            return;
        }
        if (anvil == 60) {
            click(game, menu, 30); // the first slot of the bar at the bottom
        } else if (anvil == 80) {
            click(game, menu, 3); // the first slot of the bag
        } else if (anvil == 120) {
            Files.writeString(Path.of("anvil.tmp"), "costs " + menu.getCost() + " levels, screen " + game.screen.getClass().getSimpleName()
                    + ", makes " + menu.getSlot(2).getItem().getComponents().get(net.minecraft.core.component.DataComponents.ENCHANTMENTS));
            click(game, menu, 2);
        } else if (anvil == 150) {
            game.player.closeContainer();
            Files.move(Path.of("anvil.tmp"), Path.of("anvil.txt"));
            anvil = 0;
        }
    }

    private static void click(Minecraft game, AnvilMenu menu, int slot) {
        game.gameMode.handleInventoryMouseClick(menu.containerId, slot, 0, ClickType.QUICK_MOVE, game.player);
    }
}
