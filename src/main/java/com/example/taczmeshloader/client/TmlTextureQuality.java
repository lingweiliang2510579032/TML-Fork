package com.example.taczmeshloader.client;

import com.example.taczmeshloader.nzmfx.ExGunFxProfile;
import com.example.taczmeshloader.util.TmlDebug;
import com.mojang.blaze3d.platform.NativeImage;
import com.tacz.guns.compat.oculus.OculusCompat;
import net.minecraft.client.GraphicsStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Dynamic graphics-mode texture resolution scaler for TML-managed gunpack textures.
 * Keeps SimpleTexture class identity intact so Oculus PBR and Shadow GPU routes remain compatible.
 */
@Mod.EventBusSubscriber(modid = "taczmeshloader", value = Dist.CLIENT)
public final class TmlTextureQuality {

    private static final class TrackedInfo {
        volatile int origWidth;
        volatile int origHeight;
        volatile int appliedCap;
        volatile boolean reloadInPlace;

        TrackedInfo(int origWidth, int origHeight, int appliedCap, boolean reloadInPlace) {
            this.origWidth = origWidth;
            this.origHeight = origHeight;
            this.appliedCap = appliedCap;
            this.reloadInPlace = reloadInPlace;
        }
    }

    private static final Logger LOG = LogManager.getLogger("MeshyLoader");
    private static final Set<String> MANAGED_NAMESPACES = ConcurrentHashMap.newKeySet();
    private static final Set<ResourceLocation> PROTECTED_TEXTURES = ConcurrentHashMap.newKeySet();
    private static final Set<ResourceLocation> SURFACE_PROTECTED_TEXTURES = ConcurrentHashMap.newKeySet();
    private static final ConcurrentHashMap<ResourceLocation, int[]> FLIPBOOK_GRIDS = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<ResourceLocation, TrackedInfo> TRACKED = new ConcurrentHashMap<>();
    private static final Integer EXPLICIT_CAP = parseExplicitCap();
    private static volatile int lastObservedCap = -1;

    private TmlTextureQuality() {}

