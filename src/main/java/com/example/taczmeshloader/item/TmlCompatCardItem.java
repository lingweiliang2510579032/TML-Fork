package com.example.taczmeshloader.item;

import com.example.taczmeshloader.util.TmlItemData;
import net.minecraft.ChatFormatting;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;

import java.util.List;

/**
 * Common-safe compatibility item representing TML gunpack card items
 * ({@code skin_card}, {@code killfx_card}, {@code killicon_card}) on MC 1.21.1 NeoForge
 * so gunpack recipes and existing saves resolve without missing-item registry errors.
 */
public class TmlCompatCardItem extends Item {

    public enum Kind {
        SKIN, KILLFX, KILLICON
    }

    private final Kind kind;

    public TmlCompatCardItem(Kind kind, Properties properties) {
        super(properties);
        this.kind = kind;
    }

    @Override
    public Component getName(ItemStack stack) {
        CompoundTag tag = TmlItemData.getTag(stack);
        if (tag != null) {
            if (kind == Kind.SKIN && tag.contains("GunId", Tag.TAG_STRING)) {
                String gun = tag.getString("GunId");
                String skin = tag.contains("Skin", Tag.TAG_STRING) ? tag.getString("Skin") : "";
                String label = skin.isEmpty() ? gun : (gun + " / " + skin);
                return Component.translatable("item.taczmeshloader.skin_card.named", label);
            }
            if (kind == Kind.KILLFX && tag.contains("KillFxId", Tag.TAG_STRING)) {
                return Component.translatable("item.taczmeshloader.killfx_card.named", tag.getString("KillFxId"));
            }
            if (kind == Kind.KILLICON && tag.contains("KillIconId", Tag.TAG_STRING)) {
                return Component.translatable("item.taczmeshloader.killicon_card.named", tag.getString("KillIconId"));
            }
        }
        return super.getName(stack);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        CompoundTag tag = TmlItemData.getTag(stack);
        if (tag != null) {
            switch (kind) {
                case SKIN -> {
                    if (tag.contains("GunId", Tag.TAG_STRING)) {
                        tooltip.add(Component.translatable("item.taczmeshloader.skin_card.tip.gun",
                                tag.getString("GunId")).withStyle(ChatFormatting.AQUA));
                    }
                    if (tag.contains("Skin", Tag.TAG_STRING)) {
                        tooltip.add(Component.literal("Skin: " + tag.getString("Skin"))
                                .withStyle(ChatFormatting.DARK_AQUA));
                    }
                }
                case KILLFX -> {
                    if (tag.contains("KillFxId", Tag.TAG_STRING)) {
                        tooltip.add(Component.literal("KillFX: " + tag.getString("KillFxId"))
                                .withStyle(ChatFormatting.AQUA));
                    }
                }
                case KILLICON -> {
                    if (tag.contains("KillIconId", Tag.TAG_STRING)) {
                        tooltip.add(Component.literal("KillIcon: " + tag.getString("KillIconId"))
                                .withStyle(ChatFormatting.AQUA));
                    }
                }
            }
        }
        tooltip.add(Component.translatable("taczmeshloader.tooltip.card.compat_1211")
                .withStyle(ChatFormatting.GRAY));
        super.appendHoverText(stack, context, tooltip, flag);
    }
}
