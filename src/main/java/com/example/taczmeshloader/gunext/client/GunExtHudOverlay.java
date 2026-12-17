package com.example.taczmeshloader.gunext.client;

import com.example.taczmeshloader.gunext.GunExtConfig;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.math.Axis;
import com.tacz.guns.api.item.IGun;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import net.minecraftforge.client.event.RegisterGuiOverlaysEvent;
import net.minecraftforge.client.gui.overlay.ForgeGui;
import net.minecraftforge.client.gui.overlay.IGuiOverlay;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;

/**
 * Clean minimal HUD indicators registered above HOTBAR for active data-driven gun extensions:
 * minigun spinup gauge, homing missile stock & lock progress, gravity grab status, and auto-recharge pips.
 */
@OnlyIn(Dist.CLIENT)
public final class GunExtHudOverlay implements IGuiOverlay {

    public static final GunExtHudOverlay INSTANCE = new GunExtHudOverlay();

    private GunExtHudOverlay() {}

    public static void onRegisterGuiOverlays(RegisterGuiOverlaysEvent event) {
        event.registerAbove(VanillaGuiOverlay.HOTBAR.id(), "tml_gunext_hud", INSTANCE);
    }

    @Override
    public void render(ForgeGui gui, GuiGraphics g, float partialTick, int sw, int sh) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.options.hideGui || mc.screen != null) return;
        LocalPlayer player = mc.player;
        if (player == null || player.isSpectator()) return;

        ItemStack stack = player.getMainHandItem();
        if (stack.isEmpty() || !(stack.getItem() instanceof IGun gun)) return;
        GunExtConfig cfg = GunExtConfig.of(stack);
        if (cfg == null) return;

        ResourceLocation gunId = gun.getGunId(stack);
        int cx = sw / 2;
        int cy = sh / 2;
        int centerY = cy + 18;
        int rightHudY = sh - 54;

        // 1. Subtle minigun spinup bar beneath crosshair (when enabled in spinup spec)
        if (cfg.minigunSpinup != null && cfg.minigunSpinup.showHudBar) {
            float sp = GunExtClient.getSpinProgress();
            if (sp > 0.01f && sp < 0.99f) {
                int w = 38;
                int h = 2;
                int x0 = cx - w / 2;
                int y0 = cy + 20;
                g.fill(x0 - 1, y0 - 1, x0 + w + 1, y0 + h + 1, 0x80081018);
                int fill = Math.max(1, Math.round(w * sp));
                int col = sp >= 0.90f ? 0xFF38F2FF : 0xFF2AA0D8;
                g.fill(x0, y0, x0 + fill, y0 + h, col);
                centerY = Math.max(centerY, y0 + 8);
            }
        }

        // 2. Homing missile charge pips (above hotbar) & circular lock-on scanner reticle
        if (cfg.homingMissile != null) {
            GunExtConfig.HomingMissileSpec ms = cfg.homingMissile;
            var snap = GunExtClient.getMissileHud(gunId, ms);
            if (snap != null) {
                int count = Math.max(1, snap.maxCharges);
                int pipW = 10;
                int gap = 3;
                int totalW = count * pipW + (count - 1) * gap;
                int x0 = sw - 16 - totalW;
                int y0 = rightHudY;
                int activeCol = 0xFF000000 | (ms.hudColor & 0xFFFFFF);
                for (int i = 0; i < count; i++) {
                    int px = x0 + i * (pipW + gap);
                    g.fill(px - 1, y0 - 1, px + pipW + 1, y0 + 5, 0x7808121B);
                    if (i < snap.charges) {
                        g.fill(px, y0, px + pipW, y0 + 4, activeCol);
                    } else if (i == snap.charges && snap.rechargeProgress > 0.01f) {
                        int rw = Math.max(1, Math.round(pipW * snap.rechargeProgress));
                        g.fill(px, y0, px + rw, y0 + 4, 0xB038A8D8);
                    }
                }
                rightHudY -= 8;
            }

            if (GunExtClient.isMissileModeActive()) {
                int ringCol = 0xCC38F0C8;
                int softCol = 0x5538F0C8;
                int sz = ms.scanSize;
                int radius = sz / 2;

                if (ms.scanBaseTexture != null) {
                    RenderSystem.enableBlend();
                    RenderSystem.defaultBlendFunc();
                    RenderSystem.setShaderColor(1f, 1f, 1f, 0.95f);
                    g.blit(ms.scanBaseTexture, cx - radius, cy - radius, 0, 0, sz, sz, sz, sz);
                    if (ms.scanSweepTexture != null) {
                        float sweepDeg = ((System.currentTimeMillis() % 360000L) / 1000.0f) * ms.sweepDegPerSec;
                        g.pose().pushPose();
                        g.pose().translate(cx, cy, 0f);
                        g.pose().mulPose(Axis.ZP.rotationDegrees(sweepDeg));
                        g.pose().translate(-radius, -radius, 0f);
                        g.blit(ms.scanSweepTexture, 0, 0, 0, 0, sz, sz, sz, sz);
                        g.pose().popPose();
                    }
                    RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
                } else {
                    int outerSteps = 144;
                    for (int i = 0; i < outerSteps; i++) {
                        double ang = (2.0 * Math.PI * i) / outerSteps;
                        int px = cx + (int) Math.round(Math.cos(ang) * radius);
                        int py = cy + (int) Math.round(Math.sin(ang) * radius);
                        g.fill(px, py, px + 1, py + 1, ringCol);
                    }
                    int innerRadius = Math.max(12, Math.round(radius * 0.70f));
                    for (int i = 0; i < 48; i++) {
                        if ((i % 3) != 0) continue;
                        double ang = (2.0 * Math.PI * i) / 48;
                        int px = cx + (int) Math.round(Math.cos(ang) * innerRadius);
                        int py = cy + (int) Math.round(Math.sin(ang) * innerRadius);
                        g.fill(px, py, px + 1, py + 1, softCol);
                    }
                    double sweepAng = ((System.currentTimeMillis() % 1800L) / 1800.0) * (2.0 * Math.PI);
                    for (int d = 6; d <= radius - 2; d++) {
                        int px = cx + (int) Math.round(Math.cos(sweepAng) * d);
                        int py = cy + (int) Math.round(Math.sin(sweepAng) * d);
                        g.fill(px, py, px + 1, py + 1, (d > radius - 10) ? ringCol : softCol);
                    }
                    g.fill(cx - radius - 8, cy, cx - radius - 2, cy + 1, ringCol);
                    g.fill(cx + radius + 3, cy, cx + radius + 9, cy + 1, ringCol);
                    g.fill(cx, cy - radius - 8, cx + 1, cy - radius - 2, ringCol);
                    g.fill(cx, cy + radius + 3, cx + 1, cy + radius + 9, ringCol);
                }

                // Target markers projected onto tracked enemy chests:
                // up to (N-1) CYAN candidate chevrons + 1 primary RED locked chevron drawn on top
                var trackedTargets = GunExtClient.getTrackedMissileTargets(stack);
                if (!trackedTargets.isEmpty() && mc.level != null) {
                    for (int pass = 0; pass < 2; pass++) {
                        boolean wantPrimary = (pass == 1);
                        for (GunExtClient.TrackedMissileTarget t : trackedTargets) {
                            if (t.primaryLocked != wantPrimary) continue;
                            Entity target = mc.level.getEntity(t.entityId);
                            if (target == null || !target.isAlive()) continue;
                            Vec3 bodyPos = target.getPosition(partialTick).add(0.0, target.getBbHeight() * 0.52, 0.0);
                            float[] xy = new float[2];
                            if (!GunExtWorldVfxRenderer.projectWorldToGui(bodyPos.x, bodyPos.y, bodyPos.z, sw, sh, xy)) {
                                continue;
                            }
                            float scale = 1.0f;
                            if (t.primaryLocked) {
                                long sinceLock = System.currentTimeMillis() - t.lockedMs;
                                if (sinceLock >= 0L && sinceLock < 180L) {
                                    scale = 1.0f + 0.28f * (1.0f - sinceLock / 180.0f);
                                }
                            }
                            ResourceLocation markerTex = t.primaryLocked ? ms.targetLockedTexture : ms.targetLockingTexture;
                            if (markerTex != null) {
                                int mw = t.primaryLocked ? 20 : 16;
                                int mh = t.primaryLocked ? 13 : 10;
                                RenderSystem.enableBlend();
                                RenderSystem.defaultBlendFunc();
                                RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
                                g.pose().pushPose();
                                g.pose().translate(xy[0], xy[1], 0f);
                                g.pose().scale(scale, scale, 1f);
                                g.blit(markerTex, -mw / 2, -mh / 2, 0, 0, mw, mh, mw, mh);
                                g.pose().popPose();
                            } else {
                                int mcol = t.primaryLocked ? (0xFF000000 | (ms.lockedColor & 0xFFFFFF)) : 0xFF29E2FF;
                                int mx = Math.round(xy[0]);
                                int my = Math.round(xy[1]);
                                g.fill(mx - 8, my - 3, mx - 4, my - 1, mcol);
                                g.fill(mx + 4, my - 3, mx + 8, my - 1, mcol);
                                g.fill(mx - 5, my - 1, mx - 1, my + 1, mcol);
                                g.fill(mx + 1, my - 1, mx + 5, my + 1, mcol);
                                g.fill(mx - 2, my + 1, mx + 2, my + 3, mcol);
                            }
                        }
                    }
                }
                centerY = Math.max(centerY, cy + radius + 16);
            }
        }

        // 3. Auto-recharge charge progress pips & refill bar above hotbar
        if (cfg.autoRecharge != null) {
            GunExtConfig.AutoRechargeSpec ar = cfg.autoRecharge;
            int cur = gun.getCurrentAmmoCount(stack);
            int max = ar.maxCharges;
            int accum = stack.hasTag() ? stack.getTag().getInt("TmlRechargeTick") : 0;
            int pipW = max > 8 ? 6 : 10;
            int gap = 3;
            int totalW = max * pipW + (max - 1) * gap;
            int x0 = sw - 16 - totalW;
            int y0 = rightHudY;
            int col = 0xFF000000 | (ar.hudColor & 0xFFFFFF);
            for (int i = 0; i < max; i++) {
                int px = x0 + i * (pipW + gap);
                g.fill(px - 1, y0 - 1, px + pipW + 1, y0 + 5, 0x7808121B);
                if (i < cur) {
                    g.fill(px, y0, px + pipW, y0 + 4, col);
                } else if (i == cur && accum > 0) {
                    float ratio = Math.max(0f, Math.min(1f, accum / (float) ar.rechargeTicks));
                    int rw = Math.max(1, Math.round(pipW * ratio));
                    g.fill(px, y0, px + rw, y0 + 4, 0x9935B8E6);
                }
            }
            rightHudY -= 8;
        }

        // 4. Gravity grab active tether badge
        if (cfg.gravityGrab != null && GunExtClient.isLocalPlayerGrabbing()) {
            String txt = Component.translatable("taczmeshloader.hud.gravity_grab_active").getString();
            int tw = mc.font.width(txt);
            g.drawString(mc.font, txt, cx - tw / 2, centerY, 0xFF5AE8FF, true);
        }
    }
}
