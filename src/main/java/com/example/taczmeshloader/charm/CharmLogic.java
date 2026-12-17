package com.example.taczmeshloader.charm;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import javax.annotation.Nullable;
import java.util.Collection;
import java.util.Locale;

/**
 * Pure, server-independent atomic inventory and compatibility logic for weapon charms.
 * Can be exercised directly in unit tests without a running {@code MinecraftServer}.
 */
public final class CharmLogic {

    public static final String TAG_ITEM_CHARM_ID = "CharmId";
    public static final String TAG_GUN_CHARM_ID = "TmlCharmId";

    private CharmLogic() {}

    public enum Result {
        SUCCESS,
        INVALID_GUN,
        UNKNOWN_CHARM,
        INCOMPATIBLE,
        NO_CHARM_ITEM,
        NO_EQUIPPED_CHARM,
        INVENTORY_FULL
    }

    /** Minimal main-inventory slot abstraction for zero-server testing and live {@link Inventory}. */
    public interface SlotInventory {
        int size();
        ItemStack getStack(int slot);
        void setStack(int slot, ItemStack stack);
        default int getMaxStackSize(ItemStack stack) {
            return stack.getMaxStackSize();
        }
    }

    public static SlotInventory fromPlayerInventory(Inventory inv) {
        return new SlotInventory() {
            @Override
            public int size() {
                return inv.items.size();
            }

            @Override
            public ItemStack getStack(int slot) {
                return inv.items.get(slot);
            }

            @Override
            public void setStack(int slot, ItemStack stack) {
                inv.items.set(slot, stack);
            }

            @Override
            public int getMaxStackSize(ItemStack stack) {
                return Math.min(inv.getMaxStackSize(), stack.getMaxStackSize());
            }
        };
    }

    public static SlotInventory arrayInventory(ItemStack[] slots, int invMaxStackSize) {
        return new SlotInventory() {
            @Override
            public int size() {
                return slots.length;
            }

            @Override
            public ItemStack getStack(int slot) {
                return slots[slot];
            }

            @Override
            public void setStack(int slot, ItemStack stack) {
                slots[slot] = stack;
            }

            @Override
            public int getMaxStackSize(ItemStack stack) {
                return Math.min(invMaxStackSize, stack.getMaxStackSize());
            }
        };
    }

    @Nullable
    public static ResourceLocation readItemCharmId(@Nullable ItemStack charmStack) {
        if (charmStack == null || charmStack.isEmpty()) return null;
        CompoundTag tag = charmStack.getTag();
        if (tag == null || !tag.contains(TAG_ITEM_CHARM_ID, Tag.TAG_STRING)) return null;
        String raw = tag.getString(TAG_ITEM_CHARM_ID).trim();
        return raw.isEmpty() ? null : ResourceLocation.tryParse(raw);
    }

    @Nullable
    public static String rawGunCharmId(@Nullable ItemStack gunStack) {
        if (gunStack == null || gunStack.isEmpty()) return null;
        CompoundTag tag = gunStack.getTag();
        if (tag == null || !tag.contains(TAG_GUN_CHARM_ID, Tag.TAG_STRING)) return null;
        String raw = tag.getString(TAG_GUN_CHARM_ID).trim();
        return raw.isEmpty() ? null : raw;
    }

    @Nullable
    public static ResourceLocation readGunCharmId(@Nullable ItemStack gunStack) {
        String raw = rawGunCharmId(gunStack);
        return raw == null ? null : ResourceLocation.tryParse(raw);
    }

    public static void writeGunCharmId(ItemStack gunStack, ResourceLocation charmId) {
        if (gunStack == null || gunStack.isEmpty() || charmId == null) return;
        gunStack.getOrCreateTag().putString(TAG_GUN_CHARM_ID, charmId.toString());
    }

    public static boolean hasGunCharm(@Nullable ItemStack gunStack) {
        return rawGunCharmId(gunStack) != null || BrainlayersCharmCompat.hasGunExternalCharm(gunStack);
    }

