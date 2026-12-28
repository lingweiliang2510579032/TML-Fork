package com.example.taczmeshloader.item;

import com.example.taczmeshloader.TacZMeshLoaderMod;
import com.example.taczmeshloader.client.GunSkinCatalog;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.fml.loading.FMLEnvironment;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.RegistryObject;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * TML 自带的通用物品与创造模式分类。
 *
 * <p>目前只有"皮肤卡"：不硬编码任何枪名/品牌，卡的清单**从已加载的枪包数据里现算**
 * （遍历所有枪 → 读它 geo extras 的 skins 表 → 每套非默认皮肤生成一张卡）。</p>
 */
public final class ModItems {

    private ModItems() {}

    public static final DeferredRegister<Item> ITEMS =
            DeferredRegister.create(net.minecraftforge.registries.ForgeRegistries.ITEMS, TacZMeshLoaderMod.MOD_ID);
    public static final DeferredRegister<CreativeModeTab> TABS =
            DeferredRegister.create(Registries.CREATIVE_MODE_TAB, TacZMeshLoaderMod.MOD_ID);

    public static final RegistryObject<Item> SKIN_CARD =
            ITEMS.register("skin_card", () -> new SkinCardItem(new Item.Properties().stacksTo(16)));

    public static final RegistryObject<Item> WEAPON_CHARM =
            ITEMS.register("weapon_charm", () -> new com.example.taczmeshloader.charm.WeaponCharmItem(
                    new Item.Properties().stacksTo(16)));

    public static final RegistryObject<Item> KILLFX_CARD =
            ITEMS.register("killfx_card", () -> new com.example.taczmeshloader.killfx.KillFxCardItem(
                    new Item.Properties().stacksTo(16)));

    public static final RegistryObject<Item> KILLICON_CARD =
            ITEMS.register("killicon_card", () -> new com.example.taczmeshloader.killicon.KillIconCardItem(
                    new Item.Properties().stacksTo(16)));

    /** "皮肤"分类：内容按枪包数据现算（没有皮肤表的枪不出卡）。 */
    public static final RegistryObject<CreativeModeTab> SKIN_TAB = TABS.register("skin", () ->
            CreativeModeTab.builder()
                    .title(Component.translatable("itemGroup.taczmeshloader.skin"))
                    .icon(ModItems::firstSkinCard)
                    .displayItems((params, output) -> output.acceptAll(allSkinCards()))
                    .build());

    /** 武器挂饰创意模式分类：从 CharmCatalog 动态枚举全部挂饰。 */
    public static final RegistryObject<CreativeModeTab> CHARM_TAB = TABS.register("charm", () ->
            CreativeModeTab.builder()
                    .title(Component.translatable("itemGroup.taczmeshloader.charm"))
                    .icon(() -> allWeaponCharms().stream().findFirst()
                            .orElseGet(() -> new ItemStack(WEAPON_CHARM.get())))
                    .displayItems((params, output) -> output.acceptAll(allWeaponCharms()))
                    .build());

    /** 终结击杀特效卡创意模式分类：从 KillFxRegistry 动态枚举全部终结击杀特效。 */
    public static final RegistryObject<CreativeModeTab> KILLFX_TAB = TABS.register("killfx", () ->
            CreativeModeTab.builder()
                    .title(Component.translatable("itemGroup.taczmeshloader.killfx"))
                    .icon(() -> allKillFxCards().stream().findFirst()
                            .orElseGet(() -> new ItemStack(KILLFX_CARD.get())))
                    .displayItems((params, output) -> output.acceptAll(allKillFxCards()))
                    .build());

    /** 击杀图标卡创意模式分类：从 KillIconRegistry 动态枚举全部击杀图标。 */
    public static final RegistryObject<CreativeModeTab> KILLICON_TAB = TABS.register("killicon", () ->
            CreativeModeTab.builder()
                    .title(Component.translatable("itemGroup.taczmeshloader.killicon"))
                    .icon(() -> allKillIconCards().stream().findFirst()
                            .orElseGet(() -> new ItemStack(KILLICON_CARD.get())))
                    .displayItems((params, output) -> output.acceptAll(allKillIconCards()))
                    .build());

