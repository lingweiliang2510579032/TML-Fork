package com.example.taczmeshloader.bow;

import com.tacz.guns.api.item.IAmmo;
import com.tacz.guns.api.item.IAmmoBox;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.api.item.builder.AmmoItemBuilder;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Strict single-ammo-type inventory counter and consumer for data-driven multi-ammo charge weapons.
 * Supports both TaCZ {@link IAmmo} stacks and {@link IAmmoBox} containers without ever mixing types.
 */
public final class ChargeWeaponAmmoHelper {

    public static final String TAG_RECOVER_USED = "TmlRecoverUsed";
    public static final String TAG_RECOVER_MAX = "TmlRecoverMax";

    /**
     * Result of consuming up to N rounds of one ammo type, recording whether consumption was
     * backed by infinite supply (Creative / Creative Ammo Box) and the prior recovery wear count
     * of each consumed arrow (ordered highest wear first).
     */
    public record ConsumedBatch(boolean infinite, int[] usedCounts) {
        public int consumed() {
            return usedCounts.length;
        }
    }

    private ChargeWeaponAmmoHelper() {}

    public static int getRecoverUsed(@Nullable ItemStack stack) {
        if (stack == null || stack.isEmpty() || stack.getTag() == null) return 0;
        return Math.max(0, stack.getTag().getInt(TAG_RECOVER_USED));
    }

    public static int getRecoverMax(@Nullable ItemStack stack) {
        if (stack == null || stack.isEmpty() || stack.getTag() == null) return 0;
        return Math.max(0, stack.getTag().getInt(TAG_RECOVER_MAX));
    }

