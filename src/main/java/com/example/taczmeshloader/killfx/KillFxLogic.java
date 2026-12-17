package com.example.taczmeshloader.killfx;

import com.example.taczmeshloader.charm.CharmLogic;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import javax.annotation.Nullable;
import java.util.Collection;

/**
 * Pure, server-independent atomic inventory and compatibility logic for KillFX cards.
 * Can be exercised directly in headless unit tests without a running {@code MinecraftServer}.
 */
public final class KillFxLogic {

    public static final String TAG_ITEM_KILLFX_ID = "KillFxId";
    public static final String TAG_WEAPON_KILLFX_ID = KillFxRegistry.NBT_KILLFX_OVERRIDE;

    private KillFxLogic() {}

    public enum Result {
        SUCCESS,
        INVALID_WEAPON,
        UNKNOWN_KILLFX,
        INCOMPATIBLE,
        NO_CARD_ITEM,
        NO_EQUIPPED_KILLFX,
        INVENTORY_FULL
    }

    /** Wraps {@link Inventory} with {@code items} (0..35) plus {@code offhand[0]} at slot index 36. */
    public static CharmLogic.SlotInventory playerInventoryWithOffhand(Inventory inv) {
        return new CharmLogic.SlotInventory() {
            @Override
            public int size() {
                return inv.items.size() + inv.offhand.size();
            }

            @Override
            public ItemStack getStack(int slot) {
                int mainSize = inv.items.size();
                return slot < mainSize ? inv.items.get(slot) : inv.offhand.get(slot - mainSize);
            }

            @Override
            public void setStack(int slot, ItemStack stack) {
                int mainSize = inv.items.size();
                if (slot < mainSize) {
                    inv.items.set(slot, stack);
                } else {
                    inv.offhand.set(slot - mainSize, stack);
                }
            }

            @Override
            public int getMaxStackSize(ItemStack stack) {
                return Math.min(inv.getMaxStackSize(), stack.getMaxStackSize());
            }
        };
    }

    @Nullable
    public static ResourceLocation readItemKillFxId(@Nullable ItemStack cardStack) {
        if (cardStack == null || cardStack.isEmpty()) return null;
        CompoundTag tag = cardStack.getTag();
        if (tag == null || !tag.contains(TAG_ITEM_KILLFX_ID, Tag.TAG_STRING)) return null;
        String raw = tag.getString(TAG_ITEM_KILLFX_ID).trim();
        return raw.isEmpty() ? null : ResourceLocation.tryParse(raw);
    }

    @Nullable
    public static String rawWeaponKillFxId(@Nullable ItemStack weaponStack) {
        if (weaponStack == null || weaponStack.isEmpty()) return null;
        CompoundTag tag = weaponStack.getTag();
        if (tag == null || !tag.contains(TAG_WEAPON_KILLFX_ID, Tag.TAG_STRING)) return null;
        String raw = tag.getString(TAG_WEAPON_KILLFX_ID).trim();
        return raw.isEmpty() ? null : raw;
    }

    @Nullable
    public static ResourceLocation readWeaponKillFxId(@Nullable ItemStack weaponStack) {
        String raw = rawWeaponKillFxId(weaponStack);
        return raw == null ? null : ResourceLocation.tryParse(raw);
    }

    public static void writeWeaponKillFxId(ItemStack weaponStack, ResourceLocation killFxId) {
        if (weaponStack == null || weaponStack.isEmpty() || killFxId == null) return;
        weaponStack.getOrCreateTag().putString(TAG_WEAPON_KILLFX_ID, killFxId.toString());
    }

    public static void clearWeaponKillFxId(ItemStack weaponStack) {
        if (weaponStack == null || weaponStack.isEmpty()) return;
        CompoundTag tag = weaponStack.getTag();
        if (tag == null) return;
        tag.remove(TAG_WEAPON_KILLFX_ID);
        if (tag.isEmpty()) {
            weaponStack.setTag(null);
        }
    }

    public static ItemStack createCardStack(Item cardItem, ResourceLocation killFxId, int count) {
        ItemStack stack = new ItemStack(cardItem, Math.max(1, count));
        stack.getOrCreateTag().putString(TAG_ITEM_KILLFX_ID, killFxId.toString());
        return stack;
    }

    public static boolean isCompatible(
            @Nullable KillFxDefinition def,
            @Nullable ResourceLocation weaponId,
            @Nullable String weaponType,
            @Nullable Collection<String> tags
    ) {
        if (def == null) return false;
        return CharmLogic.matchesTagRules(def.compatibleTags, weaponId, weaponType, tags);
    }

    public static Result installOrSwap(
            CharmLogic.SlotInventory inv,
            int weaponSlot,
            Item cardItem,
            ResourceLocation targetId,
            boolean creativeMode
    ) {
        return installOrSwap(inv, weaponSlot, cardItem, targetId, creativeMode, false, -1);
    }

    public static Result installOrSwap(
            CharmLogic.SlotInventory inv,
            int weaponSlot,
            Item cardItem,
            ResourceLocation targetId,
            boolean creativeMode,
            boolean liberatedMode
    ) {
        return installOrSwap(inv, weaponSlot, cardItem, targetId, creativeMode, liberatedMode, -1);
    }

