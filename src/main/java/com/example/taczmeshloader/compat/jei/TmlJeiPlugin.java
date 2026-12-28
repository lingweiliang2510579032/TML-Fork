package com.example.taczmeshloader.compat.jei;

import com.example.taczmeshloader.item.ModItems;
import com.example.taczmeshloader.item.SkinCardItem;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import mezz.jei.api.IModPlugin;
import mezz.jei.api.JeiPlugin;
import mezz.jei.api.ingredients.subtypes.IIngredientSubtypeInterpreter;
import mezz.jei.api.registration.IExtraIngredientRegistration;
import mezz.jei.api.registration.ISubtypeRegistration;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.fml.ModList;

import java.util.ArrayList;
import java.util.List;

/** Makes data-pack weapon variants and their skin cards searchable as distinct JEI items. */
@JeiPlugin
public final class TmlJeiPlugin implements IModPlugin {
    private static final ResourceLocation UID = new ResourceLocation("taczmeshloader", "jei");

    @Override
    public ResourceLocation getPluginUid() {
        return UID;
    }

    @Override
    public void registerItemSubtypes(ISubtypeRegistration registration) {
        registration.registerSubtypeInterpreter(ModItems.SKIN_CARD.get(), (stack, context) -> {
            ResourceLocation weapon = SkinCardItem.gunId(stack);
            String skin = SkinCardItem.skinId(stack);
            return weapon == null || skin.isEmpty()
                    ? IIngredientSubtypeInterpreter.NONE : weapon + "/" + skin;
        });
        registration.registerSubtypeInterpreter(ModItems.WEAPON_CHARM.get(), (stack, context) -> {
            ResourceLocation charmId = com.example.taczmeshloader.charm.WeaponCharmItem.charmId(stack);
            return charmId == null ? IIngredientSubtypeInterpreter.NONE : charmId.toString();
        });
        registration.registerSubtypeInterpreter(ModItems.KILLFX_CARD.get(), (stack, context) -> {
            ResourceLocation killFxId = com.example.taczmeshloader.killfx.KillFxCardItem.killFxId(stack);
            return killFxId == null ? IIngredientSubtypeInterpreter.NONE : killFxId.toString();
        });
        registration.registerSubtypeInterpreter(ModItems.KILLICON_CARD.get(), (stack, context) -> {
            ResourceLocation killIconId = com.example.taczmeshloader.killicon.KillIconCardItem.killIconId(stack);
            return killIconId == null ? IIngredientSubtypeInterpreter.NONE : killIconId.toString();
        });
    }

    @Override
    public void registerExtraIngredients(IExtraIngredientRegistration registration) {
        List<ItemStack> stacks = new ArrayList<>();
        for (var entry : TimelessAPI.getAllClientGunIndex()) {
            ItemStack stack = GunItemBuilder.create().setId(entry.getKey()).build();
            if (!stack.isEmpty()) stacks.add(stack);
        }
        if (ModList.get() != null && ModList.get().isLoaded("lrtactical")) {
            LrtBridge.appendMeleeStacks(stacks);
        }
        stacks.addAll(ModItems.allSkinCards());
        stacks.addAll(ModItems.allWeaponCharms());
        stacks.addAll(ModItems.allKillFxCards());
        stacks.addAll(ModItems.allKillIconCards());
        registration.addExtraItemStacks(stacks);
    }

    private static final class LrtBridge {
        static void appendMeleeStacks(List<ItemStack> stacks) {
            for (var index : me.xjqsh.lrtactical.api.LrTacticalAPI.getMeleeIndexes()) {
                ItemStack stack = index.createItemStack();
                if (!stack.isEmpty()) stacks.add(stack);
            }
        }
    }
}
