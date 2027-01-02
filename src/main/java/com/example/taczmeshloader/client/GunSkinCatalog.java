package com.example.taczmeshloader.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.client.resource.ClientAssetsManager;
import com.tacz.guns.client.resource.pojo.display.gun.GunDisplay;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;

import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import javax.annotation.Nullable;

/**
 * 枪皮肤目录（客户端）：从枪的 geo JSON 顶层 extras 里读 "skins" 表。
 *
 * <p>解析路径：枪物品 → IGun#getGunDisplayId → 客户端 GunDisplay → model 路径 →
 * {@code assets/<ns>/geo_models/<path>.json} → extras.skins / extras.skin_nbt_key。
 * 结果按 geo 路径缓存；没有 skins 表的枪返回空表（= 该枪不支持换皮）。</p>
 */
@OnlyIn(Dist.CLIENT)
public final class GunSkinCatalog {

    private GunSkinCatalog() {}

    public static final class Info {
        /** 皮肤 id（与 NBT 里存的值一致） */
        public final List<String> ids;
        /** 皮肤显示名（缺省用 id） */
        public final Map<String, String> names;
        /** 可选：每套皮肤独立的卡片图标贴图（皮肤卡物品显示） */
        public final Map<String, ResourceLocation> icons;
        /** 可选：每套皮肤独立的武器槽位/快捷栏 slot 贴图（换皮后武器图标切换） */
        public final Map<String, ResourceLocation> slots;
        /** 可选：每套皮肤排序权重 */
        public final Map<String, Integer> sorts;
        /** 存选择的 NBT 键名 */
        public String nbtKey;
        /** 可选：创意模式皮肤分组（缺省回落为武器命名空间） */
        public String group;
        /** 可选：同组内武器排序权重 */
        public int weaponSort;

        public Info() {
            this.ids = new ArrayList<>();
            this.names = new HashMap<>();
            this.icons = new HashMap<>();
            this.slots = new HashMap<>();
            this.sorts = new HashMap<>();
            this.nbtKey = "MeshSkin";
            this.group = "";
            this.weaponSort = 0;
        }

        private Info(
                List<String> ids,
                Map<String, String> names,
                String nbtKey,
                Map<String, ResourceLocation> icons,
                Map<String, ResourceLocation> slots,
                Map<String, Integer> sorts,
                String group,
                int weaponSort
        ) {
            this.ids = ids;
            this.names = names;
            this.nbtKey = nbtKey;
            this.icons = icons;
            this.slots = slots;
            this.sorts = sorts;
            this.group = group;
            this.weaponSort = weaponSort;
        }
    }

    public static final Info EMPTY_INFO = new Info(
            List.of(), Map.of(), "MeshSkin", Map.of(), Map.of(), Map.of(), "", 0);
    private static final ResourceLocation NO_GEO = new ResourceLocation("taczmeshloader", "__no_geo__");
    private static final java.util.concurrent.atomic.AtomicInteger CATALOG_VERSION =
            new java.util.concurrent.atomic.AtomicInteger(1);

    private static final Map<ResourceLocation, Info> CACHE = new java.util.concurrent.ConcurrentHashMap<>();

    /** 展示 id → geo 路径（由 GunDisplayInstanceMixin 在载入 poly_mesh 时登记）。 */
    private static final Map<ResourceLocation, ResourceLocation> DISPLAY_GEO = new java.util.concurrent.ConcurrentHashMap<>();
    private static final Map<ResourceLocation, ResourceLocation> MELEE_GEO = new java.util.concurrent.ConcurrentHashMap<>();
    private static final Map<ResourceLocation, Info> WEAPON_INFO_CACHE = new java.util.concurrent.ConcurrentHashMap<>();
    private static final Map<ResourceLocation, Boolean> RESOURCE_EXISTS_CACHE = new ConcurrentHashMap<>();

    private static volatile Map<ResourceLocation, ResourceLocation> PRELOADED_GUN_DISPLAY_GEO = Map.of();
    private static volatile Map<ResourceLocation, ResourceLocation> PRELOADED_MELEE_DISPLAY_GEO = Map.of();
    private static volatile Map<ResourceLocation, Info> PRELOADED_GEO_SKINS = Map.of();

    public static int version() {
        return CATALOG_VERSION.get();
    }

