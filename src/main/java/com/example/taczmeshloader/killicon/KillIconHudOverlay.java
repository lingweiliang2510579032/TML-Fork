package com.example.taczmeshloader.killicon;

import com.example.taczmeshloader.TacZMeshLoaderMod;
import com.example.taczmeshloader.charm.CharmCatalog;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.LayeredDraw;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundSource;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;

import javax.annotation.Nullable;
import java.io.ByteArrayInputStream;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Killer-only animated HUD Kill Icon overlay positioned safely above the hotbar
 * and outside the crosshair safety box (MC 1.21.1 NeoForge).
 */
@OnlyIn(Dist.CLIENT)
public final class KillIconHudOverlay implements LayeredDraw.Layer {

    public static final int CROSSHAIR_SAFE_HALF_EXTENT = 18;
    public static final int SURVIVAL_HOTBAR_CLEARANCE_PX = 54;
    public static final int CREATIVE_HOTBAR_CLEARANCE_PX = 34;

    public static final KillIconHudOverlay INSTANCE = new KillIconHudOverlay();

    private static volatile ActiveBanner activeBanner;
    private static final Map<ResourceLocation, ResourceLocation> RESOLVED_TEX_CACHE = new ConcurrentHashMap<>();

    private KillIconHudOverlay() {}

    public static void onRegisterGuiLayers(RegisterGuiLayersEvent event) {
        event.registerAbove(
                VanillaGuiLayers.CROSSHAIR,
                ResourceLocation.fromNamespaceAndPath(TacZMeshLoaderMod.MOD_ID, "tml_killicon_banner"),
                INSTANCE
        );
    }

