package com.example.taczmeshloader.lrtactical;

import com.mojang.blaze3d.systems.RenderSystem;
import me.xjqsh.lrtactical.api.item.IMeleeWeapon;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.gui.LayeredDraw;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;

/**
 * Data-driven HUD overlay rendering {@code tml_melee_skill.hud} gauges and ready prompts
 * for LRTactical melee weapons (registered above HOTBAR so it stays active in 1P).
 */
@OnlyIn(Dist.CLIENT)
public final class LrMeleeSkillHudOverlay implements LayeredDraw.Layer {

    public static final LrMeleeSkillHudOverlay INSTANCE = new LrMeleeSkillHudOverlay();

    private LrMeleeSkillHudOverlay() {}

    public static void onRegisterGuiLayers(RegisterGuiLayersEvent event) {
        event.registerAbove(VanillaGuiLayers.HOTBAR, ResourceLocation.fromNamespaceAndPath("taczmeshloader", "tml_melee_skill_hud"), INSTANCE);
    }

    @Override
    public void render(GuiGraphics g, DeltaTracker deltaTracker) {
        float partialTick = deltaTracker.getGameTimeDeltaPartialTick(false);
        int sw = g.guiWidth();
        int sh = g.guiHeight();
        Minecraft mc = Minecraft.getInstance();
        if (mc.options.hideGui || mc.screen != null) return;
        LocalPlayer player = mc.player;
        if (player == null || player.isSpectator()) return;

        ItemStack stack = player.getMainHandItem();
        if (stack.isEmpty() || !(stack.getItem() instanceof IMeleeWeapon melee)) return;

        ResourceLocation weaponId = melee.getId(stack);
        MeleeSkillRegistry.SkillSpec spec = MeleeSkillRegistry.get(weaponId);
        MeleeSkillRegistry.RushSpec rushSpec = MeleeSkillRegistry.getRush(weaponId);

        MeleeSkillRegistry.SkillSpec heavySpec = (spec != null && spec.hud != null) ? spec : null;
        if (heavySpec != null) {
            renderHeavySkillHud(g, stack, weaponId, heavySpec, partialTick, sw, sh);
        }
        if (rushSpec != null && rushSpec.hud != null) {
            renderRushSkillHud(mc, g, stack, weaponId, rushSpec, sw, sh, heavySpec);
        }
    }

    private static void renderRushSkillHud(Minecraft mc, GuiGraphics g, ItemStack stack,
                                           ResourceLocation weaponId, MeleeSkillRegistry.RushSpec rushSpec,
                                           int sw, int sh, MeleeSkillRegistry.SkillSpec heavySpec) {
        MeleeSkillRegistry.RushHudSpec hud = rushSpec.hud;
        if (hud == null) return;
        Font font = mc.font;
        var tag = com.example.taczmeshloader.util.TmlItemData.getTag(stack);
        String skinId = (tag != null && tag.contains("MeshSkin")) ? tag.getString("MeshSkin") : "";
        int accentRgb = rushSpec.vfx.colorForSkin(weaponId, skinId);
        long remMs = LrMeleeSkillClient.getRushCooldownRemainingMs(weaponId);
        boolean ready = remMs <= 0L && !LrMeleeSkillClient.isRushActive();
        float cdFrac = LrMeleeSkillClient.getRushCooldownFraction(weaponId, rushSpec);

        String readyLabel = Component.translatable(hud.readyKey).getString();
        String keyBadge = "[" + LrMeleeRushKey.displayKeyLabel() + "]";
        int boxSize = 24;
        int rw = font.width(readyLabel);
        int kw = font.width(keyBadge);
        int halfW = Math.max(boxSize / 2 + 2, (Math.max(rw, kw) + 1) / 2);

        int hotbarRight = sw / 2 + 91;
        int rightMargin = 12;
        int centerX = sw - rightMargin - halfW;
        int y = sh - 40;

        if (heavySpec != null && heavySpec.hud != null && "bottom_right".equals(heavySpec.hud.anchor)) {
            int heavyTop = sh - Math.round(heavySpec.hud.bgRect[3] * heavySpec.hud.scale) - heavySpec.hud.offsetY;
            int promptPad = (heavySpec.hud.promptRect != null && heavySpec.hud.promptRect.length >= 4 && heavySpec.hud.promptRect[3] > 0)
                    ? Math.max(0, -Math.round(heavySpec.hud.promptOffset[1] * heavySpec.hud.scale))
                    : 0;
            y = Math.min(y, heavyTop - promptPad - boxSize - 18);
        }

        // Keep rush widget cleanly to the right of the vanilla hotbar across resolutions/scales
        if (centerX - halfW < hotbarRight + 6) {
            int minSafeCenterX = hotbarRight + 6 + halfW;
            if (minSafeCenterX + halfW <= sw - 4) {
                centerX = minSafeCenterX;
            } else {
                centerX = sw - rightMargin - halfW;
                y = Math.min(y, sh - 76);
            }
        }
        int x = Math.max(8, centerX - boxSize / 2);

        int bgCol = 0xB810141B;
        int borderCol = ready ? (0xFF000000 | accentRgb) : 0xCC5A6472;
        g.fill(x - 1, y - 1, x + boxSize + 1, y + boxSize + 1, borderCol);
        g.fill(x, y, x + boxSize, y + boxSize, bgCol);

        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShaderColor(ready ? 1.0f : 0.45f, ready ? 1.0f : 0.45f, ready ? 1.0f : 0.45f, 1.0f);
        if (hud.icon != null && com.example.taczmeshloader.client.GunSkinCatalog.clientResourceExists(hud.icon)) {
            g.blit(hud.icon, x + 4, y + 4, 0, 0, 16, 16, 16, 16);
        } else {
            // Minimal fallback emblem when an optional HUD icon texture is absent
            g.fill(x + 6, y + 10, x + 18, y + 14, 0xEE000000 | accentRgb);
            g.fill(x + 13, y + 7, x + 19, y + 17, 0xEE000000 | accentRgb);
        }
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);

