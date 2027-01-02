package com.example.taczmeshloader.gunext.client;

import com.example.taczmeshloader.gunext.GunExtConfig;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.math.Axis;
import com.tacz.guns.api.client.gameplay.IClientPlayerGunOperator;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.item.IGun;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.gui.LayeredDraw;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;
import net.neoforged.neoforge.common.Tags;

import java.util.Locale;

/**
 * Clean minimal HUD indicators registered above HOTBAR for active data-driven gun extensions:
 * minigun spinup gauge, homing missile stock & lock progress, gravity grab status, and auto-recharge pips.
 */
@OnlyIn(Dist.CLIENT)
public final class GunExtHudOverlay implements LayeredDraw.Layer {

    public static final GunExtHudOverlay INSTANCE = new GunExtHudOverlay();

    private GunExtHudOverlay() {}

    public static void onRegisterGuiLayers(RegisterGuiLayersEvent event) {
        event.registerAbove(VanillaGuiLayers.HOTBAR, ResourceLocation.fromNamespaceAndPath("taczmeshloader", "tml_gunext_hud"), INSTANCE);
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
            int max = GunExtConfig.resolveEffectiveMaxCharges(stack, ar);
            var tag = com.example.taczmeshloader.util.TmlItemData.getTag(stack);
            int accum = tag != null ? tag.getInt("TmlRechargeTick") : 0;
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

        // 4. Gravity grab right-side vertical countdown energy bar
        if (cfg.gravityGrab != null && cfg.gravityGrab.showHudBar) {
            GunExtClient.GrabVisual grab = GunExtClient.getLocalPlayerGrab();
            if (grab != null) {
                long nowMs = System.currentTimeMillis();
                long elapsedMs = Math.max(0L, nowMs - grab.phaseStartMs);
                boolean isPulling = (grab.phase <= 1);
                long durMs = grab.phaseDurationMs > 0L
                        ? grab.phaseDurationMs
                        : (isPulling ? cfg.gravityGrab.pullTicks : cfg.gravityGrab.maxHoldTicks) * 50L;
                durMs = Math.max(50L, durMs);

                float ratio;
                int fillColor;
                String timerText;
                if (isPulling) {
                    float p = Math.max(0f, Math.min(1f, elapsedMs / (float) durMs));
                    ratio = 0.15f + 0.85f * p;
                    fillColor = 0xFF9AF6FF;
                    timerText = "...";
                } else {
                    long remainMs = Math.max(0L, durMs - elapsedMs);
                    ratio = Math.max(0f, Math.min(1f, remainMs / (float) durMs));
                    if (ratio > 0.35f) {
                        fillColor = 0xFF000000 | (cfg.gravityGrab.hudColor & 0xFFFFFF);
                    } else if (ratio > 0.18f) {
                        fillColor = 0xFFFFB830;
                    } else {
                        boolean pulseOn = ((nowMs / 110L) & 1L) == 0L;
                        fillColor = pulseOn ? 0xFFFF3848 : 0xFFC82834;
                    }
                    timerText = String.format(Locale.ROOT, "%.1fs", remainMs / 1000.0f);
                }

                int barW = 5;
                int barH = 44;
                int bx = cx + 26;
                int by = cy - 22;
                int borderColor = (0xCC000000) | (fillColor & 0xFFFFFF);

                g.fill(bx - 1, by - 1, bx + barW + 1, by + barH + 1, 0xC0060F18);
                g.renderOutline(bx - 1, by - 1, barW + 2, barH + 2, borderColor);

                int fillH = Math.round(barH * ratio);
                if (fillH > 0) {
                    int fy0 = by + (barH - fillH);
                    g.fill(bx, fy0, bx + barW, by + barH, fillColor);
                    g.fill(bx, fy0, bx + 1, by + barH, 0x80FFFFFF);
                    int capY1 = Math.min(by + barH, fy0 + 2);
                    g.fill(bx, fy0, bx + barW, capY1, 0xF0FFFFFF);
                }

                for (int q = 1; q <= 3; q++) {
                    int tickY = by + (barH * q) / 4;
                    g.fill(bx, tickY, bx + barW, tickY + 1, 0x99040A12);
                }

                int tx = bx + barW + 5;
                g.drawString(mc.font, timerText, tx, by + 6, fillColor, true);

                String label = Component.translatable("taczmeshloader.hud.gravity_grab_active").getString();
                g.pose().pushPose();
                g.pose().translate(tx, by + 18, 0f);
                g.pose().scale(0.75f, 0.75f, 1.0f);
                g.drawString(mc.font, label, 0, 0, 0xFFD0F2FF, true);
                g.pose().popPose();
            }
        }

        // 5. ADS weakpoint target lock reticle & minimal combo badge (tml_weakpoint_combo)
        if (cfg.weakpointCombo != null) {
            renderWeakpointComboHud(mc, g, player, gunId, cfg.weakpointCombo, partialTick, sw, sh, cx);
        }
    }