    public static void onClientLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        clear();
    }

    public static void clear() {
        activeBanner = null;
        RESOLVED_TEX_CACHE.clear();
    }

    public static void trigger(
            ResourceLocation iconId,
            @Nullable String skinId,
            int streakCount,
            boolean headshot
    ) {
        KillIconDefinition def = KillIconRegistry.getDefinition(iconId);
        if (def == null) return;
        ResourceLocation tex = def.resolveTexture(skinId, streakCount, headshot);
        if (tex == null) return;

        float[] tint = def.resolveColorScale(skinId);
        activeBanner = new ActiveBanner(
                tex,
                def.width,
                def.height,
                def.yPercent,
                def.durationSec,
                clampColor(tint[0]),
                clampColor(tint[1]),
                clampColor(tint[2]),
                System.nanoTime()
        );

        ResourceLocation soundId = def.resolveSound(skinId);
        if (soundId != null) {
            Minecraft mc = Minecraft.getInstance();
            if (mc != null && mc.getSoundManager() != null) {
                try {
                    mc.getSoundManager().play(new SimpleSoundInstance(
                            soundId,
                            SoundSource.PLAYERS,
                            def.soundVolume,
                            def.soundPitch,
                            SoundInstance.createUnseededRandom(),
                            false,
                            0,
                            SoundInstance.Attenuation.NONE,
                            0.0, 0.0, 0.0,
                            true
                    ));
                } catch (Throwable ignored) {
                }
            }
        }
    }

    @Override
    public void render(GuiGraphics guiGraphics, DeltaTracker deltaTracker) {
        ActiveBanner banner = activeBanner;
        if (banner == null) return;
        if (!drawBanner(banner, guiGraphics, guiGraphics.guiWidth(), guiGraphics.guiHeight())) {
            activeBanner = null;
        }
    }

    private static boolean drawBanner(ActiveBanner banner, GuiGraphics guiGraphics, int screenW, int screenH) {
        float elapsed = (System.nanoTime() - banner.startNanos()) / 1_000_000_000.0f;
        if (elapsed < 0.0f || elapsed >= banner.durationSec()) {
            return false;
        }

        float fadeInDur = Math.min(0.22f, banner.durationSec() * 0.25f);
        float fadeOutDur = Math.min(0.35f, banner.durationSec() * 0.30f);
        float tIn = fadeInDur > 0.0f ? clamp01(elapsed / fadeInDur) : 1.0f;
        float tOut = fadeOutDur > 0.0f ? clamp01((banner.durationSec() - elapsed) / fadeOutDur) : 1.0f;
        float ease = 1.0f - (float) Math.pow(1.0f - tIn, 3.0);
        float alpha = Math.min(ease, tOut);
        if (alpha <= 0.01f) return true;

        float scalePop = 1.0f + (1.0f - ease) * 0.14f;
        int scaledW = Math.max(1, Math.round(banner.width() * scalePop));
        int scaledH = Math.max(1, Math.round(banner.height() * scalePop));

        Minecraft mc = Minecraft.getInstance();
        int bottomClearance = (mc != null && mc.gameMode != null && mc.gameMode.canHurtPlayer())
                ? SURVIVAL_HOTBAR_CLEARANCE_PX
                : CREATIVE_HOTBAR_CLEARANCE_PX;

        BannerRect rect = computeSafeBannerRect(screenW, screenH, scaledW, scaledH, banner.yPercent(), bottomClearance);
        if (rect.width <= 0 || rect.height <= 0) return true;

        int safeY0 = screenH / 2 - CROSSHAIR_SAFE_HALF_EXTENT;
        int safeY1 = screenH / 2 + CROSSHAIR_SAFE_HALF_EXTENT;
        int slidePx = Math.round((1.0f - ease) * 12.0f);
        int drawY = rect.y;
        if (rect.bottom() <= safeY0) {
            drawY = Math.max(0, rect.y - slidePx);
        } else if (rect.y >= screenH / 2) {
            drawY = Math.max(safeY1, rect.y - Math.round((1.0f - ease) * 5.0f));
        }

        ResourceLocation drawTex = resolveClientTexture(banner.texture());
        if (drawTex == null) return true;

        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShaderColor(banner.colorR(), banner.colorG(), banner.colorB(), alpha);
        try {
            guiGraphics.blit(
                    drawTex,
                    rect.x, drawY,
                    0.0f, 0.0f,
                    rect.width, rect.height,
                    rect.width, rect.height
            );
        } finally {
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
            RenderSystem.disableBlend();
        }
        return true;
    }

    @Nullable
    private static ResourceLocation resolveClientTexture(@Nullable ResourceLocation loc) {
        if (loc == null) return null;
        ResourceLocation cached = RESOLVED_TEX_CACHE.get(loc);
        if (cached != null) return cached;
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) return null;
        try {
            if (mc.getResourceManager() != null && mc.getResourceManager().getResource(loc).isPresent()) {
                RESOLVED_TEX_CACHE.put(loc, loc);
                return loc;
            }
        } catch (Throwable ignored) {
        }
        byte[] bytes = CharmCatalog.readTaczAssetBytes(loc);
        if (bytes != null) {
            try {
                NativeImage img = NativeImage.read(new ByteArrayInputStream(bytes));
                String safePath = "dynamic/killicon_hud/" + loc.getNamespace() + "_"
                        + loc.getPath().replaceAll("[^a-z0-9_.-]", "_");
                ResourceLocation dynId = ResourceLocation.tryBuild(TacZMeshLoaderMod.MOD_ID, safePath);
                if (dynId != null) {
                    mc.getTextureManager().register(dynId, new DynamicTexture(img));
                    RESOLVED_TEX_CACHE.put(loc, dynId);
                    return dynId;
                }
                img.close();
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    public static BannerRect computeSafeBannerRect(
            int screenW,
            int screenH,
            int rawWidth,
            int rawHeight,
            float yPercent,
            int bottomClearancePx
    ) {
        if (screenW <= 0 || screenH <= 0 || rawWidth <= 0 || rawHeight <= 0) {
            return new BannerRect(0, 0, 0, 0);
        }
        int maxAvailW = Math.max(1, screenW - 8);
        int maxAvailH = Math.max(1, screenH - 8);
        int w = rawWidth;
        int h = rawHeight;
        if (w > maxAvailW) {
            float ratio = (float) maxAvailW / w;
            w = maxAvailW;
            h = Math.max(1, Math.round(h * ratio));
        }
        if (h > maxAvailH) {
            float ratio = (float) maxAvailH / h;
            h = maxAvailH;
            w = Math.max(1, Math.round(w * ratio));
        }

        float yFrac = KillIconDefinition.normalizePercentFraction(yPercent);
        int cx = screenW / 2;
        int cy = screenH / 2;

        if (yFrac >= 0.65f) {
            int minTop = cy + CROSSHAIR_SAFE_HALF_EXTENT;
            int maxBottom = Math.max(minTop + 8, screenH - Math.max(24, bottomClearancePx));
            int availH = Math.max(8, maxBottom - minTop);
            if (h > availH) {
                float ratio = (float) availH / h;
                h = availH;
                w = Math.max(1, Math.round(w * ratio));
            }
            int x = clampInt((screenW - w) / 2, 0, Math.max(0, screenW - w));
            int y = (yFrac >= 0.75f)
                    ? Math.max(minTop, maxBottom - h)
                    : clampInt(Math.round(screenH * yFrac), minTop, Math.max(minTop, maxBottom - h));
            return new BannerRect(x, y, w, h);
        }

        int x = clampInt((screenW - w) / 2, 0, Math.max(0, screenW - w));
        int y = clampInt(Math.round(screenH * yFrac), 0, Math.max(0, screenH - h));
        int safeX0 = cx - CROSSHAIR_SAFE_HALF_EXTENT;
        int safeY0 = cy - CROSSHAIR_SAFE_HALF_EXTENT;
        int safeX1 = cx + CROSSHAIR_SAFE_HALF_EXTENT;
        int safeY1 = cy + CROSSHAIR_SAFE_HALF_EXTENT;
        if (!rectsOverlap(x, y, w, h, safeX0, safeY0, safeX1, safeY1)) {
            return new BannerRect(x, y, w, h);
        }
        int roomAbove = Math.max(0, safeY0);
        int roomBelow = Math.max(0, screenH - safeY1);
        if (yFrac >= 0.5f && roomBelow >= h) return new BannerRect(x, safeY1, w, h);
        if (roomAbove >= h) return new BannerRect(x, safeY0 - h, w, h);
        if (roomBelow >= h) return new BannerRect(x, safeY1, w, h);
        return new BannerRect(0, 0, 0, 0);
    }

    private static boolean rectsOverlap(int x, int y, int w, int h, int rx0, int ry0, int rx1, int ry1) {
        return x < rx1 && (x + w) > rx0 && y < ry1 && (y + h) > ry0;
    }

    private static int clampInt(int val, int min, int max) {
        return Math.max(min, Math.min(max, val));
    }

    private static float clamp01(float v) {
        return v < 0.0f ? 0.0f : Math.min(1.0f, v);
    }

    private static float clampColor(float v) {
        return Float.isFinite(v) ? Math.max(0.0f, Math.min(1.0f, v)) : 1.0f;
    }

    public record BannerRect(int x, int y, int width, int height) {
        public int bottom() {
            return y + height;
        }
    }

    private record ActiveBanner(
            ResourceLocation texture,
            int width,
            int height,
            float yPercent,
            float durationSec,
            float colorR,
            float colorG,
            float colorB,
            long startNanos
    ) {}
}
