package com.example.taczmeshloader.bow.client;

import com.example.taczmeshloader.bow.ChargeWeaponAmmoHelper;
import com.example.taczmeshloader.bow.ChargeWeaponConfig;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.tacz.guns.api.client.gameplay.IClientPlayerGunOperator;
import com.tacz.guns.api.item.builder.AmmoItemBuilder;
import com.tacz.guns.client.input.FireSelectKey;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import net.minecraftforge.client.event.RegisterGuiOverlaysEvent;
import net.minecraftforge.client.gui.overlay.ForgeGui;
import net.minecraftforge.client.gui.overlay.IGuiOverlay;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;
import org.joml.Matrix4f;

import javax.annotation.Nullable;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Clean, lightweight {@link IGuiOverlay} for data-driven charge weapons registered above
 * {@code HOTBAR} (so TaCZ's cancellation of {@code VanillaGuiOverlay.CROSSHAIR} never suppresses it):
 * <ul>
 *   <li>Data-driven crosshair charge meter: classic horizontal bar ({@code "bar"}) or stylized
 *       double-recurve compound-bow curved energy arc ({@code "bow_arc"}) expanding symmetrically
 *       from bottom-center outward with outer glow and full-charge core pulse</li>
 *   <li>Optional hip-fire horizontal crosshair bars tightening with draw progress and ADS glowing
 *       center dot ({@code hud_crosshair_bars: true})</li>
 *   <li>Compact bottom-right active arrow card with actual arrow icon, name, live inventory count,
 *       dynamic fire-select key hint, and multi-shot badge (replaces TaCZ's magazine counter)</li>
 *   <li>Prominent icon + arrow-name + effect-tag switch notification pill beneath the crosshair</li>
 * </ul>
 */
@OnlyIn(Dist.CLIENT)
public final class ChargeWeaponHudOverlay implements IGuiOverlay {

    public static final ChargeWeaponHudOverlay INSTANCE = new ChargeWeaponHudOverlay();
    private static final Map<ResourceLocation, ItemStack> ICON_CACHE = new HashMap<>();

    // Symmetric 13-point double-recurve bow silhouette control points across t in [-1, +1]
    // Traced directly in 1080p screen pixels from NZM (scaled dynamically via sh / 1080f so size
    // stays identically compact and razor-sharp across all resolutions and MC GUI scales).
    private static final float[] SYM_X  = {
            -24.0f, -22.0f, -18.5f, -14.5f,  -9.5f,  -4.5f,
              0.0f,
              4.5f,   9.5f,  14.5f,  18.5f,  22.0f,  24.0f
    };
    private static final float[] SYM_Y  = {
             10.5f,  15.5f,  19.8f,  22.5f,  20.8f,  22.2f,
             23.2f,
             22.2f,  20.8f,  22.5f,  19.8f,  15.5f,  10.5f
    };
    private static final float[] SYM_HW = {
              0.45f,  1.00f,  1.35f,  1.65f,  1.45f,  1.65f,
              1.85f,
              1.65f,  1.45f,  1.65f,  1.35f,  1.00f,  0.45f
    };

    private ChargeWeaponHudOverlay() {}

    public static void onRegisterGuiOverlays(RegisterGuiOverlaysEvent event) {
        event.registerAbove(VanillaGuiOverlay.HOTBAR.id(), "tml_charge_weapon_hud", INSTANCE);
    }

    private static ItemStack getArrowIconStack(ResourceLocation ammoId) {
        return ICON_CACHE.computeIfAbsent(ammoId, id -> AmmoItemBuilder.create().setId(id).setCount(1).build());
    }

    private static String getSwitchKeyLabel() {
        try {
            String raw = FireSelectKey.FIRE_SELECT_KEY.getTranslatedKeyMessage().getString();
            if (raw != null && !raw.isBlank()) {
                return raw.trim().toUpperCase(Locale.ROOT);
            }
        } catch (Throwable ignored) {}
        return "G";
    }

    @Override
    public void render(ForgeGui gui, GuiGraphics g, float partialTick, int sw, int sh) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.options.hideGui || mc.screen != null) return;
        LocalPlayer player = mc.player;
        if (player == null || player.isSpectator()) return;
        ItemStack stack = player.getMainHandItem();
        ChargeWeaponConfig cfg = ChargeWeaponConfig.of(stack);
        if (cfg == null) return;

        Font font = mc.font;
        int cx = sw / 2;
        int cy = sh / 2;
        float fcx = sw * 0.5f;
        float fcy = sh * 0.5f;

        ChargeWeaponConfig.AmmoSpec ammo = cfg.resolveActiveAmmo(stack);
        ChargeWeaponConfig.SkinSpec skin = cfg.resolveSkin(stack);
        float progress = ChargeWeaponClient.getChargeProgress();
        float aimProgress = 0f;
        try {
            aimProgress = Math.max(0f, Math.min(1f,
                    IClientPlayerGunOperator.fromLocalPlayer(player).getClientAimingProgress(partialTick)));
        } catch (Throwable ignored) {}

        boolean firstPerson = mc.options.getCameraType().isFirstPerson();
        boolean bowArcStyle = "bow_arc".equals(cfg.hudChargeStyle);
        // Resolution-normalized pixel factor: 1.0 unit == 1 screen pixel at 1080p regardless of guiScale
        float px1080 = sh / 1080.0f;

        // 0. Optional custom horizontal crosshair bars (hip-fire) & soft cyan center dot (ADS)
        if (cfg.hudCrosshairBars && firstPerson) {
            renderCustomCrosshair(g, fcx, fcy, progress, aimProgress, cfg.hudArcColor, px1080);
        }

        // 1. Center crosshair charge progress indicator (only visible while drawing)
        if (progress > 0.005f) {
            if (bowArcStyle) {
                renderBowArcMeter(g, fcx, fcy, progress, aimProgress, cfg.hudArcColor, px1080);
            } else {
                renderClassicChargeBar(g, cx, cy, progress, ammo.hudColor);
            }
        }

        // 2. Bottom-right active arrow readout card (cleanly replaces TaCZ's hidden magazine HUD)
        int count = ChargeWeaponAmmoHelper.countAmmo(player, ammo.id);
        boolean creative = player.getAbilities().instabuild;
        String countStr = creative ? "∞" : Integer.toString(count);
        Component arrowName = Component.translatable(ammo.nameKey);
        String mainLine = arrowName.getString() + "  ×" + countStr;

        int distinct = ChargeWeaponAmmoHelper.countDistinctAvailableTypes(player, cfg);
        String subLine = "";
        if (skin.shotCount > 1) {
            subLine = Component.translatable("taczmeshloader.bow.hud.multishot", skin.shotCount).getString();
        }
        if (distinct > 1) {
            String hint = Component.translatable("taczmeshloader.bow.hud.switch_hint", getSwitchKeyLabel()).getString();
            subLine = subLine.isEmpty() ? hint : (subLine + " · " + hint);
        }

        int textW = Math.max(font.width(mainLine), subLine.isEmpty() ? 0 : font.width(subLine));
        int iconPad = 24;
        int boxW = Math.max(116, iconPad + textW + 12);
        int boxH = subLine.isEmpty() ? 24 : 32;
        int bx = sw - boxW - 12;
        int by = sh - boxH - 12;

        boolean flashing = ChargeWeaponClient.isSwitchFlashing();
        int bgColor = flashing ? 0xCC121A26 : 0xA80B1018;
        int outlineColor = flashing ? (0xEE000000 | ammo.hudColor) : 0x884A5568;
        g.fill(bx, by, bx + boxW, by + boxH, bgColor);
        g.fill(bx, by, bx + 3, by + boxH, 0xFF000000 | ammo.hudColor);
        g.renderOutline(bx, by, boxW, boxH, outlineColor);

        ItemStack iconStack = getArrowIconStack(ammo.id);
        int iy = by + (boxH - 16) / 2;
        g.renderItem(iconStack, bx + 6, iy);

        int nameColor = count > 0 || creative ? (0xFF000000 | ammo.hudColor) : 0xFFFF6B6B;
        int textX = bx + iconPad + 2;
        if (subLine.isEmpty()) {
            g.drawString(font, mainLine, textX, by + (boxH - 8) / 2, nameColor, true);
        } else {
            g.drawString(font, mainLine, textX, by + 6, nameColor, true);
            g.drawString(font, subLine, textX, by + 18, 0xFFB8C4D4, true);
        }

        // 3. Prominent arrow-switch / status toast pill beneath crosshair
        Component toast = ChargeWeaponClient.getToastText();
        float alpha = ChargeWeaponClient.getToastAlpha();
        if (toast != null && alpha >= 0.04f) {
            int toastY = cy + (bowArcStyle ? Math.max(15, Math.round(38.0f * px1080)) : 22);
            renderSwitchToast(g, font, cx, toastY, toast,
                    ChargeWeaponClient.getToastSubText(),
                    ChargeWeaponClient.getToastAmmoId(),
                    ChargeWeaponClient.getToastColor(),
                    alpha);
        }
    }

    private static void renderClassicChargeBar(GuiGraphics g, int cx, int cy, float progress, int ammoRgb) {
        int barW = 50;
        int barH = 4;
        int bx = cx - barW / 2;
        int by = cy + 12;
        int fillW = Math.round(barW * Math.min(1f, progress));
        boolean full = progress >= 0.99f;
        int barColor = full ? (0xFF000000 | ammoRgb) : 0xF0E8EEF5;

        g.fill(bx - 1, by - 1, bx + barW + 1, by + barH + 1, 0xAA080C12);
        if (fillW > 0) {
            g.fill(bx, by, bx + fillW, by + barH, barColor);
        }
        g.fill(bx + barW / 2, by, bx + barW / 2 + 1, by + barH, 0x66080C12);
        if (full) {
            g.renderOutline(bx - 1, by - 1, barW + 2, barH + 2, 0xEEFFFFFF);
        }
    }

    /**
     * Renders hip-fire horizontal crosshair bars (tightening smoothly as the bow is drawn) and
     * transitions cleanly into a glowing center sight dot while aiming down sights.
     */
    private static void renderCustomCrosshair(GuiGraphics g, float cx, float cy,
                                              float progress, float aimProgress, int arcRgb, float s) {
        g.flush();
        Matrix4f mat = g.pose().last().pose();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
        RenderSystem.setShader(GameRenderer::getPositionColorShader);

        float hipAlpha = Math.max(0f, Math.min(1f, 1.0f - aimProgress * 1.55f));
        if (hipAlpha > 0.02f) {
            float gap = (21.5f - 8.5f * Math.min(1f, progress)) * s;
            float barLen = 24.0f * s;
            float barHalfH = 1.45f * s;
            float pad = 1.15f * s;
            int shadowA = Math.round(hipAlpha * 165f);
            int fillA = Math.round(hipAlpha * 242f);

            // Left & right horizontal bars with crisp dark outline
            drawQuad(mat, cx - gap - barLen - pad, cy - barHalfH - pad, cx - gap + pad, cy + barHalfH + pad, 6, 10, 16, shadowA);
            drawQuad(mat, cx + gap - pad, cy - barHalfH - pad, cx + gap + barLen + pad, cy + barHalfH + pad, 6, 10, 16, shadowA);
            drawQuad(mat, cx - gap - barLen, cy - barHalfH, cx - gap, cy + barHalfH, 245, 250, 255, fillA);
            drawQuad(mat, cx + gap, cy - barHalfH, cx + gap + barLen, cy + barHalfH, 245, 250, 255, fillA);

            // Clean center dot
            float dotHalf = 1.65f * s;
            float dotOut = dotHalf + 1.05f * s;
            drawQuad(mat, cx - dotOut, cy - dotOut, cx + dotOut, cy + dotOut, 6, 10, 16, shadowA);
            drawQuad(mat, cx - dotHalf, cy - dotHalf, cx + dotHalf, cy + dotHalf, 255, 255, 255, fillA);
        }

        float adsAlpha = Math.max(0f, Math.min(1f, (aimProgress - 0.30f) / 0.55f));
        if (adsAlpha > 0.02f) {
            int ar = (arcRgb >> 16) & 0xFF;
            int ag = (arcRgb >> 8) & 0xFF;
            int ab = arcRgb & 0xFF;
            // Soft outer cyan halo + vivid cyan cross-dot + bright mint-white core
            drawQuad(mat, cx - 5.2f * s, cy - 2.1f * s, cx + 5.2f * s, cy + 2.1f * s, ar, ag, ab, Math.round(adsAlpha * 92f));
            drawQuad(mat, cx - 2.1f * s, cy - 5.2f * s, cx + 2.1f * s, cy + 5.2f * s, ar, ag, ab, Math.round(adsAlpha * 92f));
            drawQuad(mat, cx - 3.0f * s, cy - 3.0f * s, cx + 3.0f * s, cy + 3.0f * s, ar, ag, ab, Math.round(adsAlpha * 208f));
            drawQuad(mat, cx - 1.65f * s, cy - 1.65f * s, cx + 1.65f * s, cy + 1.65f * s, 238, 255, 252, Math.round(adsAlpha * 250f));
        }

        RenderSystem.enableCull();
    }

    /**
     * Renders the stylized double-recurve compound-bow curved energy arc directly beneath the
     * center crosshair, expanding symmetrically outward from bottom-center ({@code t = 0}) to
     * sharp upward-pointing limb tips ({@code t = +/-1}).
     */
    private static void renderBowArcMeter(GuiGraphics g, float cx, float cy, float progress,
                                          float aimProgress, int arcRgb, float s) {
        float visP = Math.max(0.065f, Math.min(1.0f, progress));
        boolean full = progress >= 0.99f;
        float pulse = full ? (0.5f + 0.5f * (float) Math.sin(System.currentTimeMillis() * 0.014)) : 0f;
        // Scale seamlessly with screen height (exact 1080p proportions) and tighten inside the sight ring in ADS
        float clampedAim = Math.max(0f, Math.min(1f, aimProgress));
        float arcScale = s * (1.0f - 0.14f * clampedAim);
        float arcCy = cy - 1.2f * s * clampedAim;

        int ar = (arcRgb >> 16) & 0xFF;
        int ag = (arcRgb >> 8) & 0xFF;
        int ab = arcRgb & 0xFF;
        int cr = Math.min(255, ar + Math.round((255 - ar) * (full ? (0.72f + 0.18f * pulse) : 0.55f)));
        int cg = Math.min(255, ag + Math.round((255 - ag) * (full ? (0.72f + 0.18f * pulse) : 0.55f)));
        int cb = Math.min(255, ab + Math.round((255 - ab) * (full ? (0.72f + 0.18f * pulse) : 0.55f)));

        g.flush();
        Matrix4f mat = g.pose().last().pose();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
        RenderSystem.setShader(GameRenderer::getPositionColorShader);

        // 1. Subtle dark translucent silhouette backing across full bow contour
        drawBowRibbon(mat, cx, arcCy, 1.0f, arcScale, 36, 1.05f * s, 1.0f, 6, 16, 22, 84);
        // 2. Soft outer cyan energy glow halo
        int glowA = full ? Math.round(105 + 32 * pulse) : 86;
        drawBowRibbon(mat, cx, arcCy, visP, arcScale, 32, 2.0f * s, 1.0f, ar, ag, ab, glowA);
        // 3. Vivid primary cyan energy arc body
        drawBowRibbon(mat, cx, arcCy, visP, arcScale, 32, 0.0f, 1.0f, ar, ag, ab, 244);
        // 4. Luminous mint-white inner core filament
        int coreA = full ? Math.round(205 + 42 * pulse) : 145;
        drawBowRibbon(mat, cx, arcCy, visP, arcScale, 32, 0.0f, 0.44f, cr, cg, cb, coreA);

        RenderSystem.enableCull();
    }

    private static void drawBowRibbon(Matrix4f mat, float cx, float cy, float span, float arcScale, int steps,
                                      float extraHalfWidth, float widthScale,
                                      int r, int g, int b, int a) {
        int count = Math.max(6, Math.round(steps * span));
        float[] px = new float[count + 1];
        float[] py = new float[count + 1];
        float[] phw = new float[count + 1];

        for (int i = 0; i <= count; i++) {
            float u = (float) i / (float) count;
            float t = -span + 2.0f * span * u;
            px[i] = cx + sampleSymCurve(SYM_X, t) * arcScale;
            py[i] = cy + sampleSymCurve(SYM_Y, t) * arcScale;
            float baseHw = Math.max(0.35f, sampleSymCurve(SYM_HW, t)) * arcScale;
            // Smooth end-cap taper at the growing leading edges when span < 1
            float edge = Math.min(u, 1.0f - u) * 6.0f;
            float cap = (span < 0.99f && edge < 1.0f) ? (0.45f + 0.55f * edge) : 1.0f;
            phw[i] = baseHw * widthScale * cap + extraHalfWidth;
        }

        BufferBuilder buf = Tesselator.getInstance().getBuilder();
        buf.begin(VertexFormat.Mode.TRIANGLE_STRIP, DefaultVertexFormat.POSITION_COLOR);
        for (int i = 0; i <= count; i++) {
            int i0 = Math.max(0, i - 1);
            int i1 = Math.min(count, i + 1);
            float tx = px[i1] - px[i0];
            float ty = py[i1] - py[i0];
            float len = (float) Math.hypot(tx, ty);
            float nx = len > 1e-4f ? (-ty / len) : 0f;
            float ny = len > 1e-4f ? (tx / len) : 1f;
            float hw = phw[i];

            buf.vertex(mat, px[i] + nx * hw, py[i] + ny * hw, 0f).color(r, g, b, a).endVertex();
            buf.vertex(mat, px[i] - nx * hw, py[i] - ny * hw, 0f).color(r, g, b, a).endVertex();
        }
        BufferUploader.drawWithShader(buf.end());
    }

    /** Catmull-Rom interpolation across the 13 uniformly-spaced control points on {@code t in [-1, +1]}. */
    private static float sampleSymCurve(float[] pts, float t) {
        int n = pts.length - 1;
        float clamped = Math.max(-1f, Math.min(1f, t));
        float f = (clamped + 1f) * 0.5f * n;
        int idx = Math.min(n - 1, Math.max(0, (int) Math.floor(f)));
        float u = f - idx;

        float p0 = pts[Math.max(0, idx - 1)];
        float p1 = pts[idx];
        float p2 = pts[Math.min(n, idx + 1)];
        float p3 = pts[Math.min(n, idx + 2)];

        float u2 = u * u;
        float u3 = u2 * u;
        return 0.5f * ((2f * p1)
                + (-p0 + p2) * u
                + (2f * p0 - 5f * p1 + 4f * p2 - p3) * u2
                + (-p0 + 3f * p1 - 3f * p2 + p3) * u3);
    }

    private static void drawQuad(Matrix4f mat, float x0, float y0, float x1, float y1,
                                 int r, int g, int b, int a) {
        BufferBuilder buf = Tesselator.getInstance().getBuilder();
        buf.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        buf.vertex(mat, x0, y1, 0f).color(r, g, b, a).endVertex();
        buf.vertex(mat, x1, y1, 0f).color(r, g, b, a).endVertex();
        buf.vertex(mat, x1, y0, 0f).color(r, g, b, a).endVertex();
        buf.vertex(mat, x0, y0, 0f).color(r, g, b, a).endVertex();
        BufferUploader.drawWithShader(buf.end());
    }

    private static void renderSwitchToast(GuiGraphics g, Font font, int cx, int topY,
                                          Component mainText, @Nullable Component subText,
                                          @Nullable ResourceLocation ammoId, int rgb, float alpha) {
        int aText = Math.max(10, Math.min(255, Math.round(alpha * 255f)));
        int aBg = Math.max(8, Math.min(210, Math.round(alpha * 192f)));
        int aBorder = Math.max(8, Math.min(230, Math.round(alpha * 210f)));

        boolean hasIcon = ammoId != null;
        int mainW = font.width(mainText);
        int subW = subText != null ? font.width(subText) : 0;
        int textW = Math.max(mainW, subW);
        int padLeft = hasIcon ? 24 : 8;
        int pillW = padLeft + textW + 10;
        int pillH = subText != null ? 26 : 20;
        int px = cx - pillW / 2;
        int py = topY;

        int accent = (aText << 24) | (rgb & 0xFFFFFF);
        g.fill(px, py, px + pillW, py + pillH, (aBg << 24) | 0x0A1018);
        g.fill(px, py, px + 3, py + pillH, accent);
        g.renderOutline(px, py, pillW, pillH, (aBorder << 24) | (rgb & 0xFFFFFF));

        if (hasIcon && alpha >= 0.25f) {
            g.renderItem(getArrowIconStack(ammoId), px + 6, py + (pillH - 16) / 2);
        }

        int tx = px + padLeft;
        if (subText == null) {
            g.drawString(font, mainText, tx, py + (pillH - 8) / 2, accent, true);
        } else {
            g.drawString(font, mainText, tx, py + 4, accent, true);
            int subCol = (Math.max(10, Math.round(alpha * 220f)) << 24) | 0xD2DCE8;
            g.drawString(font, subText, tx, py + 15, subCol, true);
        }
    }
}
