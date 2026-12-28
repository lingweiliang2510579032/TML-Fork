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
 * 给 TaCZ 的**配件工作台**补一个"皮肤"页签（tab）。
 *
 * <p>TaCZ 的工作台页签来自方块数据 {@code data/<ns>/data/blocks/<workbench>.json}，
 * 配方靠 {@code result.group} 匹配页签 id 才会在那个工作台的界面里出现。</p>
 *
 * <p>这里不动 TaCZ 的数据文件（那样会跟 TaCZ 自带包/别的枪包互相覆盖），而是在
 * {@link BlockData#getTabs()} 返回时**追加**一个页签：只认"页签里带 {@code tacz:scope}
 * 的那个方块"= TaCZ 的配件工作台，其它工作台一概不动。皮肤卡的配方写
 * {@code "group": "taczmeshloader:skin"} 就会落到这一页里。零枪名零品牌。</p>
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
            List<ItemStack> cards = com.example.taczmeshloader.item.ModItems.allKillIconCards();
            return cards.isEmpty()
                    ? com.example.taczmeshloader.item.ModItems.KILLICON_CARD.get().getDefaultInstance()
                    : cards.get(0);
        } catch (Throwable t) {
            return ItemStack.EMPTY;
        }
    }

    private static ItemStack killFxTabIcon() {
        try {
            List<ItemStack> cards = com.example.taczmeshloader.item.ModItems.allKillFxCards();
            return cards.isEmpty()
                    ? com.example.taczmeshloader.item.ModItems.KILLFX_CARD.get().getDefaultInstance()
                    : cards.get(0);
        } catch (Throwable t) {
            return ItemStack.EMPTY;
        }
    }

    private static ItemStack charmTabIcon() {
        try {
            List<ItemStack> charms = com.example.taczmeshloader.item.ModItems.allWeaponCharms();
            return charms.isEmpty()
                    ? com.example.taczmeshloader.item.ModItems.WEAPON_CHARM.get().getDefaultInstance()
                    : charms.get(0);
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
