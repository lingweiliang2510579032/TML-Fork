package com.example.taczmeshloader.item;

import com.example.taczmeshloader.TacZMeshLoaderMod;
import com.example.taczmeshloader.charm.CharmCatalog;
import com.example.taczmeshloader.charm.CharmDefinition;
import com.example.taczmeshloader.charm.WeaponCharmItem;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.Collection;

/**
 * Deferred item and creative tab registrations for TML-Fork (NeoForge 1.21.1).
 */
public final class ModItems {

    public static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(TacZMeshLoaderMod.MOD_ID);
    public static final DeferredRegister<CreativeModeTab> TABS =
            DeferredRegister.create(Registries.CREATIVE_MODE_TAB, TacZMeshLoaderMod.MOD_ID);

    public static final DeferredItem<WeaponCharmItem> WEAPON_CHARM = ITEMS.register(
            "weapon_charm",
            () -> new WeaponCharmItem(new Item.Properties().stacksTo(16))
    );

    public static final DeferredItem<TmlCompatCardItem> SKIN_CARD = ITEMS.register(
            "skin_card",
            () -> new TmlCompatCardItem(TmlCompatCardItem.Kind.SKIN, new Item.Properties().stacksTo(16))
    );

    public static final DeferredItem<TmlCompatCardItem> KILLFX_CARD = ITEMS.register(
            "killfx_card",
            () -> new TmlCompatCardItem(TmlCompatCardItem.Kind.KILLFX, new Item.Properties().stacksTo(16))
    );

    public static final DeferredItem<TmlCompatCardItem> KILLICON_CARD = ITEMS.register(
            "killicon_card",
            () -> new TmlCompatCardItem(TmlCompatCardItem.Kind.KILLICON, new Item.Properties().stacksTo(16))
    );

    public static final DeferredHolder<CreativeModeTab, CreativeModeTab> CHARM_TAB = TABS.register(
            "charm",
            () -> CreativeModeTab.builder()
                    .title(Component.translatable("itemGroup.taczmeshloader.charm"))
                    .icon(() -> new ItemStack(WEAPON_CHARM.get()))
                    .displayItems((params, output) -> {
                        Collection<CharmDefinition> defs = CharmCatalog.all();
                        for (CharmDefinition def : defs) {
                            output.accept(WeaponCharmItem.create(def.id(), 1));
                        }
                    })
                    .build()
    );

    private ModItems() {}
}
