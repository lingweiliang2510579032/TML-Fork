package com.example.taczmeshloader.charm;

import com.example.taczmeshloader.util.TmlItemData;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.neoforged.fml.ModList;

import javax.annotation.Nullable;
import java.lang.ref.WeakReference;
import java.lang.reflect.Method;

/**
 * Soft compatibility bridge for Brainlayers ({@code brainlayers:bead_artwork}) on MC 1.21.1 NeoForge.
 * Uses {@link DataComponents#CUSTOM_DATA} via {@link TmlItemData} with zero compile-time dependency
 * on {@code com.brainlayers.*}.
 */
public final class BrainlayersCharmCompat {

    public static final String BRAINLAYERS_MOD_ID = "brainlayers";
    public static final ResourceLocation BEAD_ARTWORK_ITEM_ID =
            ResourceLocation.fromNamespaceAndPath(BRAINLAYERS_MOD_ID, "bead_artwork");
    public static final ResourceLocation SENTINEL_CHARM_ID =
            ResourceLocation.fromNamespaceAndPath("taczmeshloader", "brainlayers_bead");
    public static final String TAG_GUN_CHARM_ITEM = "TmlCharmItem";
    public static final String NATIVE_DECORATION_KEY = "BeadbroadBeadDecoration";
    public static final String CATEGORY_ID = "brainlayers";
    public static final int MAX_GRID_SIZE = 128;

    private static volatile boolean reflectionInit = false;
    @Nullable private static volatile Method paletteRgbMethod = null;
    @Nullable private static volatile Method paletteLegacyPixelsMethod = null;

    private static final int[] FALLBACK_RGB = {
            0xF8F8F8, 0x1A1A1A, 0xD93A3A, 0xF28C28,
            0xF2D43B, 0x45B357, 0x3A9BD9, 0x4257C9,
            0x8E4EC6, 0xE67FB4, 0x8F5A38, 0x8A8A8A,
            0xC8C8C8, 0x6BE0DC, 0xB6F07D, 0xF7B279
    };

    public record BeadGrid(int width, int height, int[] argbPixels, int contentHash) {}
    private record CachedRef(@Nullable WeakReference<CustomData> dataRef, @Nullable BeadGrid grid) {}

    private static volatile CachedRef lastCachedGrid = new CachedRef(null, null);

    private BrainlayersCharmCompat() {}

    public static void clearCaches() {
        lastCachedGrid = new CachedRef(null, null);
    }

