package io.github.brooswitminecraft.dynamicfoliage;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.EntityCollisionContext;
import net.minecraft.world.phys.shapes.Shapes;

/**
 * The boots enchantment that lets its wearer stand on leaves. It has the name Passable Foliage gave its own one, because
 * the game drops an enchantment from every item of an old world when no mod knows its name any more. Only the name is
 * shared. It is in none of the lists that hand out enchantments, so this mod brings no new ones into a world.
 */
public final class LeafWalker {
    public static final ResourceKey<Enchantment> KEY = ResourceKey.create(Registries.ENCHANTMENT,
            ResourceLocation.fromNamespaceAndPath("passablefoliage", "leaf_walker"));
    /** Whoever has fallen further than this, in blocks, goes through, and the leaves break the fall. */
    private static final float HOLDS_UP_TO = 4.0F;

    private LeafWalker() {
    }

    /**
     * True for a wearer who is above the block, isn't sneaking and doesn't come down in a long fall. From the side and
     * from below, foliage stays open.
     */
    public static boolean standsOn(final BlockPos pos, final CollisionContext context) {
        return context instanceof final EntityCollisionContext who
                && who.getEntity() instanceof final LivingEntity wearer
                && context.isAbove(Shapes.block(), pos, false)
                && !context.isDescending()
                && wearer.fallDistance <= HOLDS_UP_TO
                && wears(wearer);
    }

    private static boolean wears(final LivingEntity wearer) {
        final ItemEnchantments onBoots = wearer.getItemBySlot(EquipmentSlot.FEET)
                .getOrDefault(DataComponents.ENCHANTMENTS, ItemEnchantments.EMPTY);
        for (final Holder<Enchantment> enchantment : onBoots.keySet()) {
            if (enchantment.is(KEY)) {
                return true;
            }
        }
        return false;
    }
}
