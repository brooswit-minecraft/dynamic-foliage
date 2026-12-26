package io.github.brooswitminecraft.dynamicfoliage.probe;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Husk;
import net.minecraft.world.entity.projectile.Arrow;
import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.MultifaceBlock;
import net.minecraft.world.level.pathfinder.PathComputationType;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import org.joml.Vector3d;

/** Bodies, creatures and block rules, each in leaves and beside leaves. */
final class CheckGroup implements FoliageProbe.Group {
    private static final int TOP = 112, BOTTOM = 80, START_Y = 108;
    private static final int RECORD_TICKS = 30, REST_TICKS = 60, CREATURE_TICKS = 120;
    private static final int X0 = -16, X1 = 47, Z0 = -16, Z1 = 511;
    private static final int BOOTS_Z = 26 * 16;

    private final List<Lane> flying = new ArrayList<>();
    private final List<Lane> resting = new ArrayList<>();
    private final Map<String, Entity> creatures = new LinkedHashMap<>();
    private int phase;
    private int ticks;
    private long landBefore;
    private int chunksBefore;

    private Lane fly(final int lane, final String name, final double speed, final double yaw) {
        final Lane added = new Lane(name, new Vector3d(0.0, START_Y, lane * 16.0), new Vector3d(speed, 0.0, 0.0), new Vector3d(),
                yaw, new Vector3d(1.5, 0.75, 1.0), 1000.0);
        this.flying.add(added);
        return added;
    }