    public static List<ItemStack> allWeaponCharms() {
        List<ItemStack> out = new ArrayList<>();
        for (com.example.taczmeshloader.charm.CharmDefinition def : com.example.taczmeshloader.charm.CharmCatalog.all()) {
            out.add(com.example.taczmeshloader.charm.WeaponCharmItem.create(def.id()));
        }
        return out;
    }

    public static List<ItemStack> allKillFxCards() {
        List<ResourceLocation> ids = new ArrayList<>(com.example.taczmeshloader.killfx.KillFxRegistry.allDefinitions().keySet());
        ids.sort(Comparator.comparing(ResourceLocation::toString));
        List<ItemStack> out = new ArrayList<>(ids.size());
        for (ResourceLocation id : ids) {
            out.add(com.example.taczmeshloader.killfx.KillFxCardItem.create(id));
        }
        return out;
    }

    public static List<ItemStack> allKillIconCards() {
        List<ResourceLocation> ids = new ArrayList<>(com.example.taczmeshloader.killicon.KillIconRegistry.allDefinitions().keySet());
        ids.sort(Comparator.comparing(ResourceLocation::toString));
        List<ItemStack> out = new ArrayList<>(ids.size());
        for (ResourceLocation id : ids) {
            out.add(com.example.taczmeshloader.killicon.KillIconCardItem.create(id));
        }
        return out;
    }

    private record SkinCardSpec(ResourceLocation gunId, String skinId) {}

    private record SortableSkinSpec(
            String group,
            int weaponSort,
            boolean isMelee,
            String weaponPath,
            int skinSort,
            int declIdx,
            ResourceLocation gunId,
            String skinId
    ) {}

    private static volatile List<SkinCardSpec> cachedSkinSpecs = null;
    private static volatile int cachedCatalogVersion = -1;
    private static volatile int cachedGunCount = -1;
    private static volatile int cachedMeleeCount = -1;

    public static void invalidateSkinCardCache() {
        cachedSkinSpecs = null;
        cachedCatalogVersion = -1;
        cachedGunCount = -1;
        cachedMeleeCount = -1;
    }

    private static ItemStack firstSkinCard() {
        List<SkinCardSpec> specs = resolveSkinCardSpecs();
        if (specs.isEmpty()) return ItemStack.EMPTY;
        SkinCardSpec first = specs.get(0);
        return SkinCardItem.create(first.gunId(), first.skinId(), 1);
    }

    private static List<SkinCardSpec> resolveSkinCardSpecs() {
        if (FMLEnvironment.dist != Dist.CLIENT) return List.of();      // 皮肤表在客户端资源里
        return ClientSkinCards.resolveSpecs();
    }

    /** 所有枪包声明的"非默认皮肤"逐一出卡（默认皮肤本来就随身，不出卡）。 */
    public static List<ItemStack> allSkinCards() {
        List<SkinCardSpec> specs = resolveSkinCardSpecs();
        if (specs.isEmpty()) return new ArrayList<>();
        List<ItemStack> out = new ArrayList<>(specs.size());
        for (SkinCardSpec spec : specs) {
            out.add(SkinCardItem.create(spec.gunId(), spec.skinId(), 1));
        }
        return out;
    }

    @OnlyIn(Dist.CLIENT)
    private static final class ClientSkinCards {
        private ClientSkinCards() {}

        private static void collectWeaponSkins(
                List<SortableSkinSpec> out,
                ResourceLocation weaponId,
                boolean isMelee,
                GunSkinCatalog.Info info
        ) {
            if (info == null || info.ids.size() <= 1) return;
            String group = (info.group != null && !info.group.isEmpty())
                    ? info.group
                    : weaponId.getNamespace();
            int weaponSort = info.weaponSort;
            String weaponPath = weaponId.getPath();
            for (int i = 1; i < info.ids.size(); i++) {          // 跳过第 0 套（默认皮肤）
                String skinId = info.ids.get(i);
                int skinSort = info.sorts.getOrDefault(skinId, i);
                out.add(new SortableSkinSpec(group, weaponSort, isMelee, weaponPath, skinSort, i, weaponId, skinId));
            }
        }