    public static Result installOrSwap(
            CharmLogic.SlotInventory inv,
            int weaponSlot,
            Item cardItem,
            ResourceLocation targetId,
            boolean creativeMode,
            int preferredSrcSlot
    ) {
        return installOrSwap(inv, weaponSlot, cardItem, targetId, creativeMode, false, preferredSrcSlot);
    }

    public static Result installOrSwap(
            CharmLogic.SlotInventory inv,
            int weaponSlot,
            Item cardItem,
            ResourceLocation targetId,
            boolean creativeMode,
            boolean liberatedMode,
            int preferredSrcSlot
    ) {
        if (inv == null || cardItem == null || weaponSlot < 0 || weaponSlot >= inv.size()) {
            return Result.INVALID_WEAPON;
        }
        if (targetId == null) {
            return Result.UNKNOWN_KILLFX;
        }
        ItemStack weaponStack = inv.getStack(weaponSlot);
        if (weaponStack == null || weaponStack.isEmpty()) {
            return Result.INVALID_WEAPON;
        }

        ResourceLocation oldId = readWeaponKillFxId(weaponStack);
        if (targetId.equals(oldId)) {
            return Result.SUCCESS;
        }

        if (liberatedMode) {
            writeWeaponKillFxId(weaponStack, targetId);
            inv.setStack(weaponSlot, weaponStack);
            return Result.SUCCESS;
        }

        int srcSlot = findCardSlot(inv, cardItem, targetId, weaponSlot, preferredSrcSlot);
        if (srcSlot < 0) {
            if (!creativeMode) {
                return Result.NO_CARD_ITEM;
            }
            if (oldId != null) {
                ItemStack oldStack = createCardStack(cardItem, oldId, 1);
                if (!containsCard(inv, cardItem, oldId)) {
                    CharmLogic.tryAddToInventory(inv, oldStack);
                }
            }
            writeWeaponKillFxId(weaponStack, targetId);
            inv.setStack(weaponSlot, weaponStack);
            return Result.SUCCESS;
        }

        ItemStack origSrc = inv.getStack(srcSlot).copy();
        if (origSrc.getCount() <= 1) {
            inv.setStack(srcSlot, ItemStack.EMPTY);
        } else {
            ItemStack shrunk = origSrc.copy();
            shrunk.setCount(origSrc.getCount() - 1);
            inv.setStack(srcSlot, shrunk);
        }

        if (oldId != null) {
            ItemStack oldStack = createCardStack(cardItem, oldId, 1);
            if (!CharmLogic.tryAddToInventory(inv, oldStack)) {
                if (!creativeMode) {
                    inv.setStack(srcSlot, origSrc);
                    return Result.INVENTORY_FULL;
                }
            }
        }

        writeWeaponKillFxId(weaponStack, targetId);
        inv.setStack(weaponSlot, weaponStack);
        return Result.SUCCESS;
    }

    public static Result uninstall(
            CharmLogic.SlotInventory inv,
            int weaponSlot,
            Item cardItem,
            boolean creativeMode
    ) {
        return uninstall(inv, weaponSlot, cardItem, creativeMode, false);
    }

    public static Result uninstall(
            CharmLogic.SlotInventory inv,
            int weaponSlot,
            Item cardItem,
            boolean creativeMode,
            boolean liberatedMode
    ) {
        if (inv == null || cardItem == null || weaponSlot < 0 || weaponSlot >= inv.size()) {
            return Result.INVALID_WEAPON;
        }
        ItemStack weaponStack = inv.getStack(weaponSlot);
        if (weaponStack == null || weaponStack.isEmpty()) {
            return Result.INVALID_WEAPON;
        }

        ResourceLocation oldId = readWeaponKillFxId(weaponStack);
        if (oldId == null) {
            return Result.NO_EQUIPPED_KILLFX;
        }

        if (liberatedMode) {
            clearWeaponKillFxId(weaponStack);
            inv.setStack(weaponSlot, weaponStack);
            return Result.SUCCESS;
        }

        ItemStack oldStack = createCardStack(cardItem, oldId, 1);
        if (!creativeMode) {
            if (!CharmLogic.tryAddToInventory(inv, oldStack)) {
                return Result.INVENTORY_FULL;
            }
        } else if (!containsCard(inv, cardItem, oldId)) {
            CharmLogic.tryAddToInventory(inv, oldStack);
        }

        clearWeaponKillFxId(weaponStack);
        inv.setStack(weaponSlot, weaponStack);
        return Result.SUCCESS;
    }

    private static int findCardSlot(
            CharmLogic.SlotInventory inv,
            Item cardItem,
            ResourceLocation killFxId,
            int skipSlot,
            int preferredSlot
    ) {
        if (preferredSlot >= 0 && preferredSlot < inv.size() && preferredSlot != skipSlot) {
            ItemStack s = inv.getStack(preferredSlot);
            if (s != null && !s.isEmpty() && s.is(cardItem) && killFxId.equals(readItemKillFxId(s))) {
                return preferredSlot;
            }
        }
        for (int i = 0; i < inv.size(); i++) {
            if (i == skipSlot) continue;
            ItemStack s = inv.getStack(i);
            if (s != null && !s.isEmpty() && s.is(cardItem) && killFxId.equals(readItemKillFxId(s))) {
                return i;
            }
        }
        return -1;
    }

    private static boolean containsCard(CharmLogic.SlotInventory inv, Item cardItem, ResourceLocation killFxId) {
        return findCardSlot(inv, cardItem, killFxId, -1, -1) >= 0;
    }
}
