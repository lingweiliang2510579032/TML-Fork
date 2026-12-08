package com.example.taczmeshloader.lrtactical;

import com.mojang.blaze3d.systems.RenderSystem;
import me.xjqsh.lrtactical.api.item.IMeleeWeapon;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import net.minecraftforge.client.event.RegisterGuiOverlaysEvent;
import net.minecraftforge.client.gui.overlay.ForgeGui;
import net.minecraftforge.client.gui.overlay.IGuiOverlay;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;

/**
 * Data-driven HUD overlay rendering {@code tml_melee_skill.hud} gauges and ready prompts
 * for LRTactical melee weapons (registered above HOTBAR so it stays active in 1P).
 */
@OnlyIn(Dist.CLIENT)
public final class LrMeleeSkillHudOverlay implements IGuiOverlay {

    public static final LrMeleeSkillHudOverlay INSTANCE = new LrMeleeSkillHudOverlay();

    private LrMeleeSkillHudOverlay() {}

    public static void onRegisterGuiOverlays(RegisterGuiOverlaysEvent event) {
        event.registerAbove(VanillaGuiOverlay.HOTBAR.id(), "tml_melee_skill_hud", INSTANCE);
    }

    @Override
    public void render(ForgeGui gui, GuiGraphics g, float partialTick, int sw, int sh) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.options.hideGui || mc.screen != null) return;
        LocalPlayer player = mc.player;
        if (player == null || player.isSpectator()) return;

        ItemStack stack = player.getMainHandItem();
        if (stack.isEmpty() || !(stack.getItem() instanceof IMeleeWeapon melee)) return;

        ResourceLocation weaponId = melee.getId(stack);
        MeleeSkillRegistry.SkillSpec spec = MeleeSkillRegistry.get(weaponId);
        if (spec == null || spec.hud == null) return;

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
