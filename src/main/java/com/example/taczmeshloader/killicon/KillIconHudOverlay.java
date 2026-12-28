package com.example.taczmeshloader.killicon;

import com.example.taczmeshloader.killfx.KillFxHudOverlay;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundSource;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import net.minecraftforge.client.event.RegisterGuiOverlaysEvent;
import net.minecraftforge.client.gui.overlay.ForgeGui;
import net.minecraftforge.client.gui.overlay.IGuiOverlay;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;

import javax.annotation.Nullable;

/**
 * Killer-only animated HUD Kill Icon overlay positioned cleanly above the hotbar.
 */
@OnlyIn(Dist.CLIENT)
public final class KillIconHudOverlay implements IGuiOverlay {

    public static final KillIconHudOverlay INSTANCE = new KillIconHudOverlay();

    private static volatile KillFxHudOverlay.ActiveBanner activeBanner;

    private KillIconHudOverlay() {}

    public static void onRegisterGuiOverlays(RegisterGuiOverlaysEvent event) {
        event.registerAbove(VanillaGuiOverlay.CROSSHAIR.id(), "tml_killicon_banner", INSTANCE);
    }

    public static void clear() {
        activeBanner = null;
    }

    public static void trigger(
            ResourceLocation iconId,
            @Nullable String skinId,
            int streakCount,
            boolean headshot) {
        KillIconDefinition def = KillIconRegistry.getDefinition(iconId);
        if (def == null) return;
        ResourceLocation tex = def.resolveTexture(skinId, streakCount, headshot);
        if (tex == null) return;

        float[] tint = def.resolveColorScale(skinId);
        activeBanner = new KillFxHudOverlay.ActiveBanner(
                tex,
                def.width,
                def.height,
                def.yPercent,
                def.durationSec,
                clampColor(tint[0]),
                clampColor(tint[1]),
                clampColor(tint[2]),
                System.nanoTime());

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
                            true));
                } catch (Throwable ignored) {
                }
            }
        }
    }

    @Override
    public void render(ForgeGui gui, GuiGraphics guiGraphics, float partialTick, int screenW, int screenH) {
        KillFxHudOverlay.ActiveBanner banner = activeBanner;
        if (banner == null) return;
        if (!KillFxHudOverlay.drawBanner(banner, guiGraphics, screenW, screenH)) {
            activeBanner = null;
        }
    }

    private static float clampColor(float v) {
        return Float.isFinite(v) ? Math.max(0.0f, Math.min(1.0f, v)) : 1.0f;
    }
}