    public static boolean isLoaded() {
        try {
            return ModList.get() != null && ModList.get().isLoaded(BRAINLAYERS_MOD_ID);
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean isBeadArtwork(@Nullable ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        try {
            ResourceLocation key = BuiltInRegistries.ITEM.getKey(stack.getItem());
            return BEAD_ARTWORK_ITEM_ID.equals(key);
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean hasGunExternalCharm(@Nullable ItemStack gunStack) {
        CompoundTag tag = TmlItemData.getTag(gunStack);
        return tag != null && tag.contains(TAG_GUN_CHARM_ITEM, Tag.TAG_COMPOUND);
    }

    @Nullable
    public static CompoundTag readGunCharmItemTag(@Nullable ItemStack gunStack) {
        CompoundTag tag = TmlItemData.getTag(gunStack);
        if (tag == null || !tag.contains(TAG_GUN_CHARM_ITEM, Tag.TAG_COMPOUND)) return null;
        CompoundTag entry = tag.getCompound(TAG_GUN_CHARM_ITEM);
        return entry.isEmpty() ? null : entry;
    }

    public static ItemStack readGunCharmItem(@Nullable ItemStack gunStack) {
        CompoundTag entry = readGunCharmItemTag(gunStack);
        if (entry == null) return ItemStack.EMPTY;
        String idStr = entry.getString("id");
        ResourceLocation id = ResourceLocation.tryParse(idStr);
        if (id == null) return ItemStack.EMPTY;
        Item item = BuiltInRegistries.ITEM.getOptional(id).orElse(null);
        if (item == null) return ItemStack.EMPTY;
        ItemStack stack = new ItemStack(item, 1);
        if (entry.contains("data", Tag.TAG_COMPOUND)) {
            TmlItemData.setTag(stack, entry.getCompound("data"));
        }
        return stack;
    }

    public static void writeGunCharmItem(ItemStack gunStack, @Nullable ItemStack charmStack) {
        if (gunStack == null || gunStack.isEmpty()) return;
        if (charmStack == null || charmStack.isEmpty()) {
            TmlItemData.updateTag(gunStack, tag -> tag.remove(TAG_GUN_CHARM_ITEM));
            return;
        }
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(charmStack.getItem());
        CompoundTag entry = new CompoundTag();
        entry.putString("id", id.toString());
        CompoundTag data = TmlItemData.getTag(charmStack);
        if (data != null && !data.isEmpty()) {
            entry.put("data", data);
        }
        TmlItemData.updateTag(gunStack, tag -> tag.put(TAG_GUN_CHARM_ITEM, entry));
    }

    /** Zero-allocation identity fast-path resolver for per-frame charm rendering. */
    @Nullable
    public static BeadGrid resolveEquippedBeadGridCached(@Nullable ItemStack gunStack) {
        CustomData cd = TmlItemData.rawCustomData(gunStack);
        if (cd == null || cd.isEmpty()) return null;
        CachedRef snap = lastCachedGrid;
        if (snap.dataRef != null && snap.dataRef.get() == cd) {
            return snap.grid;
        }
        CompoundTag root = cd.copyTag();
        BeadGrid parsed = null;
        if (root.contains(TAG_GUN_CHARM_ITEM, Tag.TAG_COMPOUND)) {
            CompoundTag entry = root.getCompound(TAG_GUN_CHARM_ITEM);
            if (entry.contains("data", Tag.TAG_COMPOUND)) {
                parsed = extractBeadDataFromTag(entry.getCompound("data"));
            }
        } else if (root.contains(NATIVE_DECORATION_KEY, Tag.TAG_COMPOUND)) {
            parsed = readNativeBeadDecorationGrid(root.getCompound(NATIVE_DECORATION_KEY));
        }
        lastCachedGrid = new CachedRef(new WeakReference<>(cd), parsed);
        return parsed;
    }

    @Nullable
    private static BeadGrid readNativeBeadDecorationGrid(CompoundTag dec) {
        if (dec.contains("Artwork", Tag.TAG_COMPOUND)) {
            CompoundTag art = dec.getCompound("Artwork");
            if (art.contains("components", Tag.TAG_COMPOUND)) {
                CompoundTag comps = art.getCompound("components");
                if (comps.contains("minecraft:custom_data", Tag.TAG_COMPOUND)) {
                    BeadGrid g = extractBeadDataFromTag(comps.getCompound("minecraft:custom_data"));
                    if (g != null) return g;
                }
            }
            if (art.contains("tag", Tag.TAG_COMPOUND)) {
                BeadGrid g = extractBeadDataFromTag(art.getCompound("tag"));
                if (g != null) return g;
            }
        }
        return extractBeadDataFromTag(dec);
    }

    @Nullable
    public static BeadGrid extractBeadData(@Nullable ItemStack artworkStack) {
        return extractBeadDataFromTag(TmlItemData.getTag(artworkStack));
    }

    @Nullable
    public static BeadGrid extractBeadDataFromTag(@Nullable CompoundTag tag) {
        if (tag == null || tag.isEmpty()) return null;
        int[] rawPixels = readRawPixels(tag);
        if (rawPixels == null || rawPixels.length == 0) return null;

        int width = tag.contains("Width", Tag.TAG_INT) ? tag.getInt("Width") : 0;
        int height = tag.contains("Height", Tag.TAG_INT) ? tag.getInt("Height") : 0;
        int size = tag.contains("Size", Tag.TAG_INT) ? tag.getInt("Size") : 0;
        if (width <= 0 || height <= 0) {
            if (size > 0 && size * size == rawPixels.length) {
                width = size;
                height = size;
            } else {
                int root = (int) Math.round(Math.sqrt(rawPixels.length));
                if (root > 0 && root * root == rawPixels.length) {
                    width = root;
                    height = root;
                } else {
                    return null;
                }
            }
        }
        if (width < 1 || height < 1 || width > MAX_GRID_SIZE || height > MAX_GRID_SIZE) return null;
        if (rawPixels.length != width * height) return null;

        int minX = width, minY = height, maxX = -1, maxY = -1;
        for (int y = 0; y < height; y++) {
            int rowOff = y * width;
            for (int x = 0; x < width; x++) {
                if (rawPixels[rowOff + x] > 0) {
                    if (x < minX) minX = x;
                    if (x > maxX) maxX = x;
                    if (y < minY) minY = y;
                    if (y > maxY) maxY = y;
                }
            }
        }
        if (maxX < minX || maxY < minY) return null;

        int outW = maxX - minX + 1;
        int outH = maxY - minY + 1;
        int[] argb = new int[outW * outH];
        int hash = 0x811c9dc5;
        hash = (hash ^ outW) * 0x01000193;
        hash = (hash ^ outH) * 0x01000193;

        for (int y = 0; y < outH; y++) {
            int srcRow = (minY + y) * width;
            int dstRow = y * outW;
            for (int x = 0; x < outW; x++) {
                int raw = rawPixels[srcRow + minX + x];
                int color = raw > 0 ? (0xFF000000 | (resolvePaletteRgb(raw - 1) & 0x00FFFFFF)) : 0;
                argb[dstRow + x] = color;
                hash = (hash ^ color) * 0x01000193;
            }
        }
        return new BeadGrid(outW, outH, argb, hash);
    }

    @Nullable
    public static String describeDimensions(@Nullable ItemStack artworkStack) {
        BeadGrid grid = extractBeadData(artworkStack);
        return grid == null ? null : (grid.width() + "×" + grid.height());
    }

    @Nullable
    private static int[] readRawPixels(CompoundTag tag) {
        if (tag.contains("Pixels", Tag.TAG_INT_ARRAY)) {
            return tag.getIntArray("Pixels");
        }
        if (tag.contains("Pixels", Tag.TAG_BYTE_ARRAY)) {
            byte[] legacy = tag.getByteArray("Pixels");
            ensureReflection();
            Method legacyFn = paletteLegacyPixelsMethod;
            if (legacyFn != null) {
                try {
                    Object res = legacyFn.invoke(null, (Object) legacy);
                    if (res instanceof int[] arr) return arr;
                } catch (Throwable ignored) {
                }
            }
            int[] out = new int[legacy.length];
            for (int i = 0; i < legacy.length; i++) {
                int b = legacy[i] & 0xFF;
                out[i] = b > 0 ? (4096 + b) : 0;
            }
            return out;
        }
        return null;
    }

    private static int resolvePaletteRgb(int paletteIndex) {
        ensureReflection();
        Method rgbFn = paletteRgbMethod;
        if (rgbFn != null) {
            try {
                Object res = rgbFn.invoke(null, paletteIndex);
                if (res instanceof Integer rgb) return rgb & 0x00FFFFFF;
            } catch (Throwable ignored) {
            }
        }
        int idx = paletteIndex >= 4096 ? paletteIndex - 4096 : paletteIndex;
        return idx >= 0 ? FALLBACK_RGB[idx % FALLBACK_RGB.length] : 0xFFFFFF;
    }

    private static void ensureReflection() {
        if (reflectionInit) return;
        synchronized (BrainlayersCharmCompat.class) {
            if (reflectionInit) return;
            try {
                Class<?> paletteCls = Class.forName("com.brainlayers.content.pegboard.BeadPalette");
                paletteRgbMethod = paletteCls.getMethod("rgb", int.class);
                paletteLegacyPixelsMethod = paletteCls.getMethod("legacyPixels", byte[].class);
            } catch (Throwable ignored) {
                paletteRgbMethod = null;
                paletteLegacyPixelsMethod = null;
            } finally {
                reflectionInit = true;
            }
        }
    }
}
