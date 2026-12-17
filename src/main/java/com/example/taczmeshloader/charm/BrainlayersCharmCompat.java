package com.example.taczmeshloader.charm;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.registries.ForgeRegistries;

import javax.annotation.Nullable;
import java.lang.reflect.Method;

/**
 * Soft compatibility bridge for the Brainlayers perler bead mod ({@code brainlayers:bead_artwork}).
 *
 * <p>Uses zero compile-time dependency on {@code com.brainlayers.*} so TML-Fork runs cleanly
 * whether or not Brainlayers (or Brainlayers Reforged) is installed. All data helpers are
 * server-safe and avoid referencing client-only classes.</p>
 */
public final class BrainlayersCharmCompat {

    public static final String BRAINLAYERS_MOD_ID = "brainlayers";
    public static final ResourceLocation BEAD_ARTWORK_ITEM_ID =
            ResourceLocation.tryBuild(BRAINLAYERS_MOD_ID, "bead_artwork");
    public static final ResourceLocation SENTINEL_CHARM_ID =
            ResourceLocation.tryBuild("taczmeshloader", "brainlayers_bead");
    public static final String TAG_GUN_CHARM_ITEM = "TmlCharmItem";
    public static final String NATIVE_DECORATION_KEY = "BeadbroadBeadDecoration";
    public static final String CATEGORY_ID = "brainlayers";
    public static final int MAX_GRID_SIZE = 128;

    private static volatile boolean reflectionInit = false;
    @Nullable
    private static volatile Method paletteRgbMethod = null;
    @Nullable
    private static volatile Method paletteLegacyPixelsMethod = null;

    // Classic 16-color fallback palette used only if Brainlayers' BeadPalette class cannot be reflected.
    private static final int[] FALLBACK_RGB = {
            0xF8F8F8, 0x1A1A1A, 0xD93A3A, 0xF28C28,
            0xF2D43B, 0x45B357, 0x3A9BD9, 0x4257C9,
            0x8E4EC6, 0xE67FB4, 0x8F5A38, 0x8A8A8A,
            0xC8C8C8, 0x6BE0DC, 0xB6F07D, 0xF7B279
    };

    public record BeadGrid(int width, int height, int[] argbPixels, int contentHash) {}

    private BrainlayersCharmCompat() {}

