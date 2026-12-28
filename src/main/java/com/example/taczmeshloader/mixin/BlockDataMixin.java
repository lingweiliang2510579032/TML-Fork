package com.example.taczmeshloader.mixin;

import com.tacz.guns.resource.pojo.data.block.BlockData;
import com.tacz.guns.resource.pojo.data.block.TabConfig;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.ArrayList;
import java.util.List;

/**
 * Appends skin, charm, kill-effect, and kill-icon tabs to TaCZ's attachment workbench.
 */
@Mixin(value = BlockData.class, remap = false)
public class BlockDataMixin {

    private static final ResourceLocation TML_SKIN_TAB = ResourceLocation.tryBuild("taczmeshloader", "skin");
    private static final ResourceLocation TML_CHARM_TAB = ResourceLocation.tryBuild("taczmeshloader", "charm");
    private static final ResourceLocation TML_KILLFX_TAB = ResourceLocation.tryBuild("taczmeshloader", "killfx");
    private static final ResourceLocation TML_KILLICON_TAB = ResourceLocation.tryBuild("taczmeshloader", "killicon");

    @Inject(method = "getTabs", at = @At("RETURN"), cancellable = true, remap = false)
    private void tml$appendSkinTab(CallbackInfoReturnable<List<TabConfig>> cir) {
        List<TabConfig> tabs = cir.getReturnValue();
        if (tabs == null || tabs.isEmpty()) return;
        boolean attachmentBench = false;
        boolean hasSkin = false;
        boolean hasCharm = false;
        boolean hasKillFx = false;
        boolean hasKillIcon = false;
        for (TabConfig tab : tabs) {
            if (TabConfig.TAB_SCOPE.equals(tab.id())) attachmentBench = true;
            if (TML_SKIN_TAB.equals(tab.id())) hasSkin = true;
            if (TML_CHARM_TAB.equals(tab.id())) hasCharm = true;
            if (TML_KILLFX_TAB.equals(tab.id())) hasKillFx = true;
            if (TML_KILLICON_TAB.equals(tab.id())) hasKillIcon = true;
        }
        if (!attachmentBench || (hasSkin && hasCharm && hasKillFx && hasKillIcon)) return;
        List<TabConfig> out = new ArrayList<>(tabs);
        if (!hasSkin) {
            out.add(new TabConfig(TML_SKIN_TAB, "taczmeshloader.type.skin.name", icon()));
        }
        if (!hasCharm) {
            out.add(new TabConfig(TML_CHARM_TAB, "taczmeshloader.type.charm.name", charmTabIcon()));
        }
        if (!hasKillFx) {
            out.add(new TabConfig(TML_KILLFX_TAB, "taczmeshloader.type.killfx.name", killFxTabIcon()));
        }
        if (!hasKillIcon) {
            out.add(new TabConfig(TML_KILLICON_TAB, "taczmeshloader.type.killicon.name", killIconTabIcon()));
        }
        cir.setReturnValue(out);
    }

    private static ItemStack killIconTabIcon() {
        try {
            var defs = com.example.taczmeshloader.killicon.KillIconRegistry.allDefinitions();
            if (!defs.isEmpty()) {
                return com.example.taczmeshloader.killicon.KillIconCardItem.create(defs.iterator().next().id, 1);
            }
            return com.example.taczmeshloader.item.ModItems.KILLICON_CARD.get().getDefaultInstance();
        } catch (Throwable t) {
            return ItemStack.EMPTY;
        }
    }

    private static ItemStack killFxTabIcon() {
        try {
            var defs = com.example.taczmeshloader.killfx.KillFxRegistry.allDefinitions().values();
            if (!defs.isEmpty()) {
                return com.example.taczmeshloader.killfx.KillFxCardItem.create(defs.iterator().next().id, 1);
            }
            return com.example.taczmeshloader.item.ModItems.KILLFX_CARD.get().getDefaultInstance();
        } catch (Throwable t) {
            return ItemStack.EMPTY;
        }
    }

    private static ItemStack charmTabIcon() {
        try {
            var charms = com.example.taczmeshloader.charm.CharmCatalog.all();
            if (!charms.isEmpty()) {
                return com.example.taczmeshloader.charm.WeaponCharmItem.create(charms.iterator().next().id(), 1);
            }
            return com.example.taczmeshloader.item.ModItems.WEAPON_CHARM.get().getDefaultInstance();
        } catch (Throwable t) {
            return ItemStack.EMPTY;
        }
    }

    private static ItemStack icon() {
        try {
            return com.example.taczmeshloader.item.ModItems.SKIN_CARD.get().getDefaultInstance();
        } catch (Throwable t) {
            return ItemStack.EMPTY;
        }
    }
}
