package com.example.taczmeshloader.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.world.item.CreativeModeTab;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.ArrayList;
import java.util.List;

/**
 * Filters out empty/hidden CreativeModeTabs (e.g. CHARM_TAB when no charm pack is installed)
 * before Forge paginates CreativeModeInventoryScreen into 10-tab CreativeTabsScreenPages,
 * preventing blank column gaps while allowing dynamic tabs to reappear automatically if items are added.
 */
@Mixin(CreativeModeInventoryScreen.class)
public abstract class CreativeModeInventoryScreenTabCompactMixin {

    @WrapOperation(
            method = "init",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraftforge/common/CreativeModeTabRegistry;getSortedCreativeModeTabs()Ljava/util/List;",
                    remap = false
            ),
            require = 0
    )
    private List<CreativeModeTab> taczmeshloader$filterVisibleTabs(Operation<List<CreativeModeTab>> original) {
        List<CreativeModeTab> sorted = original.call();
        if (sorted == null || sorted.isEmpty()) {
            return sorted;
        }
        List<CreativeModeTab> visible = new ArrayList<>(sorted.size());
        for (CreativeModeTab tab : sorted) {
            if (tab != null && tab.shouldDisplay()) {
                visible.add(tab);
            }
        }
        return visible;
    }
}