    private static Integer parseExplicitCap() {
        String raw = System.getProperty("tml.maxTextureSize");
        if (raw == null || raw.isBlank()) return null;
        try {
            int val = Integer.parseInt(raw.trim());
            return val >= 128 ? val : null;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    public static void registerNamespace(String namespace) {
        if (TmlPackOwnership.isOwnedNamespace(namespace)) {
            MANAGED_NAMESPACES.add(namespace);
        }
    }

    public static void clearTracking() {
        TRACKED.clear();
        MANAGED_NAMESPACES.clear();
        lastObservedCap = maxDimension();
    }

    public static int maxDimension() {
        if (EXPLICIT_CAP != null) return EXPLICIT_CAP;
        if (!com.example.taczmeshloader.config.TmlClientConfig.textureQualityScalingEnabled()) {
            return Integer.MAX_VALUE;
        }
        int configured = com.example.taczmeshloader.config.TmlClientConfig.textureMaxResolution();
        if (configured >= 256) return configured;
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.options == null) return 1024;
        GraphicsStatus status = mc.options.graphicsMode().get();
        if (status == GraphicsStatus.FAST) return 512;
        if (status == GraphicsStatus.FABULOUS) return 2048;
        return isShaderActive() ? 1024 : 2048;
    }

    private static boolean isShaderActive() {
        try {
            return OculusCompat.isUsingRenderPack();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean isShadowGpuProtected(ResourceLocation loc) {
        try {
            for (ResourceLocation protectedLoc : ExGunFxProfile.get().shadowGpuTextures()) {
                if (loc.equals(protectedLoc)) return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    public static void protectTexture(ResourceLocation loc) {
        addNormalizedLocation(PROTECTED_TEXTURES, loc);
    }

    public static void protectSurfaceTexture(ResourceLocation loc) {
        addNormalizedLocation(SURFACE_PROTECTED_TEXTURES, loc);
    }

    private static void addNormalizedLocation(Set<ResourceLocation> target, ResourceLocation loc) {
        if (loc == null) return;
        target.add(loc);
        String path = loc.getPath();
        if (!path.startsWith("textures/") || !TmlNativeImageIO.hasImageExtension(path)) {
            String norm = path.startsWith("textures/") ? path : ("textures/" + path);
            if (!TmlNativeImageIO.hasImageExtension(norm)) norm = norm + ".png";
            target.add(new ResourceLocation(loc.getNamespace(), norm));
        }
    }

    public static void registerFlipbookGrid(ResourceLocation loc, int cols, int rows) {
        if (loc == null || cols <= 0 || rows <= 0 || (cols == 1 && rows == 1)) return;
        int[] grid = new int[]{cols, rows};
        mergeFlipbookGrid(loc, grid);
        String path = loc.getPath();
        if (!path.startsWith("textures/") || !TmlNativeImageIO.hasImageExtension(path)) {
            String norm = path.startsWith("textures/") ? path : ("textures/" + path);
            if (!TmlNativeImageIO.hasImageExtension(norm)) norm = norm + ".png";
            mergeFlipbookGrid(new ResourceLocation(loc.getNamespace(), norm), grid);
        }
    }

    private static void mergeFlipbookGrid(ResourceLocation key, int[] grid) {
        FLIPBOOK_GRIDS.merge(key, grid, (a, b) -> new int[]{Math.max(a[0], b[0]), Math.max(a[1], b[1])});
    }

    public static int[] getFlipbookGrid(ResourceLocation loc) {
        return loc != null ? FLIPBOOK_GRIDS.get(loc) : null;
    }

    private static boolean isNativeOrFxExcludedPath(String lowerPath) {
        return lowerPath.contains("native_materials/")
                || lowerPath.contains("inspection_characters/")
                || lowerPath.contains("native/characters/")
                || lowerPath.contains("nativefx/")
                || lowerPath.contains("textures/source/")
                || lowerPath.contains("textures/fx_");
    }

    private static boolean isUiOrIconExcludedPath(String lowerPath) {
        return lowerPath.contains("/hud/")
                || lowerPath.contains("/gui/")
                || lowerPath.contains("/icon/")
                || lowerPath.contains("/slot/")
                || lowerPath.contains("/skin_card/")
                || lowerPath.contains("/font/")
                || lowerPath.contains("/colormap/")
                || lowerPath.contains("/killfx/")
                || lowerPath.contains("/killicon/")
                || lowerPath.contains("/charm/")
                || lowerPath.endsWith("_icon.png")
                || lowerPath.startsWith("textures/gui/")
                || lowerPath.startsWith("textures/font/");
    }

    public static boolean isManagedTexture(ResourceLocation loc) {
        if (loc == null || !TmlPackOwnership.isOwnedTexture(loc)) return false;
        String path = loc.getPath().toLowerCase(Locale.ROOT);
        if (!TmlNativeImageIO.hasImageExtension(path)) return false;
        if (isNativeOrFxExcludedPath(path) || isUiOrIconExcludedPath(path)) return false;
        if (PROTECTED_TEXTURES.contains(loc) || SURFACE_PROTECTED_TEXTURES.contains(loc) || isShadowGpuProtected(loc)) {
            return false;
        }
        if (path.contains("/effect/")
                || path.contains("/attachment/") || path.contains("/attachments/")
                || path.contains("/scope") || path.contains("/sight") || path.contains("/reticle")
                || path.contains("/division") || path.contains("/ocular") || path.contains("/lens")
                || path.contains("/fx/") || path.contains("/particle/") || path.contains("/surface/source_glass_")
                || path.contains("banner")
                || path.startsWith("textures/misc/")
                || path.startsWith("optifine/") || path.startsWith("shaders/")) {
            return false;
        }
        return true;
    }

    public static boolean shouldScale(ResourceLocation loc) {
        return com.example.taczmeshloader.config.TmlClientConfig.textureQualityScalingEnabled()
                && isManagedTexture(loc);
    }

    public static void markExplicitInTextureManager(ResourceLocation loc) {
        if (loc == null || !TmlPackOwnership.isOwnedTexture(loc)) return;
        String path = loc.getPath().toLowerCase(Locale.ROOT);
        if (isNativeOrFxExcludedPath(path) || isUiOrIconExcludedPath(path)
                || PROTECTED_TEXTURES.contains(loc) || SURFACE_PROTECTED_TEXTURES.contains(loc)
                || isShadowGpuProtected(loc)) {
            return;
        }
        registerNamespace(loc.getNamespace());
        TRACKED.compute(loc, (k, prev) -> {
            if (prev == null) return new TrackedInfo(0, 0, maxDimension(), true);
            prev.reloadInPlace = true;
            return prev;
        });
    }

    static boolean isNormalMap(ResourceLocation loc) {
        if (loc == null) return false;
        String path = loc.getPath().toLowerCase(Locale.ROOT);
        return path.endsWith("_n.png")
                || (path.contains("/surface/") && (path.endsWith("_normal.png") || path.endsWith("_n_source.png")));
    }

    public static void trackCachedResolution(ResourceLocation loc, int loadedW, int loadedH, int cap) {
        if (loc == null || !shouldScale(loc)) return;
        String lower = loc.getPath().toLowerCase(Locale.ROOT);
        boolean isPbrSidecar = lower.endsWith("_n.png") || lower.endsWith("_s.png");
        int origHintW = (cap > 0 && cap < 2048 && loadedW == cap) ? 2048 : loadedW;
        int origHintH = (cap > 0 && cap < 2048 && loadedH == cap) ? 2048 : loadedH;
        TRACKED.compute(loc, (k, prev) -> {
            if (prev == null) return new TrackedInfo(origHintW, origHintH, cap, !isPbrSidecar);
            prev.origWidth = Math.max(prev.origWidth, origHintW);
            prev.origHeight = Math.max(prev.origHeight, origHintH);
            prev.appliedCap = cap;
            if (!isPbrSidecar) prev.reloadInPlace = true;
            return prev;
        });
        lastObservedCap = cap;
    }

    public static NativeImage scaleIfNeeded(ResourceLocation loc, NativeImage src) {
        if (src == null || !shouldScale(loc)) return src;
        int w = src.getWidth(), h = src.getHeight();
        int cap = maxDimension();
        if (cap == Integer.MAX_VALUE) return src;
        boolean isPbrSidecar = loc.getPath().toLowerCase(Locale.ROOT).endsWith("_n.png")
                || loc.getPath().toLowerCase(Locale.ROOT).endsWith("_s.png");
        TRACKED.compute(loc, (k, prev) -> {
            if (prev == null) return new TrackedInfo(w, h, cap, !isPbrSidecar);
            prev.origWidth = Math.max(prev.origWidth, w);
            prev.origHeight = Math.max(prev.origHeight, h);
            prev.appliedCap = cap;
            if (!isPbrSidecar) prev.reloadInPlace = true;
            return prev;
        });
        lastObservedCap = cap;

        int[] grid = getFlipbookGrid(loc);
        int cols = grid != null ? Math.max(1, grid[0]) : 1;
        int rows = grid != null ? Math.max(1, grid[1]) : 1;
        int frameW = Math.max(1, w / cols);
        int frameH = Math.max(1, h / rows);
        if ((frameW <= 256 && frameH <= 256) || (frameW <= cap && frameH <= cap)) {
            if (grid != null && (cols > 1 || rows > 1) && TmlDebug.ENABLED) {
                LOG.info("[TmlTextureQuality] Preserved flipbook {} ({}x{}, grid {}x{}, frame {}x{}, cap={})",
                        loc, w, h, cols, rows, frameW, frameH, cap);
            }
            return src;
        }

        int shift = 0;
        while ((frameW >> shift) > cap || (frameH >> shift) > cap) shift++;
        int dstW;
        int dstH;
        if (grid != null && (cols > 1 || rows > 1)) {
            dstW = Math.max(cols, Math.max(1, frameW >> shift) * cols);
            dstH = Math.max(rows, Math.max(1, frameH >> shift) * rows);
        } else {
            dstW = Math.max(1, w >> shift);
            dstH = Math.max(1, h >> shift);
        }
        if (dstW >= w && dstH >= h) return src;

        NativeImage dst = new NativeImage(src.format(), dstW, dstH, false);
        src.resizeSubRectTo(0, 0, w, h, dst);
        if (isNormalMap(loc) && dst.format() == NativeImage.Format.RGBA) {
            renormalizeNormalMap(dst);
        }
        src.close();
        return dst;
    }

    private static void renormalizeNormalMap(NativeImage img) {
        int w = img.getWidth(), h = img.getHeight();
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int abgr = img.getPixelRGBA(x, y);
                int r = abgr & 0xFF;
                int g = (abgr >>> 8) & 0xFF;
                int b = (abgr >>> 16) & 0xFF;
                int a = abgr & 0xFF000000;
                float nx = r * (2.0f / 255.0f) - 1.0f;
                float ny = g * (2.0f / 255.0f) - 1.0f;
                float nz = b * (2.0f / 255.0f) - 1.0f;
                float lenSq = nx * nx + ny * ny + nz * nz;
                if (lenSq > 1e-6f) {
                    float inv = (float) (1.0 / Math.sqrt(lenSq));
                    int nr = Math.max(0, Math.min(255, Math.round((nx * inv * 0.5f + 0.5f) * 255.0f)));
                    int ng = Math.max(0, Math.min(255, Math.round((ny * inv * 0.5f + 0.5f) * 255.0f)));
                    int nb = Math.max(0, Math.min(255, Math.round((nz * inv * 0.5f + 0.5f) * 255.0f)));
                    img.setPixelRGBA(x, y, a | (nb << 16) | (ng << 8) | nr);
                }
            }
        }
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.options == null || mc.getResourceManager() == null) return;
        int currentCap = maxDimension();
        int prevCap = lastObservedCap;
        if (prevCap < 0) {
            lastObservedCap = currentCap;
            return;
        }
        if (currentCap == prevCap || TRACKED.isEmpty()) return;
        lastObservedCap = currentCap;
        int minThreshold = Math.min(prevCap, currentCap);
        List<ResourceLocation> reloadTargets = new ArrayList<>();
        for (var entry : TRACKED.entrySet()) {
            TrackedInfo info = entry.getValue();
            int[] grid = getFlipbookGrid(entry.getKey());
            int origMax = (grid != null && (grid[0] > 1 || grid[1] > 1))
                    ? Math.max(Math.max(1, info.origWidth / grid[0]), Math.max(1, info.origHeight / grid[1]))
                    : Math.max(info.origWidth, info.origHeight);
            if (origMax > minThreshold && info.appliedCap != currentCap) {
                if (info.reloadInPlace) {
                    reloadTargets.add(entry.getKey());
                } else {
                    TmlAsyncTexturePreloader.enqueueDecodeOnly(mc.getResourceManager(), entry.getKey());
                }
            }
        }
        if (!reloadTargets.isEmpty()) {
            TmlAsyncTexturePreloader.enqueueQualityReload(mc.getResourceManager(), reloadTargets);
        }
    }
}