    public static int countAmmo(Player player, ResourceLocation ammoId) {
        if (player == null || ammoId == null) return 0;
        if (player.getAbilities().instabuild) return 9999;
        Inventory inv = player.getInventory();
        int total = 0;
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (s.isEmpty()) continue;
            if (s.getItem() instanceof IAmmoBox box) {
                if (box.isAllTypeCreative(s)) return 9999;
                if (ammoId.equals(box.getAmmoId(s))) {
                    if (box.isCreative(s)) return 9999;
                    total += Math.max(0, box.getAmmoCount(s));
                }
            } else {
                IAmmo ammo = IAmmo.getIAmmoOrNull(s);
                if (ammo != null && ammoId.equals(ammo.getAmmoId(s))) {
                    total += s.getCount();
                }
            }
        }
        return total;
    }

    public static int countDistinctAvailableTypes(Player player, ChargeWeaponConfig cfg) {
        if (player == null || cfg == null) return 0;
        if (player.getAbilities().instabuild) return cfg.ammoTypes.size();
        int distinct = 0;
        for (ChargeWeaponConfig.AmmoSpec spec : cfg.ammoTypes) {
            if (countAmmo(player, spec.id) > 0) distinct++;
        }
        return distinct;
    }

    public static boolean hasInfiniteAmmo(Player player, ResourceLocation ammoId) {
        if (player == null || ammoId == null) return false;
        if (player.getAbilities().instabuild) return true;
        Inventory inv = player.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (!s.isEmpty() && s.getItem() instanceof IAmmoBox box) {
                if (box.isAllTypeCreative(s) || (box.isCreative(s) && ammoId.equals(box.getAmmoId(s)))) {
                    return true;
                }
            }
        }
        return false;
    }

    public static ItemStack createAmmoStack(ResourceLocation ammoId, int count) {
        return createAmmoStack(ammoId, count, 0, 0);
    }

    public static ItemStack createAmmoStack(ResourceLocation ammoId, int count, int recoverUsed, int maxRecoverCount) {
        ItemStack stack = AmmoItemBuilder.create().setId(ammoId).setCount(Math.max(1, count)).build();
        if (!stack.isEmpty() && recoverUsed > 0 && maxRecoverCount > 0) {
            CompoundTag tag = stack.getOrCreateTag();
            tag.putInt(TAG_RECOVER_USED, Math.min(recoverUsed, maxRecoverCount));
            tag.putInt(TAG_RECOVER_MAX, maxRecoverCount);
        }
        return stack;
    }

    /**
     * Inserts recovered ammo into the player's inventory. Returns {@code false} if the inventory is
     * completely full (so the arrow remains stuck in place). If the player is holding an empty
     * compatible charge weapon, automatically re-nocks the recovered arrow type.
     */
    public static boolean giveRecoveredAmmo(ServerPlayer player, ResourceLocation ammoId, int count) {
        return giveRecoveredAmmo(player, ammoId, count, 0, 0);
    }

    public static boolean giveRecoveredAmmo(ServerPlayer player, ResourceLocation ammoId, int count,
                                            int recoverUsed, int maxRecoverCount) {
        if (player == null || ammoId == null || count <= 0) return false;
        ItemStack stack = createAmmoStack(ammoId, count, recoverUsed, maxRecoverCount);
        if (stack.isEmpty()) return false;
        boolean added = player.getInventory().add(stack);
        if (!added && stack.getCount() == count) {
            return false;
        }
        if (!stack.isEmpty()) {
            player.drop(stack, false);
        }
        ItemStack held = player.getMainHandItem();
        ChargeWeaponConfig cfg = ChargeWeaponConfig.of(held);
        if (cfg != null && cfg.ammoById.containsKey(ammoId)) {
            IGun gun = IGun.getIGunOrNull(held);
            if (gun != null && gun.getCurrentAmmoCount(held) <= 0) {
                cfg.writeActiveAmmo(held, ammoId);
                gun.setCurrentAmmoCount(held, 1);
            }
        }
        player.getInventory().setChanged();
        player.containerMenu.broadcastChanges();
        return true;
    }

    /**
     * Strictly consumes up to {@code requested} rounds of {@code ammoId} ONLY.
     * Never pulls from any other ammo type.
     */
    public static int consumeAmmo(Player player, ResourceLocation ammoId, int requested) {
        return consumeAmmoDetailed(player, ammoId, requested).consumed();
    }

    /**
     * Strictly consumes up to {@code requested} rounds of {@code ammoId} ONLY, consuming worn
     * recovered stacks (highest {@link #TAG_RECOVER_USED} first) before fresh stacks and non-creative
     * ammo boxes, and returns each consumed arrow's prior recovery count.
     */
    public static ConsumedBatch consumeAmmoDetailed(Player player, ResourceLocation ammoId, int requested) {
        if (player == null || ammoId == null || requested <= 0) {
            return new ConsumedBatch(false, new int[0]);
        }
        if (hasInfiniteAmmo(player, ammoId)) {
            return new ConsumedBatch(true, new int[requested]);
        }

        Inventory inv = player.getInventory();
        List<Integer> ammoSlots = new ArrayList<>();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (s.isEmpty()) continue;
            IAmmo ammo = IAmmo.getIAmmoOrNull(s);
            if (ammo != null && ammoId.equals(ammo.getAmmoId(s))) {
                ammoSlots.add(i);
            }
        }
        // Prefer consuming most-worn arrows first so recovered stacks cycle out cleanly
        ammoSlots.sort((a, b) -> {
            int cmp = Integer.compare(getRecoverUsed(inv.getItem(b)), getRecoverUsed(inv.getItem(a)));
            return cmp != 0 ? cmp : Integer.compare(a, b);
        });

        int[] takenUsed = new int[requested];
        int taken = 0;
        // Pass 1: consume from regular ammo stacks (worn first, then fresh)
        for (int slotIdx : ammoSlots) {
            if (taken >= requested) break;
            ItemStack s = inv.getItem(slotIdx);
            if (s.isEmpty()) continue;
            int used = getRecoverUsed(s);
            int take = Math.min(requested - taken, s.getCount());
            s.shrink(take);
            for (int k = 0; k < take; k++) {
                takenUsed[taken++] = used;
            }
        }
        // Pass 2: consume from matching non-creative ammo boxes (fresh arrows, used = 0)
        for (int i = 0; i < inv.getContainerSize() && taken < requested; i++) {
            ItemStack s = inv.getItem(i);
            if (s.isEmpty()) continue;
            if (s.getItem() instanceof IAmmoBox box && ammoId.equals(box.getAmmoId(s))) {
                int have = Math.max(0, box.getAmmoCount(s));
                if (have > 0) {
                    int take = Math.min(requested - taken, have);
                    box.setAmmoCount(s, have - take);
                    for (int k = 0; k < take; k++) {
                        takenUsed[taken++] = 0;
                    }
                }
            }
        }
        if (taken > 0) {
            inv.setChanged();
            player.containerMenu.broadcastChanges();
        }
        int[] result = (taken == requested) ? takenUsed : Arrays.copyOf(takenUsed, taken);
        return new ConsumedBatch(false, result);
    }

    @Nullable
    public static ChargeWeaponConfig.AmmoSpec findFirstAvailable(Player player, ChargeWeaponConfig cfg) {
        if (player == null || cfg == null || cfg.ammoTypes.isEmpty()) return null;
        if (player.getAbilities().instabuild) return cfg.ammoTypes.get(0);
        for (ChargeWeaponConfig.AmmoSpec spec : cfg.ammoTypes) {
            if (countAmmo(player, spec.id) > 0) return spec;
        }
        return null;
    }

    @Nullable
    public static ChargeWeaponConfig.AmmoSpec findNextAvailable(Player player, ChargeWeaponConfig cfg,
                                                                @Nullable ResourceLocation currentId) {
        if (player == null || cfg == null || cfg.ammoTypes.isEmpty()) return null;
        int n = cfg.ammoTypes.size();
        int curIdx = -1;
        if (currentId != null) {
            for (int i = 0; i < n; i++) {
                if (cfg.ammoTypes.get(i).id.equals(currentId)) {
                    curIdx = i;
                    break;
                }
            }
        }
        boolean creative = player.getAbilities().instabuild;
        for (int step = 1; step <= n; step++) {
            ChargeWeaponConfig.AmmoSpec cand = cfg.ammoTypes.get((curIdx + step) % n);
            if (creative || countAmmo(player, cand.id) > 0) {
                return cand;
            }
        }
        return null;
    }
}