    public static void clearGunCharmId(ItemStack gunStack) {
        if (gunStack == null || gunStack.isEmpty()) return;
        CompoundTag tag = gunStack.getTag();
        if (tag == null) return;
        tag.remove(TAG_GUN_CHARM_ID);
        tag.remove(BrainlayersCharmCompat.TAG_GUN_CHARM_ITEM);
        tag.remove(CharmTransform.TAG_GUN_CHARM_TRANSFORM);
        if (tag.isEmpty()) {
            gunStack.setTag(null);
        }
    }

    /**
     * Synchronizes {@code TmlCharmTransform} after equipping or swapping a charm:
     * applies {@code initialTransform} if supplied, otherwise clears stale transforms
     * when switching between different mount types (e.g., pendant <-> doll).
     */
    public static void applyTransformOnEquip(
            @Nullable ItemStack gunStack,
            @Nullable String oldMountType,
            @Nullable String newMountType,
            @Nullable CharmTransform initialTransform
    ) {
        if (gunStack == null || gunStack.isEmpty()) return;
        if (initialTransform != null) {
            CharmTransform.writeToGun(gunStack, initialTransform);
            return;
        }
        if (oldMountType != null && newMountType != null && !oldMountType.equalsIgnoreCase(newMountType)) {
            CharmTransform.writeToGun(gunStack, null);
        }
    }

    public static ItemStack createCharmStack(Item charmItem, ResourceLocation charmId, int count) {
        ItemStack stack = new ItemStack(charmItem, Math.max(1, count));
        stack.getOrCreateTag().putString(TAG_ITEM_CHARM_ID, charmId.toString());
        return stack;
    }

    public static boolean isCompatible(
            @Nullable CharmDefinition def,
            @Nullable ResourceLocation gunId,
            @Nullable String gunType,
            @Nullable Collection<String> gunTags
    ) {
        if (def == null) return false;
        return matchesTagRules(def.compatibleTags(), gunId, gunType, gunTags);
    }