    private static void renderWeakpointComboHud(Minecraft mc, GuiGraphics g, LocalPlayer player,
                                                ResourceLocation gunId, GunExtConfig.WeakpointComboSpec spec,
                                                float partialTick, int sw, int sh, int cx) {
        if (spec.showWeakpointHighlight && mc.level != null) {
            float aimProg = 0f;
            boolean reloading = false;
            try {
                aimProg = IClientPlayerGunOperator.fromLocalPlayer(player).getClientAimingProgress(partialTick);
                reloading = IGunOperator.fromLivingEntity(player).getSynReloadState().getStateType().isReloading();
            } catch (Throwable ignored) {}

            if (!reloading && (!spec.requireAds || aimProg >= spec.adsThreshold)) {
                float alphaRatio = spec.requireAds
                        ? Math.max(0.18f, Math.min(1.0f, (aimProg - spec.adsThreshold) / Math.max(0.05f, 1.0f - spec.adsThreshold)))
                        : 1.0f;
                int alphaByte = Math.max(32, Math.min(240, Math.round(230f * alphaRatio)));
                int rgb = spec.highlightColor & 0xFFFFFF;
                int mainCol = (alphaByte << 24) | rgb;
                int softCol = ((alphaByte / 2) << 24) | rgb;

                Vec3 eyes = player.getEyePosition(partialTick);
                Vec3 look = player.getViewVector(partialTick).normalize();
                double cosMin = Math.cos(Math.toRadians(spec.highlightFovDeg));
                double maxR2 = (double) spec.highlightRange * spec.highlightRange;
                AABB search = player.getBoundingBox().inflate(spec.highlightRange);
                float[] xy = new float[2];
                int drawn = 0;

                for (LivingEntity le : mc.level.getEntitiesOfClass(LivingEntity.class, search)) {
                    if (drawn >= 8) break;
                    if (le == player || !le.isAlive() || le instanceof ArmorStand || le.isInvisibleTo(player)) continue;
                    if (spec.nonPlayerOnly && le instanceof Player) continue;
                    if (spec.bossOnlyHighlight) {
                        boolean isBossOrElite = le.getType().is(Tags.EntityTypes.BOSSES)
                                || !le.canChangeDimensions(le.level(), le.level())
                                || le.getMaxHealth() >= spec.highlightMinHealth;
                        if (!isBossOrElite) continue;
                    }
                    Vec3 headPos = le.getPosition(partialTick).add(0.0, le.getEyeHeight(), 0.0);
                    Vec3 to = headPos.subtract(eyes);
                    double d2 = to.lengthSqr();
                    if (d2 < 0.25 || d2 > maxR2) continue;
                    double dist = Math.sqrt(d2);
                    if (to.scale(1.0 / dist).dot(look) < cosMin) continue;

                    BlockHitResult los = mc.level.clip(new ClipContext(
                            eyes, headPos, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
                    if (los.getType() != HitResult.Type.MISS
                            && los.getLocation().distanceToSqr(eyes) < d2 - 0.36) {
                        continue;
                    }
                    if (!GunExtWorldVfxRenderer.projectWorldToGui(headPos.x, headPos.y, headPos.z, sw, sh, xy)) {
                        continue;
                    }

                    drawn++;
                    g.pose().pushPose();
                    g.pose().translate(xy[0], xy[1], 0f);
                    g.fill(-9, 0, -5, 1, mainCol);
                    g.fill(6, 0, 10, 1, mainCol);
                    g.fill(0, -9, 1, -5, mainCol);
                    g.fill(0, 6, 1, 10, mainCol);
                    g.fill(-1, -1, 2, 2, softCol);
                    g.pose().mulPose(Axis.ZP.rotationDegrees(45.0f));
                    g.renderOutline(-5, -5, 10, 10, mainCol);
                    g.pose().popPose();
                }
            }
        }

        if (spec.showHud) {
            GunExtClient.WeakpointComboSnapshot snap = GunExtClient.getWeakpointComboHud(gunId);
            if (snap != null && snap.combo > 0) {
                long nowMs = System.currentTimeMillis();
                long remainMs = Math.max(0L, snap.expireAtMs - nowMs);
                if (remainMs > 0L) {
                    boolean atMax = snap.combo >= snap.maxCombo;
                    int baseRgb = atMax ? spec.hudMaxColor : spec.hudColor;
                    int textCol = 0xFF000000 | (baseRgb & 0xFFFFFF);
                    long sinceHit = nowMs - snap.lastHitMs;
                    float pulse = (sinceHit >= 0L && sinceHit < 160L)
                            ? (1.15f + 0.22f * (1.0f - sinceHit / 160.0f))
                            : 1.15f;

                    String badge = "\u00D7" + snap.combo;
                    int tw = mc.font.width(badge);
                    int by = sh - 68;

                    g.pose().pushPose();
                    g.pose().translate(cx, by, 0f);
                    g.pose().scale(pulse, pulse, 1.0f);
                    g.drawString(mc.font, badge, -tw / 2, -4, textCol, true);
                    g.pose().popPose();

                    float ratio = Math.max(0f, Math.min(1f, remainMs / (float) Math.max(50L, snap.totalDurationMs)));
                    int barW = 34;
                    int bx = cx - barW / 2;
                    int barY = by + 7;
                    g.fill(bx - 1, barY - 1, bx + barW + 1, barY + 3, 0x88060D14);
                    int fillW = Math.max(1, Math.round(barW * ratio));
                    g.fill(bx, barY, bx + fillW, barY + 2, textCol);
                }
            }
        }
    }
}
