package com.example.taczmeshloader.killicon;

import com.example.taczmeshloader.charm.CharmLogic;
import com.example.taczmeshloader.killfx.KillFxLogic;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import javax.annotation.Nullable;
import java.util.Collection;

/**
 * Pure, server-independent atomic inventory and compatibility logic for HUD Kill Icon cards.
 * Kept cleanly independent of {@link KillFxLogic} ({@code TmlKillFxId}).
 */
public final class KillIconLogic {

    public static final String TAG_ITEM_KILLICON_ID = "KillIconId";
    public static final String TAG_WEAPON_KILLICON_ID = KillIconRegistry.NBT_KILLICON_OVERRIDE;

    private KillIconLogic() {}

    public enum Result {
        SUCCESS,
        INVALID_WEAPON,
        UNKNOWN_KILLICON,
        INCOMPATIBLE,
        NO_CARD_ITEM,
        NO_EQUIPPED_KILLICON,
        INVENTORY_FULL
    }

    public static CharmLogic.SlotInventory playerInventoryWithOffhand(Inventory inv) {
        return KillFxLogic.playerInventoryWithOffhand(inv);
    }

    @Nullable
    public static ResourceLocation readItemKillIconId(@Nullable ItemStack cardStack) {
        if (cardStack == null || cardStack.isEmpty()) return null;
        CompoundTag tag = cardStack.getTag();
        if (tag == null || !tag.contains(TAG_ITEM_KILLICON_ID, Tag.TAG_STRING)) return null;
        String raw = tag.getString(TAG_ITEM_KILLICON_ID).trim();
        return raw.isEmpty() ? null : ResourceLocation.tryParse(raw);
    }

    @Nullable
    public static String rawWeaponKillIconId(@Nullable ItemStack weaponStack) {
        if (weaponStack == null || weaponStack.isEmpty()) return null;
        CompoundTag tag = weaponStack.getTag();
        if (tag == null || !tag.contains(TAG_WEAPON_KILLICON_ID, Tag.TAG_STRING)) return null;
        String raw = tag.getString(TAG_WEAPON_KILLICON_ID).trim();
        return raw.isEmpty() ? null : raw;
    }

    @Nullable
    public static ResourceLocation readWeaponKillIconId(@Nullable ItemStack weaponStack) {
        String raw = rawWeaponKillIconId(weaponStack);
        return raw == null ? null : ResourceLocation.tryParse(raw);
    }

    public static void writeWeaponKillIconId(ItemStack weaponStack, ResourceLocation killIconId) {
        if (weaponStack == null || weaponStack.isEmpty() || killIconId == null) return;
        weaponStack.getOrCreateTag().putString(TAG_WEAPON_KILLICON_ID, killIconId.toString());
    }

    public static void clearWeaponKillIconId(ItemStack weaponStack) {
        if (weaponStack == null || weaponStack.isEmpty()) return;
        CompoundTag tag = weaponStack.getTag();
        if (tag == null) return;
        tag.remove(TAG_WEAPON_KILLICON_ID);
        if (tag.isEmpty()) {
            weaponStack.setTag(null);
        }
    }

    public static ItemStack createCardStack(Item cardItem, ResourceLocation killIconId, int count) {
        ItemStack stack = new ItemStack(cardItem, Math.max(1, count));
        stack.getOrCreateTag().putString(TAG_ITEM_KILLICON_ID, killIconId.toString());
        return stack;
    }

    public static boolean isCompatible(
            @Nullable KillIconDefinition def,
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
            return Result.UNKNOWN_KILLICON;
        }
        ItemStack weaponStack = inv.getStack(weaponSlot);
        if (weaponStack == null || weaponStack.isEmpty()) {
            return Result.INVALID_WEAPON;
        }

        ResourceLocation oldId = readWeaponKillIconId(weaponStack);
        if (targetId.equals(oldId)) {
            return Result.SUCCESS;
        }

        if (liberatedMode) {
            writeWeaponKillIconId(weaponStack, targetId);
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
            writeWeaponKillIconId(weaponStack, targetId);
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

        writeWeaponKillIconId(weaponStack, targetId);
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

        ResourceLocation oldId = readWeaponKillIconId(weaponStack);
        if (oldId == null) {
            return Result.NO_EQUIPPED_KILLICON;
        }

        if (liberatedMode) {
            clearWeaponKillIconId(weaponStack);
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

        clearWeaponKillIconId(weaponStack);
        inv.setStack(weaponSlot, weaponStack);
        return Result.SUCCESS;
    }

    private static int findCardSlot(
            CharmLogic.SlotInventory inv,
            Item cardItem,
            ResourceLocation killIconId,
            int skipSlot,
            int preferredSlot
    ) {
        if (preferredSlot >= 0 && preferredSlot < inv.size() && preferredSlot != skipSlot) {
            ItemStack s = inv.getStack(preferredSlot);
            if (s != null && !s.isEmpty() && s.is(cardItem) && killIconId.equals(readItemKillIconId(s))) {
                return preferredSlot;
            }
        }
        for (int i = 0; i < inv.size(); i++) {
            if (i == skipSlot) continue;
            ItemStack s = inv.getStack(i);
            if (s != null && !s.isEmpty() && s.is(cardItem) && killIconId.equals(readItemKillIconId(s))) {
                return i;
            }
        }
        return -1;
    }

    private static boolean containsCard(CharmLogic.SlotInventory inv, Item cardItem, ResourceLocation killIconId) {
        return findCardSlot(inv, cardItem, killIconId, -1, -1) >= 0;
    }
}