    @Override
    public boolean before(final ServerLevel level) {
        this.ticks++;
        switch (this.phase) {
            case 0 -> {
                level.getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING).set(false, level.getServer());
                Ground.keepLoaded(level, X0, Z0, X1, Z1);
                this.next();
            }
            case 1 -> {
                if (Ground.loaded(level, X0, Z0, X1, Z1)) {
                    this.build(level);
                    this.next();
                } else if (this.ticks > 1200) {
                    throw new IllegalStateException("The test land never loaded");
                }
            }
            case 2 -> {
                if (this.ticks > 40) {
                    this.landBefore = this.land(level);
                    this.chunksBefore = level.getChunkSource().getLoadedChunksCount();
                    this.flying.forEach(lane -> lane.add(level));
                    this.resting.forEach(lane -> lane.add(level));
                    this.next();
                }
            }
            case 3 -> {
                if (this.flying.stream().allMatch(Lane::ready) && this.resting.stream().allMatch(Lane::ready)) {
                    this.flying.forEach(lane -> lane.launch(level));
                    this.resting.forEach(lane -> lane.launch(level));
                    this.next();
                } else if (this.ticks > 200) {
                    throw new IllegalStateException("The bodies never became active");
                }
            }
            case 4 -> {
                if (this.ticks <= RECORD_TICKS) {
                    this.flying.forEach(Lane::record);
                }
                this.resting.forEach(Lane::record);
                if (this.ticks >= REST_TICKS) {
                    this.flying.forEach(lane -> lane.finish(level));
                    this.resting.forEach(lane -> lane.finish(level));
                    this.rules(level);
                    this.release(level);
                    this.next();
                }
            }
            case 5 -> {
                if (this.ticks >= CREATURE_TICKS) {
                    this.creatures.forEach((name, entity) -> FoliageProbe.result("creature." + name, String.format(java.util.Locale.ROOT,
                            "{\"y\":%.3f,\"x\":%.3f,\"alive\":%b,\"health\":%.2f}", entity.getY() - 100.0, entity.getX(),
                            entity.isAlive(), entity instanceof final LivingEntity living ? living.getHealth() : 0.0F)));
                    FoliageProbe.result("land", "{\"same\":" + (this.land(level) == this.landBefore)
                            + ",\"chunksBefore\":" + this.chunksBefore
                            + ",\"chunksAfter\":" + level.getChunkSource().getLoadedChunksCount() + "}");
                    return true;
                }
            }
            default -> throw new IllegalStateException();
        }
        return false;
    }

    private void next() {
        this.phase++;
        this.ticks = 0;
    }

    private long land(final ServerLevel level) {
        return Ground.fingerprint(level, 2, BOTTOM, -8, 40, TOP, 13 * 16 + 8);
    }

    private void leaves(final ServerLevel level, final int lane, final int x0, final int x1, final int z0, final int z1) {
        Ground.fill(level, x0, BOTTOM, lane * 16 + z0, x1, TOP, lane * 16 + z1, Ground.LEAVES);
    }

    private void build(final ServerLevel level) {
        this.fly(0, "air", 10.0, 0.0);
        this.fly(1, "leaves", 10.0, 0.0);
        this.leaves(level, 1, 3, 24, -5, 4);
        this.fly(2, "beside", 10.0, 0.0);
        this.leaves(level, 2, 3, 24, 2, 5);
        // North is towards lower z. Travelling to higher x, that is on the left.
        this.fly(3, "left", 10.0, 0.0);
        this.leaves(level, 3, 3, 24, -5, -1);
        this.fly(4, "right", 10.0, 0.0);
        this.leaves(level, 4, 3, 24, 0, 4);
        this.fly(5, "airTurned", 10.0, 0.6);
        this.fly(6, "leftTurned", 10.0, 0.6);
        this.leaves(level, 6, 3, 24, -5, -1);
        this.fly(7, "trunk", 10.0, 0.0);
        Ground.fill(level, 5, BOTTOM, 7 * 16 - 5, 6, TOP, 7 * 16 + 4, Ground.LOG);
        this.fly(8, "thin", 10.0, 0.0);
        this.leaves(level, 8, 4, 5, -5, 4);
        this.fly(9, "airFast", 40.0, 0.0);
        this.fly(10, "leavesFast", 40.0, 0.0);
        this.leaves(level, 10, 3, 40, -5, 4);
        this.flying.add(new Lane("airSpin", new Vector3d(8.0, START_Y, 11 * 16.0), new Vector3d(), new Vector3d(0.0, 3.0, 0.0), 0.0,
                new Vector3d(1.5, 0.75, 1.0), 1000.0));
        this.flying.add(new Lane("leavesSpin", new Vector3d(8.0, START_Y, 12 * 16.0), new Vector3d(), new Vector3d(0.0, 3.0, 0.0), 0.0,
                new Vector3d(1.5, 0.75, 1.0), 1000.0));
        this.leaves(level, 12, 3, 24, -5, 4);

        // Standing on stone: in the open, inside leaves, and dropped onto a roof of leaves.
        final String[] names = {"restAir", "restLeaves", "dropAir", "dropLeaves"};
        for (int i = 0; i < names.length; i++) {
            final int z = (14 + i) * 16;
            Ground.fill(level, 0, 99, z - 5, 12, 99, z + 5, Ground.STONE);
            if (i == 1) {
                Ground.fill(level, 1, 100, z - 4, 11, 104, z + 4, Ground.LEAVES);
            } else if (i == 3) {
                Ground.fill(level, 1, 103, z - 4, 11, 104, z + 4, Ground.LEAVES);
            }
            this.resting.add(new Lane(names[i], new Vector3d(6.0, i < 2 ? 100.76 : 107.0, z), new Vector3d(), new Vector3d(), 0.0,
                    new Vector3d(1.5, 0.75, 1.0), 1000.0));
        }

        // Shafts for creatures: a stone floor at 99, and a roof of leaves, of glass or of nothing over it.
        for (int i = 0; i < 12; i++) {
            final int z = 20 * 16 + i * 8;
            Ground.fill(level, 0, 99, z, 2, 125, z + 2, Blocks.GLASS.defaultBlockState());
            Ground.fill(level, 1, 100, z + 1, 1, 125, z + 1, Blocks.AIR.defaultBlockState());
            if (i % 3 == 0) {
                Ground.fill(level, 1, 103, z + 1, 1, 106, z + 1, Ground.LEAVES);
            } else if (i % 3 == 1) {
                Ground.fill(level, 1, 103, z + 1, 1, 103, z + 1, Blocks.GLASS.defaultBlockState());
            }
        }
        // Three more shafts with a roof of leaves, for boots that stand on leaves.
        for (int i = 0; i < 3; i++) {
            final int z = BOOTS_Z + i * 8;
            Ground.fill(level, 0, 99, z, 2, 125, z + 2, Blocks.GLASS.defaultBlockState());
            Ground.fill(level, 1, 100, z + 1, 1, 125, z + 1, Blocks.AIR.defaultBlockState());
            Ground.fill(level, 1, 103, z + 1, 1, 106, z + 1, Ground.LEAVES);
        }
        // A wall of leaves with a stone wall behind it, for arrows and for looking through.
        Ground.fill(level, 6, 100, 28 * 16, 6, 104, 28 * 16 + 4, Ground.LEAVES);
        Ground.fill(level, 12, 98, 28 * 16, 12, 104, 28 * 16 + 4, Ground.STONE);
        Ground.fill(level, 0, 99, 28 * 16, 12, 99, 28 * 16 + 4, Ground.STONE);
        // A channel with water at one end and a block of leaves in it.
        Ground.fill(level, 0, 99, 30 * 16, 8, 101, 30 * 16 + 2, Ground.STONE);
        Ground.fill(level, 1, 100, 30 * 16 + 1, 7, 101, 30 * 16 + 1, Blocks.AIR.defaultBlockState());
        Ground.fill(level, 3, 100, 30 * 16 + 1, 3, 101, 30 * 16 + 1, Ground.LEAVES);
        level.setBlockAndUpdate(new BlockPos(1, 100, 30 * 16 + 1), Blocks.WATER.defaultBlockState());
    }

    /** What the game's own rules say about a block of leaves. */
    private void rules(final ServerLevel level) {
        final BlockPos leaf = new BlockPos(6, 104, 28 * 16 + 2);
        final var state = level.getBlockState(leaf);
        FoliageProbe.result("rules", "{\"isLeaves\":" + state.is(Blocks.OAK_LEAVES)
                + ",\"collision\":" + !state.getCollisionShape(level, leaf).isEmpty()
                + ",\"outline\":" + !state.getShape(level, leaf).isEmpty()
                + ",\"logCollision\":" + !Ground.LOG.getCollisionShape(level, leaf).isEmpty()
                + ",\"fullCube\":" + state.isCollisionShapeFullBlock(level, leaf)
                + ",\"suffocates\":" + state.isSuffocating(level, leaf)
                + ",\"snowStays\":" + Blocks.SNOW.defaultBlockState().canSurvive(level, leaf.above())
                + ",\"vineHolds\":" + MultifaceBlock.canAttachTo(level, Direction.EAST, leaf, state)
                + ",\"sturdyTop\":" + state.isFaceSturdy(level, leaf, Direction.UP)
                + ",\"walkThroughForMobs\":" + state.isPathfindable(PathComputationType.LAND)
                + ",\"light\":" + state.getLightBlock(level, leaf)
                + ",\"spawnOn\":" + state.isValidSpawn(level, leaf, EntityType.ZOMBIE)
                + ",\"waterBehindLeaves\":" + !level.getFluidState(new BlockPos(4, 100, 30 * 16 + 1)).isEmpty() + "}");
    }

    private <T extends Entity> T spawn(final ServerLevel level, final String name, final T entity, final double x, final double y, final double z) {
        entity.moveTo(x, y, z, 0.0F, 0.0F);
        level.addFreshEntity(entity);
        this.creatures.put(name, entity);
        return entity;
    }

    private void release(final ServerLevel level) {
        final String[] roofs = {"Leaves", "Glass", "Open"};
        for (int i = 0; i < 12; i++) {
            final double x = 1.5, z = 20 * 16 + i * 8 + 1.5;
            final String roof = roofs[i % 3];
            switch (i / 3) {
                case 0 -> this.spawn(level, "pig" + roof, EntityType.PIG.create(level), x, 109.0, z);
                case 1 -> this.spawn(level, "item" + roof, new ItemEntity(level, x, 110.0, z, new ItemStack(Items.STONE)), x, 110.0, z)
                        .setDeltaMovement(Vec3.ZERO);
                case 2 -> this.creatures.put("sand" + roof, FallingBlockEntity.fall(level, new BlockPos(1, 110, 20 * 16 + i * 8 + 1),
                        Blocks.SAND.defaultBlockState()));
                default -> this.spawn(level, "zombie" + roof, EntityType.HUSK.create(level), x, 110.0, z).setSilent(true);
            }
        }

        // Without the mod the game knows no such enchantment, and these are plain boots.
        final ItemStack boots = new ItemStack(Items.IRON_BOOTS);
        level.registryAccess().registryOrThrow(Registries.ENCHANTMENT)
                .getHolder(ResourceLocation.fromNamespaceAndPath("passablefoliage", "leaf_walker"))
                .ifPresent(enchantment -> boots.enchant(enchantment, 1));
        for (int i = 0; i < 3; i++) {
            final Husk wearer = this.spawn(level, i == 0 ? "boots" : i == 1 ? "bootsSneaking" : "bootsLongFall",
                    EntityType.HUSK.create(level), 1.5, i == 2 ? 123.0 : 110.0, BOOTS_Z + i * 8 + 1.5);
            wearer.setSilent(true);
            wearer.setItemSlot(EquipmentSlot.FEET, boots.copy());
            wearer.setShiftKeyDown(i == 1);
        }
        this.standing(level, boots);
        this.anvil(level);

        final double z = 28 * 16 + 2.5;
        final Arrow arrow = this.spawn(level, "arrow", new Arrow(level, 2.0, 103.0, z, new ItemStack(Items.ARROW), null), 2.0, 103.0, z);
        arrow.shoot(1.0, 0.0, 0.0, 2.0F, 0.0F);
        final LivingEntity near = this.spawn(level, "standNear", EntityType.ARMOR_STAND.create(level), 4.0, 100.0, z);
        final LivingEntity far = this.spawn(level, "standFar", EntityType.ARMOR_STAND.create(level), 9.0, 100.0, z);
        FoliageProbe.result("sight", "{\"throughLeaves\":" + near.hasLineOfSight(far)
                + ",\"blastThroughLeaves\":" + Explosion.getSeenPercent(new Vec3(9.0, 101.0, z), near)
                + ",\"blastInTheOpen\":" + Explosion.getSeenPercent(new Vec3(5.5, 101.0, z), near) + "}");
    }

    /** An old book put on boots at a real anvil. Without the mod the book is a blank one. */
    private void anvil(final ServerLevel level) {
        final BlockPos pos = new BlockPos(9, 100, 28 * 16 + 1);
        level.setBlockAndUpdate(pos, Blocks.ANVIL.defaultBlockState());
        final var player = FakePlayerFactory.getMinecraft(level);
        player.setPos(9.5, 100.0, pos.getZ() + 2.5);
        player.setExperienceLevels(30);
        final var menu = (AnvilMenu) level.getBlockState(pos).getMenuProvider(level, pos).createMenu(1, player.getInventory(), player);
        final ItemStack book = new ItemStack(Items.ENCHANTED_BOOK);
        level.registryAccess().registryOrThrow(Registries.ENCHANTMENT)
                .getHolder(ResourceLocation.fromNamespaceAndPath("passablefoliage", "leaf_walker"))
                .ifPresent(enchantment -> book.enchant(enchantment, 1));
        menu.getSlot(AnvilMenu.INPUT_SLOT).set(new ItemStack(Items.IRON_BOOTS));
        menu.getSlot(AnvilMenu.ADDITIONAL_SLOT).set(book);
        final int cost = menu.getCost();
        menu.clicked(AnvilMenu.RESULT_SLOT, 0, ClickType.PICKUP, player);
        final ItemStack made = menu.getCarried();
        FoliageProbe.result("anvil", "{\"made\":\"" + made + "\",\"enchantments\":\"" + made.getEnchantments().keySet().stream()
                .map(Holder::getRegisteredName).toList() + "\",\"cost\":" + cost + ",\"levelsLeft\":" + player.experienceLevel
                + ",\"bookLeft\":" + menu.getSlot(AnvilMenu.ADDITIONAL_SLOT).hasItem() + "}");
        level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
    }

    /** Whether a leaf block is solid for somebody above it, beside it and below it. */
    private void standing(final ServerLevel level, final ItemStack boots) {
        final BlockPos leaf = new BlockPos(6, 104, 28 * 16 + 2);
        final Husk somebody = EntityType.HUSK.create(level);
        final StringBuilder line = new StringBuilder("{\"enchanted\":" + boots.isEnchanted());
        for (final boolean wearing : new boolean[] {true, false}) {
            somebody.setItemSlot(EquipmentSlot.FEET, wearing ? boots.copy() : ItemStack.EMPTY);
            for (final double feet : new double[] {105.0, 104.0, 102.0}) {
                somebody.setPos(6.5, feet, leaf.getZ() + 0.5);
                line.append(",\"").append(wearing ? "boots" : "bare").append(feet == 105.0 ? "Above" : feet == 104.0 ? "Beside" : "Below")
                        .append("\":").append(!level.getBlockState(leaf).getCollisionShape(level, leaf, CollisionContext.of(somebody)).isEmpty());
            }
        }
        FoliageProbe.result("standing", line.append('}').toString());
    }
}
