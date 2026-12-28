package io.github.brooswitminecraft.dynamicfoliage.probe;

import java.util.List;
import java.util.Locale;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;

/**
 * Two real clients on one server. One of them walks into a wall of leaves with a stone wall behind it;
 * the other stands beside the path and looks on. Each client writes down what it sees, see
 * {@link PlayersClient}. This side holds where the server says they are.
 */
final class PlayersGroup implements FoliageProbe.Group {
    static final String WALKER = "Walker", WATCHER = "Watcher";
    static final double START_X = 2.5, WALK_Z = 3.5, FLOOR = 100.0;
    static final int LEAVES_FROM = 6, LEAVES_TO = 9, STONE_AT = 16;
    private static final int WALK_TICKS = 260;

    private int phase;
    private int ticks;
    private double furthest;
    private int through = -1;

    @Override
    public boolean before(final ServerLevel level) {
        this.ticks++;
        final List<ServerPlayer> players = level.players();
        switch (this.phase) {
            case 0 -> {
                Ground.keepLoaded(level, -16, -16, 31, 31);
                this.next();
            }
            case 1 -> {
                if (Ground.loaded(level, -16, -16, 31, 31)) {
                    Ground.fill(level, 0, 99, 0, 20, 99, 10, Ground.STONE);
                    Ground.fill(level, 0, 100, 0, 20, 104, 0, Blocks.GLASS.defaultBlockState());
                    Ground.fill(level, 0, 100, 10, 20, 104, 10, Blocks.GLASS.defaultBlockState());
                    Ground.fill(level, LEAVES_FROM, 100, 1, LEAVES_TO, 104, 9, Ground.LEAVES);
                    Ground.fill(level, STONE_AT, 100, 1, STONE_AT, 104, 9, Ground.STONE);
                    FoliageProbe.LOGGER.info("[PROBE] READY");
                    this.next();
                }
            }
            case 2 -> {
                if (players.size() == 2 && this.ticks > 100) {
                    for (final ServerPlayer player : players) {
                        player.setGameMode(GameType.ADVENTURE);
                        final boolean walks = player.getGameProfile().getName().equals(WALKER);
                        player.teleportTo(level, START_X, FLOOR, walks ? WALK_Z : 7.5, -90.0F, 0.0F);
                    }
                    this.next();
                }
            }
            case 3 -> {
                final ServerPlayer walker = players.stream().filter(p -> p.getGameProfile().getName().equals(WALKER)).findFirst().orElse(null);
                if (walker == null || players.size() != 2) {
                    throw new IllegalStateException("A player left during the walk");
                }
                this.furthest = Math.max(this.furthest, walker.getX());
                if (this.through < 0 && walker.getX() > LEAVES_TO + 1.5) {
                    this.through = this.ticks;
                }
                if (this.ticks >= WALK_TICKS) {
                    FoliageProbe.result("players", String.format(Locale.ROOT,
                            "{\"count\":%d,\"furthestX\":%.3f,\"endX\":%.3f,\"endY\":%.3f,\"throughAtTick\":%d,\"health\":%.1f}",
                            players.size(), this.furthest, walker.getX(), walker.getY(), this.through, walker.getHealth()));
                    this.next();
                }
            }
            // The clients write their own lines a little after they stop walking.
            case 4 -> {
                return this.ticks > 100;
            }
            default -> throw new IllegalStateException();
        }
        return false;
    }

    private void next() {
        this.phase++;
        this.ticks = 0;
    }
}