    /** Installs display/geo/skin catalogs prepared off-thread by MeshTextureWarmup. */
    public static void installPreloaded(
            Map<ResourceLocation, ResourceLocation> gunDisplays,
            Map<ResourceLocation, ResourceLocation> meleeDisplays,
            Map<ResourceLocation, Info> geoSkins
    ) {
        PRELOADED_GUN_DISPLAY_GEO = gunDisplays == null ? Map.of() : Map.copyOf(gunDisplays);
        PRELOADED_MELEE_DISPLAY_GEO = meleeDisplays == null ? Map.of() : Map.copyOf(meleeDisplays);
        Map<ResourceLocation, Info> mergedSkins = new HashMap<>();
        if (geoSkins != null) {
            for (Map.Entry<ResourceLocation, Info> entry : geoSkins.entrySet()) {
                ResourceLocation geo = entry.getKey();
                Info baseInfo = entry.getValue();
                List<TmlSkinAddonRegistry.AddonManifest> addons = TmlSkinAddonRegistry.findAddonsForGeo(geo);
                if (addons.isEmpty()) {
                    mergedSkins.put(geo, baseInfo);
                } else {
                    Info copy = copyInfo(baseInfo);
                    mergeAddonSkins(geo, copy, addons);
                    mergedSkins.put(geo, (copy.ids.isEmpty() && "MeshSkin".equals(copy.nbtKey)) ? EMPTY_INFO : copy);
                }
            }
        }
        for (ResourceLocation targetGeo : TmlSkinAddonRegistry.allTargetGeos()) {
            if (mergedSkins.containsKey(targetGeo)) continue;
            List<TmlSkinAddonRegistry.AddonManifest> addons = TmlSkinAddonRegistry.findAddonsForGeo(targetGeo);
            if (addons.isEmpty()) continue;
            Info info = new Info();
            mergeAddonSkins(targetGeo, info, addons);
            if (!info.ids.isEmpty()) {
                mergedSkins.put(targetGeo, info);
            }
        }
        PRELOADED_GEO_SKINS = Map.copyOf(mergedSkins);
        CACHE.clear();
        DISPLAY_GEO.values().removeIf(NO_GEO::equals);
        MELEE_GEO.clear();
        WEAPON_INFO_CACHE.clear();
        RESOURCE_EXISTS_CACHE.clear();
        CATALOG_VERSION.incrementAndGet();
        com.example.taczmeshloader.item.ModItems.invalidateSkinCardCache();
        com.example.taczmeshloader.item.SkinCardItem.clearClientIconCache();
    }

    private static Info copyInfo(@Nullable Info src) {
        Info out = new Info();
        if (src == null) return out;
        out.ids.addAll(src.ids);
        out.names.putAll(src.names);
        out.icons.putAll(src.icons);
        out.slots.putAll(src.slots);
        out.sorts.putAll(src.sorts);
        out.nbtKey = src.nbtKey;
        out.group = src.group;
        out.weaponSort = src.weaponSort;
        return out;
    }

    /**
     * Merges external cross-pack skin addon manifests onto {@code info} in deterministic addon order.
     * Reserved {@code "base"} and already-registered skin IDs are never overwritten (skipped with WARN).
     * When {@code info.ids} was empty and at least one addon skin is accepted, {@code "base"} is prepended
     * so the weapon becomes refittable and can always revert to base.
     */
    public static void mergeAddonSkins(
            @Nullable ResourceLocation geo,
            Info info,
            @Nullable List<TmlSkinAddonRegistry.AddonManifest> addons
    ) {
        if (info == null || addons == null || addons.isEmpty()) return;
        java.util.Set<String> seenIds = new java.util.LinkedHashSet<>(info.ids);
        boolean wasEmpty = info.ids.isEmpty();
        for (TmlSkinAddonRegistry.AddonManifest manifest : addons) {
            if (manifest == null || manifest.skins.isEmpty()) continue;
            for (TmlSkinAddonRegistry.AddonSkinEntry entry : manifest.skins) {
                if (entry == null || entry.id == null || entry.id.isBlank()) continue;
                if ("base".equals(entry.id) || seenIds.contains(entry.id)) {
                    org.apache.logging.log4j.LogManager.getLogger("MeshyLoader").warn(
                            "[TmlSkinAddon] Skipping duplicate or reserved skin id '{}' from addon {} for target_geo {}",
                            entry.id, manifest.addonId, geo);
                    continue;
                }
                if (wasEmpty) {
                    info.ids.add("base");
                    seenIds.add("base");
                    info.names.putIfAbsent("base", "base");
                    wasEmpty = false;
                }
                info.ids.add(entry.id);
                seenIds.add(entry.id);
                info.names.put(entry.id, (entry.name != null && !entry.name.isBlank()) ? entry.name : entry.id);
                if (entry.iconFile != null) {
                    info.icons.put(entry.id, entry.iconFile);
                }
                if (entry.slotFile != null) {
                    info.slots.put(entry.id, entry.slotFile);
                }
                if (entry.sort != null) {
                    info.sorts.put(entry.id, entry.sort);
                }
            }
        }
    }

    /** 载入 poly_mesh 时登记（客户端读不到 data/ 下的 index，只能这样把展示和 geo 关联起来）。 */
    public static void rememberDisplayGeo(ResourceLocation displayId, ResourceLocation geo) {
        if (displayId != null && geo != null) DISPLAY_GEO.put(displayId, geo);
    }

