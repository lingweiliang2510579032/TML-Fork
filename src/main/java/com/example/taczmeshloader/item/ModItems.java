package com.example.taczmeshloader.item;

import com.example.taczmeshloader.TacZMeshLoaderMod;
import com.example.taczmeshloader.charm.CharmCatalog;
import com.example.taczmeshloader.charm.CharmDefinition;
import com.example.taczmeshloader.charm.WeaponCharmItem;
import com.example.taczmeshloader.client.GunSkinCatalog;
import com.example.taczmeshloader.killfx.KillFxCardItem;
import com.example.taczmeshloader.killfx.KillFxDefinition;
import com.example.taczmeshloader.killfx.KillFxRegistry;
import com.example.taczmeshloader.killicon.KillIconCardItem;
import com.example.taczmeshloader.killicon.KillIconDefinition;
import com.example.taczmeshloader.killicon.KillIconRegistry;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.fml.loading.FMLEnvironment;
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

    public static final DeferredItem<SkinCardItem> SKIN_CARD = ITEMS.register(
            "skin_card",
            () -> new SkinCardItem(new Item.Properties().stacksTo(16))
    );

    public static final DeferredItem<KillFxCardItem> KILLFX_CARD = ITEMS.register(
            "killfx_card",
            () -> new KillFxCardItem(new Item.Properties().stacksTo(16))
    );

    public static final DeferredItem<KillIconCardItem> KILLICON_CARD = ITEMS.register(
            "killicon_card",
            () -> new KillIconCardItem(new Item.Properties().stacksTo(16))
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

    public static final DeferredHolder<CreativeModeTab, CreativeModeTab> SKIN_TAB = TABS.register(
            "skin",
            () -> CreativeModeTab.builder()
                    .title(Component.translatable("itemGroup.taczmeshloader.skin"))
                    .icon(() -> new ItemStack(SKIN_CARD.get()))
                    .displayItems((params, output) -> {
                        if (FMLEnvironment.dist == Dist.CLIENT) {
                            ClientTabs.populateSkins(output);
                        }
                    })
                    .build()
    );

    public static final DeferredHolder<CreativeModeTab, CreativeModeTab> KILLFX_TAB = TABS.register(
            "killfx",
            () -> CreativeModeTab.builder()
                    .title(Component.translatable("itemGroup.taczmeshloader.killfx"))
                    .icon(() -> new ItemStack(KILLFX_CARD.get()))
                    .displayItems((params, output) -> {
                        for (KillFxDefinition def : KillFxRegistry.allDefinitions().values()) {
                            output.accept(KillFxCardItem.create(def.id, 1));
                        }
                    })
                    .build()
    );

    public static final DeferredHolder<CreativeModeTab, CreativeModeTab> KILLICON_TAB = TABS.register(
            "killicon",
            () -> CreativeModeTab.builder()
                    .title(Component.translatable("itemGroup.taczmeshloader.killicon"))
                    .icon(() -> new ItemStack(KILLICON_CARD.get()))
                    .displayItems((params, output) -> {
                        for (KillIconDefinition def : KillIconRegistry.allDefinitions()) {
                            output.accept(KillIconCardItem.create(def.id, 1));
                        }
                    })
                    .build()
    );

    @OnlyIn(Dist.CLIENT)
    private static final class ClientTabs {
        static void populateSkins(CreativeModeTab.Output output) {
            for (ItemStack card : GunSkinCatalog.allSkinCards()) {
                output.accept(card);
            }
        }
    }

    private ModItems() {}
}