    public static boolean isLoaded() {
        try {
            return ModList.get() != null && ModList.get().isLoaded(BRAINLAYERS_MOD_ID);
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean isBeadArtwork(@Nullable ItemStack stack) {
        if (stack == null || stack.isEmpty() || BEAD_ARTWORK_ITEM_ID == null) {
            return false;
        }
        try {
            ResourceLocation key = ForgeRegistries.ITEMS.getKey(stack.getItem());
            return BEAD_ARTWORK_ITEM_ID.equals(key);
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean hasGunExternalCharm(@Nullable ItemStack gunStack) {
        if (gunStack == null || gunStack.isEmpty()) return false;
        CompoundTag tag = gunStack.getTag();
        return tag != null && tag.contains(TAG_GUN_CHARM_ITEM, Tag.TAG_COMPOUND);
    }

    @Nullable
    public static CompoundTag readGunCharmItemTag(@Nullable ItemStack gunStack) {
        if (gunStack == null || gunStack.isEmpty()) return null;
        CompoundTag tag = gunStack.getTag();
        if (tag == null || !tag.contains(TAG_GUN_CHARM_ITEM, Tag.TAG_COMPOUND)) return null;
        CompoundTag itemTag = tag.getCompound(TAG_GUN_CHARM_ITEM);
        return itemTag.isEmpty() ? null : itemTag;
    }

    public static ItemStack readGunCharmItem(@Nullable ItemStack gunStack) {
        CompoundTag itemTag = readGunCharmItemTag(gunStack);
        if (itemTag == null) return ItemStack.EMPTY;
        try {
            ItemStack loaded = ItemStack.of(itemTag);
            return loaded.isEmpty() ? ItemStack.EMPTY : loaded;
        } catch (Throwable ignored) {
            return ItemStack.EMPTY;
        }
    }

    public static void writeGunCharmItem(ItemStack gunStack, @Nullable ItemStack charmStack) {
        if (gunStack == null || gunStack.isEmpty()) return;
        if (charmStack == null || charmStack.isEmpty()) {
            CompoundTag tag = gunStack.getTag();
            if (tag != null) {
                tag.remove(TAG_GUN_CHARM_ITEM);
                if (tag.isEmpty()) {
                    gunStack.setTag(null);
                }
            }
            return;
        }
        ItemStack single = charmStack.copy();
        single.setCount(1);
        CompoundTag saved = single.save(new CompoundTag());
        gunStack.getOrCreateTag().put(TAG_GUN_CHARM_ITEM, saved);
    }

    private record CachedRef(@Nullable java.lang.ref.WeakReference<CompoundTag> tagRef, @Nullable BeadGrid grid) {}
    private static volatile CachedRef lastCachedGrid = new CachedRef(null, null);
    private static volatile CachedRef lastNativeGrid = new CachedRef(null, null);

    public static void clearCaches() {
        lastCachedGrid = new CachedRef(null, null);
        lastNativeGrid = new CachedRef(null, null);
    }

    /**
     * Zero-allocation fast-path resolver for per-frame rendering of an equipped
     * {@code TmlCharmItem} Brainlayers bead artwork on a gun stack.
     */
    @Nullable
    public static BeadGrid resolveEquippedBeadGridCached(@Nullable ItemStack gunStack) {
        if (gunStack == null || gunStack.isEmpty()) return null;
        CompoundTag root = gunStack.getTag();
        if (root == null) return null;
        if (root.contains(TAG_GUN_CHARM_ITEM, Tag.TAG_COMPOUND)) {
            CompoundTag itemTag = root.getCompound(TAG_GUN_CHARM_ITEM);
            CachedRef snap = lastCachedGrid;
            if (snap.tagRef != null && snap.tagRef.get() == itemTag) {
                return snap.grid;
            }
            BeadGrid parsed = null;
            if (itemTag.contains("tag", Tag.TAG_COMPOUND)) {
                parsed = extractBeadDataFromTag(itemTag.getCompound("tag"));
            }
            if (parsed == null) {
                try {
                    ItemStack loaded = ItemStack.of(itemTag);
                    if (!loaded.isEmpty()) {
                        parsed = extractBeadData(loaded);
                    }
                } catch (Throwable ignored) {
                }
            }
            lastCachedGrid = new CachedRef(new java.lang.ref.WeakReference<>(itemTag), parsed);
            return parsed;
        }
        if (root.contains(NATIVE_DECORATION_KEY, Tag.TAG_COMPOUND)) {
            CompoundTag decTag = root.getCompound(NATIVE_DECORATION_KEY);
            CachedRef snap = lastNativeGrid;
            if (snap.tagRef != null && snap.tagRef.get() == decTag) {
                return snap.grid;
            }
            BeadGrid parsed = readNativeBeadDecorationGrid(gunStack);
            lastNativeGrid = new CachedRef(new java.lang.ref.WeakReference<>(decTag), parsed);
            return parsed;
        }
        return null;
    }

    /**
     * Reads a Brainlayers bead artwork decorated directly via Brainlayers' own smithing recipe
     * ({@code BeadbroadBeadDecoration}), so weapons decorated natively also render as charms when
     * no TML charm is equipped.
     */
    @Nullable
    public static BeadGrid readNativeBeadDecorationGrid(@Nullable ItemStack gunStack) {
        if (gunStack == null || gunStack.isEmpty()) return null;
        CompoundTag root = gunStack.getTag();
        if (root == null || !root.contains(NATIVE_DECORATION_KEY, Tag.TAG_COMPOUND)) {
            return null;
        }
        CompoundTag dec = root.getCompound(NATIVE_DECORATION_KEY);
        if (dec.contains("Artwork", Tag.TAG_COMPOUND)) {
            CompoundTag artTag = dec.getCompound("Artwork");
            if (artTag.contains("tag", Tag.TAG_COMPOUND)) {
                BeadGrid nested = extractBeadDataFromTag(artTag.getCompound("tag"));
                if (nested != null) return nested;
            }
            try {
                ItemStack art = ItemStack.of(artTag);
                if (!art.isEmpty()) {
                    BeadGrid fromItem = extractBeadData(art);
                    if (fromItem != null) return fromItem;
                }
            } catch (Throwable ignored) {
            }
        }
        return extractBeadDataFromTag(dec);
    }

    @Nullable
    public static BeadGrid extractBeadData(@Nullable ItemStack artworkStack) {
        if (artworkStack == null || artworkStack.isEmpty()) return null;
        return extractBeadDataFromTag(artworkStack.getTag());
    }

    @Nullable
    public static BeadGrid extractBeadDataFromTag(@Nullable CompoundTag tag) {
        if (tag == null || tag.isEmpty()) return null;

        int[] rawPixels = readRawPixels(tag);
        if (rawPixels == null || rawPixels.length == 0) {
            return null;
        }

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

        if (width < 1 || height < 1 || width > MAX_GRID_SIZE || height > MAX_GRID_SIZE) {
            return null;
        }
        if (rawPixels.length != width * height) {
            return null;
        }

        // Crop empty outer margins so hanging jump-ring attaches cleanly to row 0.
        int minX = width;
        int minY = height;
        int maxX = -1;
        int maxY = -1;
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
        if (maxX < minX || maxY < minY) {
            return null;
        }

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

    /** Formats a human-readable pixel grid dimension string (e.g. {@code 16×16}). */
    @Nullable
    public static String describeDimensions(@Nullable ItemStack artworkStack) {
        BeadGrid grid = extractBeadData(artworkStack);
        if (grid == null) return null;
        return grid.width() + "×" + grid.height();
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
                    if (res instanceof int[] arr) {
                        return arr;
                    }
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
                if (res instanceof Integer rgb) {
                    return rgb & 0x00FFFFFF;
                }
            } catch (Throwable ignored) {
            }
        }
        int idx = paletteIndex >= 4096 ? paletteIndex - 4096 : paletteIndex;
        if (idx >= 0) {
            return FALLBACK_RGB[idx % FALLBACK_RGB.length];
        }
        return 0xFFFFFF;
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