        static List<SkinCardSpec> resolveSpecs() {
            int ver = GunSkinCatalog.version();
            int gunCount = -1;
            try {
                gunCount = TimelessAPI.getAllClientGunIndex().size();
            } catch (Throwable ignored) {
            }
            boolean lrtLoaded = false;
            try {
                lrtLoaded = net.minecraftforge.fml.ModList.get().isLoaded("lrtactical");
            } catch (Throwable ignored) {
            }
            int meleeCount = lrtLoaded ? LrtMeleeCards.count() : 0;

            List<SkinCardSpec> cached = cachedSkinSpecs;
            if (cached != null
                    && cachedCatalogVersion == ver
                    && cachedGunCount == gunCount
                    && cachedMeleeCount == meleeCount) {
                return cached;
            }

            List<SortableSkinSpec> raw = new ArrayList<>();
            try {
                List<ResourceLocation> guns = new ArrayList<>();
                for (var entry : TimelessAPI.getAllClientGunIndex()) guns.add(entry.getKey());
                guns.sort(Comparator.comparing(ResourceLocation::toString));
                for (ResourceLocation gunId : guns) {
                    if (com.example.taczmeshloader.gunext.GunExtConfig.isHiddenInCreative(gunId)) continue;
                    ItemStack gunStack = GunItemBuilder.create().setId(gunId).build();
                    if (gunStack.isEmpty()) continue;
                    collectWeaponSkins(raw, gunId, false, GunSkinCatalog.forStack(gunStack));
                }
            } catch (Throwable ignored) {
            }
            if (lrtLoaded) {
                LrtMeleeCards.collectSpecs(raw);
            }
            raw.sort(Comparator.comparing(SortableSkinSpec::group)
                    .thenComparingInt(SortableSkinSpec::weaponSort)
                    .thenComparing(SortableSkinSpec::isMelee)
                    .thenComparing(SortableSkinSpec::weaponPath)
                    .thenComparingInt(SortableSkinSpec::skinSort)
                    .thenComparingInt(SortableSkinSpec::declIdx));

            List<SkinCardSpec> out = new ArrayList<>(raw.size());
            for (SortableSkinSpec s : raw) {
                out.add(new SkinCardSpec(s.gunId(), s.skinId()));
            }
            List<SkinCardSpec> frozen = List.copyOf(out);
            if (gunCount > 0 || meleeCount > 0) {
                cachedSkinSpecs = frozen;
                cachedCatalogVersion = ver;
                cachedGunCount = gunCount;
                cachedMeleeCount = meleeCount;
            }
            return frozen;
        }
    }

    @OnlyIn(Dist.CLIENT)
    private static final class LrtMeleeCards {
        private LrtMeleeCards() {}

        static int count() {
            try {
                return me.xjqsh.lrtactical.api.LrTacticalAPI.getMeleeIndexes().size();
            } catch (Throwable ignored) {
                return 0;
            }
        }

        static void collectSpecs(List<SortableSkinSpec> out) {
            try {
                var melee = new ArrayList<>(me.xjqsh.lrtactical.api.LrTacticalAPI.getMeleeIndexes());
                melee.sort(Comparator.comparing(index -> index.getId().toString()));
                for (var index : melee) {
                    if (com.example.taczmeshloader.lrtactical.MeleeModeRegistry.isHiddenInCreative(index.getId())) continue;
                    ClientSkinCards.collectWeaponSkins(
                            out, index.getId(), true, GunSkinCatalog.forStack(index.createItemStack()));
                }
            } catch (Throwable ignored) {
            }
        }
    }
}
