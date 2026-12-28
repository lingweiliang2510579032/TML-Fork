package com.example.taczmeshloader.util;

import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;

import javax.annotation.Nullable;
import java.util.function.Consumer;

/**
 * Minecraft 1.21.1 {@link DataComponents#CUSTOM_DATA} bridge providing clean read/modify
 * helpers equivalent to legacy {@code ItemStack#getTag()} / {@code getOrCreateTag()}.
 */
public final class TmlItemData {

    private TmlItemData() {}

    @Nullable
    public static CompoundTag getTag(@Nullable ItemStack stack) {
        if (stack == null || stack.isEmpty()) return null;
        CustomData cd = stack.get(DataComponents.CUSTOM_DATA);
        if (cd == null || cd.isEmpty()) return null;
        return cd.copyTag();
    }

    public static boolean hasTag(@Nullable ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        CustomData cd = stack.get(DataComponents.CUSTOM_DATA);
        return cd != null && !cd.isEmpty();
    }

    /** Returns an immutable snapshot reference or {@code null} for zero-alloc identity cache checks. */
    @Nullable
    public static CustomData rawCustomData(@Nullable ItemStack stack) {
        if (stack == null || stack.isEmpty()) return null;
        return stack.get(DataComponents.CUSTOM_DATA);
    }

    public static void updateTag(ItemStack stack, Consumer<CompoundTag> mutator) {
        if (stack == null || stack.isEmpty() || mutator == null) return;
        CustomData existing = stack.get(DataComponents.CUSTOM_DATA);
        CompoundTag tag = existing != null ? existing.copyTag() : new CompoundTag();
        mutator.accept(tag);
        if (tag.isEmpty()) {
            stack.remove(DataComponents.CUSTOM_DATA);
        } else {
            stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        }
    }

    public static void setTag(ItemStack stack, @Nullable CompoundTag tag) {
        if (stack == null || stack.isEmpty()) return;
        if (tag == null || tag.isEmpty()) {
            stack.remove(DataComponents.CUSTOM_DATA);
        } else {
            stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag.copy()));
        }
    }
}