        if (cdFrac > 0.001f) {
            int wipeH = Math.max(1, Math.round(boxSize * cdFrac));
            g.fill(x, y + (boxSize - wipeH), x + boxSize, y + boxSize, 0xA8000000);
        }

        // Countdown or ready indicator
        if (remMs > 0L) {
            String cdText = String.format(java.util.Locale.ROOT, "%.1fs", remMs / 1000.0);
            int tw = font.width(cdText);
            g.drawString(font, cdText, x + (boxSize - tw) / 2, y + 8, 0xFFFFFFFF, true);
        } else {
            g.drawString(font, readyLabel, x + (boxSize - rw) / 2, y - 10, 0xFF000000 | accentRgb, true);
        }

        // Live keybind badge beneath the skill icon
        g.drawString(font, keyBadge, x + (boxSize - kw) / 2, y + boxSize + 3, ready ? 0xFFF2F6FF : 0xFFA0A8B4, true);
        RenderSystem.disableBlend();
    }

    private static void renderHeavySkillHud(GuiGraphics g, ItemStack stack, ResourceLocation weaponId,
                                            MeleeSkillRegistry.SkillSpec spec, float partialTick, int sw, int sh) {
        MeleeSkillRegistry.HudSpec hud = spec.hud;
        float energy = LrMeleeSkillClient.getInterpolatedEnergy(stack, weaponId, spec, partialTick);
        float ratio = Math.max(0f, Math.min(1f, energy / spec.maxEnergy));
        boolean ready = ratio >= 0.999f;

        float scale = hud.scale;
        int bgW = hud.bgRect[2];
        int bgH = hud.bgRect[3];
        if (bgW <= 0 || bgH <= 0) return;

        float scaledW = bgW * scale;
        float scaledH = bgH * scale;
        float drawX;
        float drawY;
        switch (hud.anchor) {
            case "bottom_right" -> {
                drawX = sw - scaledW - hud.offsetX;
                drawY = sh - scaledH - hud.offsetY;
            }
            case "bottom_left" -> {
                drawX = hud.offsetX;
                drawY = sh - scaledH - hud.offsetY;
            }
            case "top_right" -> {
                drawX = sw - scaledW - hud.offsetX;
                drawY = hud.offsetY;
            }
            case "top_left" -> {
                drawX = hud.offsetX;
                drawY = hud.offsetY;
            }
            default -> {
                drawX = (sw * 0.5f) - (scaledW * 0.5f) + hud.offsetX;
                drawY = (sh * 0.5f) + hud.offsetY;
            }
        }

        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);

        g.pose().pushPose();
        try {
            g.pose().translate((float) Math.round(drawX), (float) Math.round(drawY), 0.0f);
            g.pose().scale(scale, scale, 1.0f);

            // 1. Background segmented frame
            blitRegion(g, hud.texture, 0, 0, hud.bgRect, hud.texW, hud.texH);

            // 2. Progressive horizontal energy bar fill
            int fillMaxW = hud.fillRect[2];
            int fillW = Math.round(fillMaxW * ratio);
            if (fillW > 0 && hud.fillRect[3] > 0) {
                g.blit(hud.texture,
                        hud.fillOffset[0], hud.fillOffset[1],
                        fillW, hud.fillRect[3],
                        (float) hud.fillRect[0], (float) hud.fillRect[1],
                        fillW, hud.fillRect[3],
                        hud.texW, hud.texH);
            }

            // 3. Ready highlight frame, pulse overlay, and configured action prompt sprite
            if (ready) {
                double t = System.currentTimeMillis() / 1000.0;
                float goldAlpha = 0.85f + 0.15f * (float) Math.sin(t * 6.0);
                RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, goldAlpha);
                blitRegion(g, hud.texture, hud.frameOffset[0], hud.frameOffset[1], hud.readyFrameRect, hud.texW, hud.texH);

                float flashAlpha = 0.18f + 0.45f * (0.5f + 0.5f * (float) Math.sin(t * 9.5));
                RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, flashAlpha);
                blitRegion(g, hud.texture, hud.frameOffset[0], hud.frameOffset[1], hud.flashFrameRect, hud.texW, hud.texH);

                float promptAlpha = 0.80f + 0.20f * (0.5f + 0.5f * (float) Math.sin(t * 7.0));
                RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, promptAlpha);
                blitRegion(g, hud.texture, hud.promptOffset[0], hud.promptOffset[1], hud.promptRect, hud.texW, hud.texH);
            }
        } finally {
            g.pose().popPose();
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
            RenderSystem.disableBlend();
        }
    }

    private static void blitRegion(GuiGraphics g, ResourceLocation tex, int x, int y,
                                   int[] rect, int texW, int texH) {
        if (rect == null || rect.length < 4 || rect[2] <= 0 || rect[3] <= 0) return;
        g.blit(tex, x, y, rect[2], rect[3], (float) rect[0], (float) rect[1], rect[2], rect[3], texW, texH);
    }
}
