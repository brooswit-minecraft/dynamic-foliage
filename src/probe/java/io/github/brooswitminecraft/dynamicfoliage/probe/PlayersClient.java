package io.github.brooswitminecraft.dynamicfoliage.probe;

import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.common.NeoForge;

/** The client's side of {@link PlayersGroup}: holds the walk key down, and writes what this client sees. */
final class PlayersClient {
    private static final int SETTLE_TICKS = 40, WALK_TICKS = 180;

    private int ticks;
    private int pulledBack;
    private double lastX;
    private double furthest;
    private boolean told;

    static void start() {
        final PlayersClient client = new PlayersClient();
        NeoForge.EVENT_BUS.addListener(ClientTickEvent.Post.class, event -> client.tick(Minecraft.getInstance()));
    }

    private void tick(final Minecraft game) {
        game.options.pauseOnLostFocus = false;
        if (game.player == null || game.level == null || Math.abs(game.player.getY() - PlayersGroup.FLOOR) > 0.6
                || (this.ticks == 0 && Math.abs(game.player.getX() - PlayersGroup.START_X) > 0.1)) {
            return;
        }
        this.ticks++;
        final boolean walks = game.player.getGameProfile().getName().equals(PlayersGroup.WALKER);
        final AbstractClientPlayer walker = walks ? game.player : game.level.players().stream()
                .filter(player -> player.getGameProfile().getName().equals(PlayersGroup.WALKER)).findFirst().orElse(null);
        if (walker == null) {
            return;
        }
        final Vec3 at = walker.position();
        if (at.x < this.lastX - 0.05) {
            this.pulledBack++;
        }
        this.lastX = at.x;
        this.furthest = Math.max(this.furthest, at.x);
        if (walks) {
            game.options.keyUp.setDown(this.ticks > SETTLE_TICKS && this.ticks <= SETTLE_TICKS + WALK_TICKS);
        }
        if (!this.told && this.ticks > SETTLE_TICKS + WALK_TICKS + 40) {
            this.told = true;
            final BlockPos leaf = new BlockPos(PlayersGroup.LEAVES_FROM, 101, 3);
            FoliageProbe.result("client." + game.player.getGameProfile().getName(), String.format(Locale.ROOT,
                    "{\"walkerFurthestX\":%.3f,\"walkerEndX\":%.3f,\"pulledBack\":%d,\"leavesSolid\":%b,\"players\":%d}",
                    this.furthest, at.x, this.pulledBack,
                    !game.level.getBlockState(leaf).getCollisionShape(game.level, leaf).isEmpty(), game.level.players().size()));
        }
    }
}