    /** Matches a list of compatible tag/ID/type rules against a weapon's ID, type, and tags. */
    public static boolean matchesTagRules(
            @Nullable Collection<String> compatibleTags,
            @Nullable ResourceLocation weaponId,
            @Nullable String weaponType,
            @Nullable Collection<String> weaponTags
    ) {
        if (compatibleTags == null || compatibleTags.isEmpty()) return true;

        String weaponIdStr = weaponId != null ? weaponId.toString().toLowerCase(Locale.ROOT) : "";
        String weaponTypeStr = weaponType != null ? weaponType.trim().toLowerCase(Locale.ROOT) : "";
        String prefixedType = weaponTypeStr.isEmpty() ? "" : "type:" + weaponTypeStr;

        for (String rawRule : compatibleTags) {
            if (rawRule == null || rawRule.isBlank()) continue;
            String rule = rawRule.trim().toLowerCase(Locale.ROOT);
            if (!weaponIdStr.isEmpty() && rule.equals(weaponIdStr)) return true;
            if (!weaponTypeStr.isEmpty() && (rule.equals(weaponTypeStr) || rule.equals(prefixedType))) return true;
            if (weaponTags != null && !weaponTags.isEmpty()) {
                String bare = rule.startsWith("#") ? rule.substring(1) : rule;
                String hashed = rule.startsWith("#") ? rule : "#" + rule;
                for (String t : weaponTags) {
                    if (t == null) continue;
                    String tl = t.trim().toLowerCase(Locale.ROOT);
                    if (tl.equals(rule) || tl.equals(bare) || tl.equals(hashed)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    @Nullable
    public static CharmSocketConfig.ResolvedSocket resolveSocket(
            @Nullable CharmSocketConfig socketConfig,
            @Nullable String activeSkinId
    ) {
        return socketConfig == null ? null : socketConfig.resolveForSkin(activeSkinId);
    }

    public static Result installOrSwap(
            SlotInventory inv,
            int gunSlot,
            Item charmItem,
            ResourceLocation targetCharmId,
            boolean creativeMode
    ) {
        return installOrSwap(inv, gunSlot, charmItem, targetCharmId, creativeMode, false);
    }

    public static Result installOrSwap(
            SlotInventory inv,
            int gunSlot,
            Item charmItem,
            ResourceLocation targetCharmId,
            boolean creativeMode,
            boolean liberatedMode
    ) {
        if (inv == null || charmItem == null || gunSlot < 0 || gunSlot >= inv.size()) {
            return Result.INVALID_GUN;
        }
        if (targetCharmId == null) {
            return Result.UNKNOWN_CHARM;
        }
        ItemStack gunStack = inv.getStack(gunSlot);
        if (gunStack == null || gunStack.isEmpty()) {
            return Result.INVALID_GUN;
        }

        ResourceLocation oldCharmId = readGunCharmId(gunStack);
        ItemStack oldExternal = BrainlayersCharmCompat.readGunCharmItem(gunStack);
        if (oldExternal.isEmpty() && targetCharmId.equals(oldCharmId)) {
            return Result.SUCCESS;
        }

        if (liberatedMode) {
            if (!oldExternal.isEmpty()) {
                ItemStack extCopy = oldExternal.copy();
                if (!creativeMode) {
                    if (!tryAddToInventory(inv, extCopy)) {
                        return Result.INVENTORY_FULL;
                    }
                } else if (!containsSameItemSameTags(inv, extCopy)) {
                    tryAddToInventory(inv, extCopy);
                }
            }
            BrainlayersCharmCompat.writeGunCharmItem(gunStack, null);
            writeGunCharmId(gunStack, targetCharmId);
            inv.setStack(gunSlot, gunStack);
            return Result.SUCCESS;
        }

        int srcSlot = findCharmSlot(inv, charmItem, targetCharmId, gunSlot);
        if (srcSlot < 0) {
            if (!creativeMode) {
                return Result.NO_CHARM_ITEM;
            }
            if (!oldExternal.isEmpty()) {
                if (!containsSameItemSameTags(inv, oldExternal)) {
                    tryAddToInventory(inv, oldExternal.copy());
                }
            } else if (oldCharmId != null) {
                ItemStack oldStack = createCharmStack(charmItem, oldCharmId, 1);
                if (!containsCharm(inv, charmItem, oldCharmId)) {
                    tryAddToInventory(inv, oldStack);
                }
            }
            BrainlayersCharmCompat.writeGunCharmItem(gunStack, null);
            writeGunCharmId(gunStack, targetCharmId);
            inv.setStack(gunSlot, gunStack);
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

        ItemStack oldStack = !oldExternal.isEmpty()
                ? oldExternal.copy()
                : (oldCharmId != null ? createCharmStack(charmItem, oldCharmId, 1) : ItemStack.EMPTY);
        if (!oldStack.isEmpty()) {
            if (!tryAddToInventory(inv, oldStack)) {
                if (!creativeMode) {
                    inv.setStack(srcSlot, origSrc);
                    return Result.INVENTORY_FULL;
                }
            }
        }

        BrainlayersCharmCompat.writeGunCharmItem(gunStack, null);
        writeGunCharmId(gunStack, targetCharmId);
        inv.setStack(gunSlot, gunStack);
        return Result.SUCCESS;
    }

    /**
     * Atomically installs or swaps an external charm item (such as Brainlayers' {@code brainlayers:bead_artwork})
     * from {@code sourceInvSlot} onto {@code gunSlot}, preserving any previously equipped TML or external charm.
     */
    public static Result installExternalItemOrSwap(
            SlotInventory inv,
            int gunSlot,
            Item charmItem,
            int sourceInvSlot,
            boolean creativeMode
    ) {
        return installExternalItemOrSwap(inv, gunSlot, charmItem, sourceInvSlot, creativeMode, false);
    }

    public static Result installExternalItemOrSwap(
            SlotInventory inv,
            int gunSlot,
            Item charmItem,
            int sourceInvSlot,
            boolean creativeMode,
            boolean liberatedMode
    ) {
        if (inv == null || charmItem == null || gunSlot < 0 || gunSlot >= inv.size()) {
            return Result.INVALID_GUN;
        }
        if (sourceInvSlot < 0 || sourceInvSlot >= inv.size() || sourceInvSlot == gunSlot) {
            return Result.NO_CHARM_ITEM;
        }
        ItemStack gunStack = inv.getStack(gunSlot);
        if (gunStack == null || gunStack.isEmpty()) {
            return Result.INVALID_GUN;
        }
        ItemStack srcStack = inv.getStack(sourceInvSlot);
        if (srcStack == null || srcStack.isEmpty() || !BrainlayersCharmCompat.isBeadArtwork(srcStack)) {
            return Result.UNKNOWN_CHARM;
        }

        ItemStack singleSrc = srcStack.copy();
        singleSrc.setCount(1);

        ResourceLocation oldCharmId = readGunCharmId(gunStack);
        ItemStack oldExternal = BrainlayersCharmCompat.readGunCharmItem(gunStack);
        if (!oldExternal.isEmpty() && ItemStack.isSameItemSameTags(oldExternal, singleSrc)) {
            return Result.SUCCESS;
        }

        ItemStack origSrc = srcStack.copy();
        if (!creativeMode) {
            if (origSrc.getCount() <= 1) {
                inv.setStack(sourceInvSlot, ItemStack.EMPTY);
            } else {
                ItemStack shrunk = origSrc.copy();
                shrunk.setCount(origSrc.getCount() - 1);
                inv.setStack(sourceInvSlot, shrunk);
            }
        }

        ItemStack oldStack = !oldExternal.isEmpty()
                ? oldExternal.copy()
                : (!liberatedMode && oldCharmId != null ? createCharmStack(charmItem, oldCharmId, 1) : ItemStack.EMPTY);
        if (!oldStack.isEmpty()) {
            if (!creativeMode) {
                if (!tryAddToInventory(inv, oldStack)) {
                    inv.setStack(sourceInvSlot, origSrc);
                    return Result.INVENTORY_FULL;
                }
            } else if (!containsSameItemSameTags(inv, oldStack)) {
                tryAddToInventory(inv, oldStack);
            }
        }

        CompoundTag tag = gunStack.getOrCreateTag();
        tag.remove(TAG_GUN_CHARM_ID);
        BrainlayersCharmCompat.writeGunCharmItem(gunStack, singleSrc);
        inv.setStack(gunSlot, gunStack);
        return Result.SUCCESS;
    }

    public static Result uninstall(
            SlotInventory inv,
            int gunSlot,
            Item charmItem,
            boolean creativeMode
    ) {
        return uninstall(inv, gunSlot, charmItem, creativeMode, false);
    }

    public static Result uninstall(
            SlotInventory inv,
            int gunSlot,
            Item charmItem,
            boolean creativeMode,
            boolean liberatedMode
    ) {
        if (inv == null || charmItem == null || gunSlot < 0 || gunSlot >= inv.size()) {
            return Result.INVALID_GUN;
        }
        ItemStack gunStack = inv.getStack(gunSlot);
        if (gunStack == null || gunStack.isEmpty()) {
            return Result.INVALID_GUN;
        }

        ResourceLocation oldCharmId = readGunCharmId(gunStack);
        ItemStack oldExternal = BrainlayersCharmCompat.readGunCharmItem(gunStack);
        if (oldCharmId == null && oldExternal.isEmpty()) {
            return Result.NO_EQUIPPED_CHARM;
        }

        if (liberatedMode && oldExternal.isEmpty()) {
            clearGunCharmId(gunStack);
            inv.setStack(gunSlot, gunStack);
            return Result.SUCCESS;
        }

        ItemStack oldStack = !oldExternal.isEmpty()
                ? oldExternal.copy()
                : createCharmStack(charmItem, oldCharmId, 1);
        if (!creativeMode) {
            if (!tryAddToInventory(inv, oldStack)) {
                return Result.INVENTORY_FULL;
            }
        } else if (!containsSameItemSameTags(inv, oldStack)) {
            tryAddToInventory(inv, oldStack);
        }

        clearGunCharmId(gunStack);
        inv.setStack(gunSlot, gunStack);
        return Result.SUCCESS;
    }

    public static boolean canFitInInventory(SlotInventory inv, ItemStack stack) {
        if (inv == null || stack == null || stack.isEmpty()) return false;
        int remaining = stack.getCount();
        int maxStack = inv.getMaxStackSize(stack);
        if (maxStack <= 0) return false;

        for (int i = 0; i < inv.size(); i++) {
            ItemStack existing = inv.getStack(i);
            if (existing != null && !existing.isEmpty() && ItemStack.isSameItemSameTags(existing, stack)) {
                int cap = Math.min(maxStack, existing.getMaxStackSize());
                int space = cap - existing.getCount();
                if (space > 0) {
                    remaining -= space;
                    if (remaining <= 0) return true;
                }
            }
        }
        for (int i = 0; i < inv.size(); i++) {
            ItemStack existing = inv.getStack(i);
            if (existing == null || existing.isEmpty()) {
                remaining -= maxStack;
                if (remaining <= 0) return true;
            }
        }
        return false;
    }

    public static boolean tryAddToInventory(SlotInventory inv, ItemStack stack) {
        if (!canFitInInventory(inv, stack)) {
            return false;
        }
        int remaining = stack.getCount();
        int maxStack = inv.getMaxStackSize(stack);

        for (int i = 0; i < inv.size() && remaining > 0; i++) {
            ItemStack existing = inv.getStack(i);
            if (existing != null && !existing.isEmpty() && ItemStack.isSameItemSameTags(existing, stack)) {
                int cap = Math.min(maxStack, existing.getMaxStackSize());
                int space = cap - existing.getCount();
                if (space > 0) {
                    int add = Math.min(space, remaining);
                    ItemStack merged = existing.copy();
                    merged.setCount(existing.getCount() + add);
                    inv.setStack(i, merged);
                    remaining -= add;
                }
            }
        }
        for (int i = 0; i < inv.size() && remaining > 0; i++) {
            ItemStack existing = inv.getStack(i);
            if (existing == null || existing.isEmpty()) {
                int add = Math.min(maxStack, remaining);
                ItemStack placed = stack.copy();
                placed.setCount(add);
                inv.setStack(i, placed);
                remaining -= add;
            }
        }
        return remaining <= 0;
    }

    private static int findCharmSlot(SlotInventory inv, Item charmItem, ResourceLocation charmId, int skipSlot) {
        for (int i = 0; i < inv.size(); i++) {
            if (i == skipSlot) continue;
            ItemStack s = inv.getStack(i);
            if (s != null && !s.isEmpty() && s.is(charmItem) && charmId.equals(readItemCharmId(s))) {
                return i;
            }
        }
        return -1;
    }

    private static boolean containsCharm(SlotInventory inv, Item charmItem, ResourceLocation charmId) {
        return findCharmSlot(inv, charmItem, charmId, -1) >= 0;
    }

    private static boolean containsSameItemSameTags(SlotInventory inv, ItemStack target) {
        for (int i = 0; i < inv.size(); i++) {
            ItemStack s = inv.getStack(i);
            if (s != null && !s.isEmpty() && ItemStack.isSameItemSameTags(s, target)) {
                return true;
            }
        }
        return false;
    }
}