    /** 诊断用：前 N 次查表打印"走到哪一步、读到几张皮肤"（定位皮肤表读不到的原因）。 */
    private static final java.util.concurrent.atomic.AtomicInteger DBG = new java.util.concurrent.atomic.AtomicInteger(60);

    /** "取不到 geo"最多报几条（多了是噪音，见 forStack） */
    private static final java.util.concurrent.atomic.AtomicInteger GEO_MISS_LOG =
            new java.util.concurrent.atomic.AtomicInteger(3);

    private static void dbg(String msg) {
        if (!com.example.taczmeshloader.util.TmlDebug.ENABLED) return;
        if (DBG.getAndDecrement() > 0) {
            org.apache.logging.log4j.LogManager.getLogger("MeshyLoader").info("[SkinDbg] {}", msg);
        }
    }

    private static String dbgOfStack(ItemStack stack) {
        IGun gun = IGun.getIGunOrNull(stack);
        if (gun == null) return "gun=null(不是枪物品)";
        ResourceLocation displayId = gun.getGunDisplayId(stack);
        GunDisplay display = displayId == null ? null : ClientAssetsManager.INSTANCE.getGunDisplay(displayId);
        return "gunId=" + gun.getGunId(stack) + " displayId=" + displayId + " display=" + (display != null)
                + " model=" + (display == null ? "-" : String.valueOf(display.getModelLocation()));
    }

    /**
     * 模型归属判定：某个 mesh 模型（由 {@code modelGeo} 指明它从哪份 geo 载入）是否属于"当前手持这把枪"。
     *
     * <p>认可两种 geo：这把枪的**主模型 geo** 与它的 **LOD geo**（LOD 同样是 poly 模型，第一人称也会被渲染，
     * 只看主 geo 会把 LOD 那条路径误判成"别人的模型"）。任一 geo 解析不出来时**返回 true（不拦）**——
     * 宁可保持原行为，也不要让特效彻底不出现。</p>
     *
     * <p>用途：开火特效的归属校验。只比物品栈挡不住"某个界面拿别的栈渲染了我们的模型"的场合
     * （如 gunsmith 的改装界面会 3D 预览枪模），那会让手持 B 枪却撒出 A 枪的特效。</p>
     */
    public static boolean modelBelongsTo(ResourceLocation modelGeo, ItemStack held) {
        if (modelGeo == null) return true;          // 模型自己不知道出处 ⇒ 无从判断，不拦
        if (held == null || held.isEmpty()) return false;
        ResourceLocation main = geoOfStack(held);
        if (main != null && main.equals(modelGeo)) return true;
        ResourceLocation baseGeo = baseGeoOfStack(held);
        if (baseGeo != null && baseGeo.equals(modelGeo)) return true;
        IGun gun = IGun.getIGunOrNull(held);
        if (gun == null) return false;              // 手持根本不是枪 ⇒ 不可能是它的模型
        try {
            ResourceLocation dispId = gun.getGunDisplayId(held);
            GunDisplay pojo = dispId == null ? null : ClientAssetsManager.INSTANCE.getGunDisplay(dispId);
            if (pojo != null && pojo.getGunLod() != null && pojo.getGunLod().getModelLocation() != null) {
                ResourceLocation lm = pojo.getGunLod().getModelLocation();
                ResourceLocation lodGeo = new ResourceLocation(lm.getNamespace(),
                        "geo_models/" + lm.getPath() + ".json");
                return lodGeo.equals(modelGeo);
            }
        } catch (Throwable ignored) {
        }
        // ★ fail-closed：到这里就是"判不出属于手持这把枪" ⇒ 一律拦。
        //   原来这里是 `main == null`（判不出就放行），于是"geo 解析不到"会变成漏网口——
        //   可能导致手持其他武器时误触发上一把枪的开火特效。
        return false;
    }

    /** 枪物品 → geo 路径（对外）。取不到返回 null。开火特效"归属校验"用它比对模型身份。 */
    public static ResourceLocation geoOfStack(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return null;
        IGun gun = IGun.getIGunOrNull(stack);
        if (gun != null) return geoOf(stack, gun);
        if (com.example.taczmeshloader.item.SkinWeapon.isMelee(stack)) {
            ResourceLocation direct = LrtBridge.directMeleeModelGeo(stack);
            if (direct != null) return direct;
            ResourceLocation lookupId = LrtBridge.meleeDisplayLookupId(stack);
            if (lookupId != null) {
                ResourceLocation cached = MELEE_GEO.get(lookupId);
                if (cached != null) return NO_GEO.equals(cached) ? null : cached;
                ResourceLocation pre = PRELOADED_MELEE_DISPLAY_GEO.get(lookupId);
                if (pre != null) {
                    MELEE_GEO.put(lookupId, pre);
                    return pre;
                }
                String model = readStringField(new ResourceLocation(lookupId.getNamespace(),
                        "display/melee/" + lookupId.getPath() + ".json"), "model");
                ResourceLocation modelId = model == null ? null : ResourceLocation.tryParse(model);
                ResourceLocation resolved = modelId != null
                        ? new ResourceLocation(modelId.getNamespace(), "geo_models/" + modelId.getPath() + ".json")
                        : NO_GEO;
                MELEE_GEO.put(lookupId, resolved);
                return NO_GEO.equals(resolved) ? null : resolved;
            }
        }
        return null;
    }

