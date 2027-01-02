package com.example.taczmeshloader.client.audio;

import me.xjqsh.lrtactical.api.item.ICustomItem;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

import javax.annotation.Nullable;

/**
 * 隔离式 LRTactical 物品逻辑 ID 读取桥接类（仅在 ModList 确认 lrtactical 已加载后才触发类加载）。
 */
final class LrAudioItemBridge {

    private LrAudioItemBridge() {}

    @Nullable
    static String tryDescribeCustomItem(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return null;
        }
        if (stack.getItem() instanceof ICustomItem customItem) {
            ResourceLocation id = customItem.getId(stack);
            return id != null ? "lrt:" + id : null;
        }
        return null;
    }
}