    /**
     * Resolves the weapon's base (un-redirected) geo location even when an external
     * {@code tml_skin_addons} {@code "display"} override is active on {@code stack}.
     */
    @javax.annotation.Nullable
    public static ResourceLocation baseGeoOfStack(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return null;
        IGun gun = IGun.getIGunOrNull(stack);
        if (gun == null) return null;
        try {
            var instance = AddonGunDisplayRouter.getBaseGunDisplay(stack).orElse(null);
            if (instance instanceof GunDisplayIdAccess access) {
                ResourceLocation geo = resolveGunDisplayGeo(access.taczmeshloader$displayId());
                if (geo != null) return geo;
            }
        } catch (Throwable ignored) {
        }
        try {
            ResourceLocation displayId = gun.getGunDisplayId(stack);
            if (displayId != null && !"tacz:default".equals(displayId.toString())) {
                return resolveGunDisplayGeo(displayId);
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    public static Info forStack(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return EMPTY_INFO;
        IGun gun = IGun.getIGunOrNull(stack);
        ResourceLocation geo = (gun != null) ? baseGeoOfStack(stack) : null;
        if (geo == null) geo = geoOfStack(stack);
        if (geo == null) {
            // 只报前几条：别的枪包的枪本来就不在 TML 管辖内（一个整合包里几十把），逐把报纯属噪音
            if (com.example.taczmeshloader.util.TmlDebug.ENABLED && gun != null && GEO_MISS_LOG.getAndDecrement() > 0) {
                dbg("取不到 geo: gunId=" + gun.getGunId(stack) + " displayId=" + gun.getGunDisplayId(stack)
                        + " 已登记展示数=" + DISPLAY_GEO.size());
            }
            return EMPTY_INFO;
        }
        Info info = load(geo);
        if (com.example.taczmeshloader.util.TmlDebug.ENABLED) {
            dbg("weaponId=" + com.example.taczmeshloader.item.SkinWeapon.id(stack) + " geo=" + geo + " skins=" + info.ids.size() + " ids=" + info.ids);
        }
        return info;
    }

    private static ResourceLocation resolveGunDisplayGeo(ResourceLocation displayId) {
        if (displayId == null) return null;
        ResourceLocation geo = DISPLAY_GEO.get(displayId);
        if (geo != null) return NO_GEO.equals(geo) ? null : geo;
        ResourceLocation preloaded = PRELOADED_GUN_DISPLAY_GEO.get(displayId);
        if (preloaded != null) {
            DISPLAY_GEO.put(displayId, preloaded);
            return preloaded;
        }
        String model = readStringField(new ResourceLocation(displayId.getNamespace(),
                "display/guns/" + displayId.getPath() + ".json"), "model");
        ResourceLocation modelId = model == null ? null : ResourceLocation.tryParse(model);
        ResourceLocation resolved = modelId != null
                ? new ResourceLocation(modelId.getNamespace(), "geo_models/" + modelId.getPath() + ".json")
                : NO_GEO;
        DISPLAY_GEO.put(displayId, resolved);
        return NO_GEO.equals(resolved) ? null : resolved;
    }

    /**
     * 枪物品 → geo 路径。用 TaCZ 自己的入口 {@code TimelessAPI.getGunDisplay(stack)} 拿展示实例
     * （它内部会处理 NBT 里 {@code tacz:default} 的回落），再用实例的 displayId 查载入时登记的
     * 展示→geo 映射。绕开两件事：①枪物品 NBT 的 displayId 常是 tacz:default；
     * ②客户端资源管理器读不到 {@code data/} 下的 index 文件。
     */
    private static ResourceLocation geoOf(ItemStack stack, IGun gun) {
        try {
            var instance = com.tacz.guns.api.TimelessAPI.getGunDisplay(stack).orElse(null);
            if (instance instanceof GunDisplayIdAccess access) {
                ResourceLocation geo = resolveGunDisplayGeo(access.taczmeshloader$displayId());
                if (geo != null) return geo;
            }
        } catch (Throwable ignored) {
        }
        // 退化路径：物品 NBT 里若真有显示 id，就直接按它推 geo（读 assets/ 下的展示文件）
        try {
            ResourceLocation displayId = gun.getGunDisplayId(stack);
            if (displayId != null && !"tacz:default".equals(displayId.toString())) {
                return resolveGunDisplayGeo(displayId);
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /** 读一个 JSON（容忍 // 与 /* *\/ 注释）里的字符串字段，取不到返回 null。 */
    private static String readStringField(ResourceLocation json, String field) {
        try {
            var res = Minecraft.getInstance().getResourceManager().getResource(json);
            if (res.isEmpty()) return null;
            String text;
            try (var reader = new InputStreamReader(res.get().open(), java.nio.charset.StandardCharsets.UTF_8)) {
                StringBuilder sb = new StringBuilder();
                char[] buf = new char[4096];
                int n;
                while ((n = reader.read(buf)) > 0) sb.append(buf, 0, n);
                text = sb.toString();
            }
            JsonObject root = JsonParser.parseString(stripComments(text)).getAsJsonObject();
            return root.has(field) && root.get(field).isJsonPrimitive() ? root.get(field).getAsString() : null;
        } catch (Throwable t) {
            return null;
        }
    }

    /** 去掉 JSONC 注释（TaCZ 的展示文件里带 // 注释，Gson 严格解析会炸）。 */
    private static String stripComments(String text) {
        StringBuilder out = new StringBuilder(text.length());
        boolean inStr = false, inLine = false, inBlock = false;
        final int LF = 10, BACKSLASH = 92, QUOTE = 34, SLASH = 47, STAR = 42;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            char next = i + 1 < text.length() ? text.charAt(i + 1) : (char) 0;
            if (inLine) {
                if (c == LF) { inLine = false; out.append(c); }
                continue;
            }
            if (inBlock) {
                if (c == STAR && next == SLASH) { inBlock = false; i++; }
                continue;
            }
            if (inStr) {
                out.append(c);
                if (c == BACKSLASH) {
                    if (i + 1 < text.length()) out.append(text.charAt(++i));
                } else if (c == QUOTE) {
                    inStr = false;
                }
                continue;
            }
            if (c == QUOTE) { inStr = true; out.append(c); continue; }
            if (c == SLASH && next == SLASH) { inLine = true; i++; continue; }
            if (c == SLASH && next == STAR) { inBlock = true; i++; continue; }
            out.append(c);
        }
        return out.toString();
    }

    private static Info toCachedInfo(@Nullable ResourceLocation geo, @Nullable JsonObject extras) {
        List<TmlSkinAddonRegistry.AddonManifest> addons = TmlSkinAddonRegistry.findAddonsForGeo(geo);
        if (extras == null && addons.isEmpty()) return EMPTY_INFO;
        Info info = new Info();
        try {
            fillSkinInfo(extras, info);
        } catch (RuntimeException ignored) {
        }
        mergeAddonSkins(geo, info, addons);
        return (info.ids.isEmpty() && "MeshSkin".equals(info.nbtKey)) ? EMPTY_INFO : info;
    }

    private static Info load(ResourceLocation geo) {
        Info cached = CACHE.get(geo);
        if (cached != null) return cached;
        Info preloaded = PRELOADED_GEO_SKINS.get(geo);
        if (preloaded != null) {
            CACHE.put(geo, preloaded);
            return preloaded;
        }
        TmlGunpackScanner.CachedGeoExtras scanned = TmlGunpackScanner.lookupCachedGeoExtras(geo);
        if (scanned != null) {
            Info info = toCachedInfo(geo, scanned.extras());
            CACHE.put(geo, info);
            return info;
        }
        Info info = EMPTY_INFO;
        try {
            var res = Minecraft.getInstance().getResourceManager().getResource(geo);
            if (!res.isPresent()) dbg("资源不存在: " + geo);
            if (res.isPresent()) {
                try (var is = res.get().open()) {
                    info = toCachedInfo(geo, TmlGunpackScanner.extractGeoExtras(is));
                }
            } else if (!TmlSkinAddonRegistry.findAddonsForGeo(geo).isEmpty()) {
                info = toCachedInfo(geo, null);
            }
        } catch (Throwable ignored) {
        }
        CACHE.put(geo, info);
        return info;
    }

    /** Name lookups must not build another object tree for the embedded FX meshes. */
    static void readSkinInfo(java.io.Reader input, Info info) throws java.io.IOException {
        var reader = new com.google.gson.stream.JsonReader(input);
        reader.setLenient(true); // Same JSONC tolerance as JsonParser.parseReader(Reader).
        JsonObject extras = null;
        reader.beginObject();
        while (reader.hasNext()) {
            String field = reader.nextName();
            if (!"extras".equals(field)) { reader.skipValue(); continue; }
            extras = null;
            if (reader.peek() != com.google.gson.stream.JsonToken.BEGIN_OBJECT) { reader.skipValue(); continue; }
            extras = new JsonObject();
            reader.beginObject();
            while (reader.hasNext()) {
                String key = reader.nextName();
                if ("skins".equals(key)
                        || "skin_nbt_key".equals(key)
                        || "skin_group".equals(key)
                        || "skin_sort".equals(key)) {
                    extras.add(key, JsonParser.parseReader(reader));
                } else reader.skipValue();
            }
            reader.endObject();
        }
        reader.endObject();
        if (reader.peek() != com.google.gson.stream.JsonToken.END_DOCUMENT)
            throw new com.google.gson.JsonSyntaxException("Trailing geo content");
        fillSkinInfo(extras, info);
    }

    /** The melee FX loader already has this JSON. Retain only the tiny catalog, never the mesh tree. */
    public static void rememberGeoSkins(ResourceLocation geo, JsonObject extras) {
        if (geo == null) return;
        CACHE.put(geo, toCachedInfo(geo, extras));
    }

    @Nullable
    public static ResourceLocation normalizeTextureLocation(@Nullable String raw) {
        if (raw == null || raw.isBlank()) return null;
        ResourceLocation rl = ResourceLocation.tryParse(raw.trim());
        if (rl == null) return null;
        String path = rl.getPath();
        if (!path.startsWith("textures/")) {
            path = "textures/" + path;
        }
        if (!TmlNativeImageIO.hasImageExtension(path)) {
            path = path + ".png";
        }
        return ResourceLocation.tryBuild(rl.getNamespace(), path);
    }

    public static void fillSkinsElement(JsonElement skinsEl, Info info) {
        if (skinsEl == null || !skinsEl.isJsonArray()) return;
        JsonArray arr = skinsEl.getAsJsonArray();
        for (JsonElement el : arr) {
            if (!el.isJsonObject()) continue;
            JsonObject o = el.getAsJsonObject();
            if (!o.has("id")) continue;
            String id = o.get("id").getAsString();
            info.ids.add(id);
            info.names.put(id, o.has("name") && o.get("name").isJsonPrimitive() ? o.get("name").getAsString() : id);
            if (o.has("icon") && o.get("icon").isJsonPrimitive()) {
                ResourceLocation iconLoc = normalizeTextureLocation(o.get("icon").getAsString());
                if (iconLoc != null) info.icons.put(id, iconLoc);
            }
            if (o.has("slot") && o.get("slot").isJsonPrimitive()) {
                ResourceLocation slotLoc = normalizeTextureLocation(o.get("slot").getAsString());
                if (slotLoc != null) info.slots.put(id, slotLoc);
            }
            if (o.has("sort") && o.get("sort").isJsonPrimitive()) {
                try {
                    info.sorts.put(id, o.get("sort").getAsInt());
                } catch (Exception ignored) {
                }
            }
        }
    }

    private static void fillSkinInfo(JsonObject extras, Info info) {
        if (extras != null) {
            if (extras.has("skin_nbt_key") && extras.get("skin_nbt_key").isJsonPrimitive()) {
                info.nbtKey = extras.get("skin_nbt_key").getAsString();
            }
            if (extras.has("skin_group") && extras.get("skin_group").isJsonPrimitive()) {
                info.group = extras.get("skin_group").getAsString().trim();
            }
            if (extras.has("skin_sort") && extras.get("skin_sort").isJsonPrimitive()) {
                try {
                    info.weaponSort = extras.get("skin_sort").getAsInt();
                } catch (Exception ignored) {
                }
            }
            fillSkinsElement(extras.get("skins"), info);
        }
    }

    /**
     * 改装界面用：这把枪能换皮肤才返回皮肤表，否则 null（界面据此画 TaCZ 的"斜杠"槽）。
     * "能换"= 皮肤表里至少 2 套（第 1 套是默认皮肤/原皮，没有别的可换就等于不支持）。
     */
    public static Info refittable(ItemStack gunStack) {
        if (gunStack == null || gunStack.isEmpty() || com.example.taczmeshloader.item.SkinWeapon.id(gunStack) == null) return null;
        try {
            Info info = forStack(gunStack);
            return info.ids.size() >= 2 ? info : null;
        } catch (Throwable t) {
            return null;
        }
    }

    /** 资源包重载后清缓存（保留预载索引，由 MeshTextureWarmup.apply 原子替换，避免重载监听顺序竞争）。 */
    public static void invalidate() {
        CACHE.clear();
        DISPLAY_GEO.clear();
        MELEE_GEO.clear();
        WEAPON_INFO_CACHE.clear();
        RESOURCE_EXISTS_CACHE.clear();
        CATALOG_VERSION.incrementAndGet();
        com.example.taczmeshloader.item.ModItems.invalidateSkinCardCache();
        com.example.taczmeshloader.item.SkinCardItem.clearClientIconCache();
    }

    /** 枪 id → 皮肤表（拿这把枪的物品栈去查，命中缓存）。 */
    public static Info ofGun(ResourceLocation gunId) {
        if (gunId == null) return EMPTY_INFO;
        Info cached = WEAPON_INFO_CACHE.get(gunId);
        if (cached != null) return cached;
        try {
            boolean loadedReady = !com.tacz.guns.api.TimelessAPI.getAllClientGunIndex().isEmpty();
            if (com.tacz.guns.api.TimelessAPI.getClientGunIndex(gunId).isPresent()) {
                ItemStack stack = com.tacz.guns.api.item.builder.GunItemBuilder.create().setId(gunId).build();
                Info resolved = stack.isEmpty() ? EMPTY_INFO : forStack(stack);
                WEAPON_INFO_CACHE.put(gunId, resolved);
                return resolved;
            }
            if (net.minecraftforge.fml.ModList.get() != null && net.minecraftforge.fml.ModList.get().isLoaded("lrtactical")) {
                Boolean meleeReady = LrtBridge.hasMeleeIndexes();
                loadedReady = loadedReady || Boolean.TRUE.equals(meleeReady);
                ItemStack meleeStack = LrtBridge.createMeleeStack(gunId);
                if (meleeStack != null) {
                    Info resolved = forStack(meleeStack);
                    WEAPON_INFO_CACHE.put(gunId, resolved);
                    return resolved;
                }
            }
            ItemStack stack = com.tacz.guns.api.item.builder.GunItemBuilder.create().setId(gunId).build();
            Info resolved = stack.isEmpty() ? EMPTY_INFO : forStack(stack);
            if (loadedReady || !resolved.ids.isEmpty()) {
                WEAPON_INFO_CACHE.put(gunId, resolved);
            }
            return resolved;
        } catch (Throwable t) {
            return EMPTY_INFO;
        }
    }

    /** 皮肤的显示名（查不到就回落成 id 本身）。 */
    public static String skinName(ResourceLocation gunId, String skinId) {
        if (skinId == null || skinId.isEmpty()) return "";
        Info info = ofGun(gunId);
        return info.names.getOrDefault(skinId, skinId);
    }

    /** 枪的显示名（读枪包 index 里的 name 本地化键）。 */
    public static String gunName(ResourceLocation gunId) {
        if (gunId == null) return "";
        try {
            if (net.minecraftforge.fml.ModList.get() != null && net.minecraftforge.fml.ModList.get().isLoaded("lrtactical")) {
                String meleeName = LrtBridge.meleeLocalizedName(gunId);
                if (meleeName != null) return meleeName;
                String thrName = LrtBridge.throwableLocalizedName(gunId);
                if (thrName != null) return thrName;
            }
            return com.tacz.guns.api.TimelessAPI.getClientGunIndex(gunId).map(index -> {
                String key = index.getName();
                if (key == null || key.isEmpty()) return gunId.toString();
                String localized = net.minecraft.network.chat.Component.translatable(key).getString();
                return localized.isEmpty() || localized.equals(key) ? gunId.toString() : localized;
            }).orElse(gunId.toString());
        } catch (Throwable t) {
            return gunId.toString();
        }
    }

    /** 该枪存皮肤选择用的 NBT 键（拿物品本体查，比按 id 造栈更稳）。 */
    public static String nbtKeyOfGun(ItemStack gunStack) {
        if (gunStack == null || gunStack.isEmpty()) return "MeshSkin";
        try {
            return forStack(gunStack).nbtKey;
        } catch (Throwable t) {
            return "MeshSkin";
        }
    }

    /** 该枪存皮肤选择用的 NBT 键（geo extras 可覆盖，默认 MeshSkin）。 */
    public static String nbtKey(ResourceLocation gunId) {
        return ofGun(gunId).nbtKey;
    }

    @Nullable
    public static ResourceLocation skinIcon(@Nullable ResourceLocation weaponId, @Nullable String skinId) {
        if (weaponId == null || skinId == null || skinId.isEmpty()) return null;
        return ofGun(weaponId).icons.get(skinId);
    }

    @Nullable
    public static ResourceLocation skinSlot(@Nullable ResourceLocation weaponId, @Nullable String skinId) {
        if (weaponId == null || skinId == null || skinId.isEmpty()) return null;
        return ofGun(weaponId).slots.get(skinId);
    }

    @Nullable
    public static ResourceLocation skinSlotForStack(@Nullable ItemStack weaponStack) {
        if (weaponStack == null || weaponStack.isEmpty() || weaponStack.getTag() == null) return null;
        try {
            Info info = refittable(weaponStack);
            if (info == null || info.slots.isEmpty()) return null;
            String skin = weaponStack.getTag().getString(info.nbtKey);
            if (skin.isEmpty() || (!info.ids.isEmpty() && skin.equals(info.ids.get(0)))) return null;
            return info.slots.get(skin);
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static boolean clientResourceExists(@Nullable ResourceLocation loc) {
        if (loc == null) return false;
        Boolean cached = RESOURCE_EXISTS_CACHE.get(loc);
        if (cached != null) return cached;
        boolean exists = false;
        try {
            Minecraft mc = Minecraft.getInstance();
            if (mc != null && mc.getResourceManager() != null) {
                exists = mc.getResourceManager().getResource(loc).isPresent();
            }
        } catch (Throwable ignored) {
        }
        RESOURCE_EXISTS_CACHE.put(loc, exists);
        return exists;
    }

    @Nullable
    public static ResourceLocation weaponSlotFallback(@Nullable ResourceLocation weaponId) {
        if (weaponId == null) return null;
        try {
            if (com.tacz.guns.api.TimelessAPI.getClientGunIndex(weaponId).isPresent()) {
                ItemStack stack = com.tacz.guns.api.item.builder.GunItemBuilder.create().setId(weaponId).build();
                if (!stack.isEmpty()) {
                    var disp = com.tacz.guns.api.TimelessAPI.getGunDisplay(stack).orElse(null);
                    if (disp != null && disp.getSlotTexture() != null) {
                        return disp.getSlotTexture();
                    }
                }
            }
            if (net.minecraftforge.fml.ModList.get() != null && net.minecraftforge.fml.ModList.get().isLoaded("lrtactical")) {
                ResourceLocation meleeSlot = LrtBridge.meleeSlotTexture(weaponId);
                if (meleeSlot != null) return meleeSlot;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /** Isolated bridge so JVM verification of GunSkinCatalog never links LRTactical when absent. */
    private static final class LrtBridge {
        @Nullable
        static ResourceLocation meleeSlotTexture(ResourceLocation weaponId) {
            for (var index : me.xjqsh.lrtactical.api.LrTacticalAPI.getMeleeIndexes()) {
                if (weaponId.equals(index.getId())) {
                    var disp = me.xjqsh.lrtactical.api.LrTacticalAPI.getMeleeDisplay(index.createItemStack()).orElse(null);
                    return disp != null ? disp.getSlotTexture() : null;
                }
            }
            return null;
        }
        static ResourceLocation directMeleeModelGeo(ItemStack stack) {
            var display = me.xjqsh.lrtactical.api.LrTacticalAPI.getMeleeDisplay(stack).orElse(null);
            if (display != null && display.getModel() instanceof com.example.taczmeshloader.lrtactical.LrPolyMeshModel model) {
                return model.geoLocation();
            }
            return null;
        }

        static ResourceLocation meleeDisplayLookupId(ItemStack stack) {
            var display = me.xjqsh.lrtactical.api.LrTacticalAPI.getMeleeDisplay(stack).orElse(null);
            ResourceLocation lookupId = display != null && display.getId() != null ? display.getId() : null;
            if (lookupId == null) {
                var melee = me.xjqsh.lrtactical.api.item.IMeleeWeapon.of(stack);
                if (melee != null) {
                    ResourceLocation dispId = melee.getDisplayId(stack);
                    if (dispId != null && !me.xjqsh.lrtactical.api.item.IMeleeWeapon.EMPTY.equals(dispId)) {
                        lookupId = dispId;
                    }
                }
                if (lookupId == null) {
                    lookupId = com.example.taczmeshloader.item.SkinWeapon.id(stack);
                }
            }
            return lookupId;
        }

        static boolean hasMeleeIndexes() {
            return !me.xjqsh.lrtactical.api.LrTacticalAPI.getMeleeIndexes().isEmpty();
        }

        static ItemStack createMeleeStack(ResourceLocation gunId) {
            for (var index : me.xjqsh.lrtactical.api.LrTacticalAPI.getMeleeIndexes()) {
                if (gunId.equals(index.getId())) {
                    return index.createItemStack();
                }
            }
            return null;
        }

        static String meleeLocalizedName(ResourceLocation gunId) {
            for (var index : me.xjqsh.lrtactical.api.LrTacticalAPI.getMeleeIndexes()) {
                if (gunId.equals(index.getId())) {
                    return net.minecraft.network.chat.Component.translatable(index.getName()).getString();
                }
            }
            return null;
        }

        static String throwableLocalizedName(ResourceLocation itemId) {
            for (var index : me.xjqsh.lrtactical.api.LrTacticalAPI.getThrowableIndexes()) {
                if (itemId.equals(index.getId())) {
                    return net.minecraft.network.chat.Component.translatable(index.getDescriptionId()).getString();
                }
            }
            return null;
        }
    }
}
