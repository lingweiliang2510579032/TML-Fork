package com.example.taczmeshloader.bow.client;

import com.example.taczmeshloader.bow.ChargeArrowAccess;
import com.example.taczmeshloader.bow.ChargeArrowData;
import com.example.taczmeshloader.bow.ChargeWeaponAmmoHelper;
import com.example.taczmeshloader.bow.ChargeWeaponConfig;
import com.example.taczmeshloader.bow.ChargeWeaponNetwork;
import com.example.taczmeshloader.mixin.bow.ChargeBulletAccessor;
import com.mojang.blaze3d.platform.InputConstants;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.item.IAmmo;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.client.animation.statemachine.GunAnimationConstant;
import com.tacz.guns.client.input.ShootKey;
import com.tacz.guns.client.sound.GunSoundInstance;
import com.tacz.guns.client.sound.SoundPlayManager;
import com.tacz.guns.entity.EntityKineticBullet;
import com.tacz.guns.util.InputExtraCheck;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.ComputeFovModifierEvent;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.event.entity.player.ItemTooltipEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import org.joml.Vector3f;
import org.lwjgl.glfw.GLFW;

import javax.annotation.Nullable;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Client-side controller for data-driven charge-draw multi-ammo weapons.
 * Drives hold-LMB charging with vanilla-bow FOV zoom, release-LMB firing, {@code B}-key arrow
 * switching, {@code R}-key charge cancel, 1P charge audio cues, and dense continuous arrow flight trails.
 */
@OnlyIn(Dist.CLIENT)
public final class ChargeWeaponClient {

    private static boolean charging = false;
    private static long chargeStartMs = -1L;
    private static float chargeProgress = 0f;
    private static boolean fullChargeNotified = false;
    private static long cooldownUntilMs = 0L;
    private static long switchUntilMs = 0L;
    private static int lastSelectedSlot = -1;
    private static ResourceLocation lastGunId = null;
    private static boolean wasShootKeyDown = false;
    private static long bufferedTapUntilMs = 0L;
    private static final long TAP_BUFFER_MS = 150L;
    @Nullable private static GunSoundInstance activeChargeSound = null;

    // HUD toast & switch-flash state
    private static Component toastText = null;
    @Nullable private static Component toastSubText = null;
    @Nullable private static ResourceLocation toastAmmoId = null;
    private static int toastColor = 0xFFFFFF;
    private static long toastUntilMs = 0L;
    private static long switchFlashUntilMs = 0L;

    private record StuckSnapshot(double x, double y, double z, float yRot, float xRot) {}
    private static final int MAX_PENDING_STUCK = 64;
    private static final Map<Integer, StuckSnapshot> PENDING_STUCK_ARROWS = new LinkedHashMap<>();

    private ChargeWeaponClient() {}

    public static boolean isActive() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.player.isSpectator()) return false;
        return ChargeWeaponConfig.of(mc.player.getMainHandItem()) != null;
    }

    public static boolean hasCustomCrosshair() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.player.isSpectator()) return false;
        ChargeWeaponConfig cfg = ChargeWeaponConfig.of(mc.player.getMainHandItem());
        return cfg != null && cfg.hudCrosshairBars;
    }

    public static boolean isCharging() {
        return charging && isActive();
    }

    public static float getChargeProgress() {
        if (!isActive()) return 0f;
        if (charging && chargeStartMs > 0L) {
            Minecraft mc = Minecraft.getInstance();
            LocalPlayer player = mc.player;
            if (player != null) {
                ItemStack stack = player.getMainHandItem();
                ChargeWeaponConfig cfg = ChargeWeaponConfig.of(stack);
                if (cfg != null) {
                    ChargeWeaponConfig.SkinSpec skin = cfg.resolveSkin(stack);
                    float elapsedSec = (System.currentTimeMillis() - chargeStartMs) / 1000.0f;
                    return Math.max(0.01f, Math.min(1.0f, elapsedSec / skin.chargeTimeSec));
                }
            }
        }
        return chargeProgress;
    }

    public static Component getToastText() {
        return System.currentTimeMillis() <= toastUntilMs ? toastText : null;
    }

    @Nullable
    public static Component getToastSubText() {
        return System.currentTimeMillis() <= toastUntilMs ? toastSubText : null;
    }

    @Nullable
    public static ResourceLocation getToastAmmoId() {
        return System.currentTimeMillis() <= toastUntilMs ? toastAmmoId : null;
    }

    public static int getToastColor() {
        return toastColor;
    }

    public static float getToastAlpha() {
        long remain = toastUntilMs - System.currentTimeMillis();
        if (remain <= 0L) return 0f;
        if (remain < 450L) return Math.max(0f, remain / 450.0f);
        return 1.0f;
    }

    public static boolean isSwitchFlashing() {
        return System.currentTimeMillis() <= switchFlashUntilMs;
    }

    /**
     * Smooth quadratic FOV focus while drawing the bowstring. Gently softens when already aiming
     * down sights so {@code iron_zoom} and charge zoom combine cleanly without excessive tunnel vision.
     */
    @SubscribeEvent
    public static void onComputeFov(ComputeFovModifierEvent event) {
        if (!isActive()) return;
        float p = getChargeProgress();
        if (p > 0.005f) {
            float eased = p * p;
            float aimBlend = 0f;
            Minecraft mc = Minecraft.getInstance();
            if (mc.player != null) {
                IGunOperator op = IGunOperator.fromLivingEntity(mc.player);
                aimBlend = Math.max(0f, Math.min(1f, op.getSynAimingProgress()));
            }
            float zoomDepth = 0.13f * (1.0f - aimBlend) + 0.06f * aimBlend;
            event.setNewFovModifier(event.getNewFovModifier() * (1.0f - eased * zoomDepth));
        }
    }

    @SubscribeEvent
    public static void onMouseButton(InputEvent.MouseButton.Post event) {
        if (event.getAction() != GLFW.GLFW_PRESS) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.player.isSpectator() || !mc.player.isAlive()) return;
        if (!InputExtraCheck.isInGame() || mc.screen != null) return;
        if (!isActive()) return;
        InputConstants.Key shootKey = ShootKey.SHOOT_KEY.getKey();
        if (shootKey.getType() == InputConstants.Type.MOUSE && event.getButton() == shootKey.getValue()) {
            bufferedTapUntilMs = System.currentTimeMillis() + TAP_BUFFER_MS;
        }
    }

    /**
     * Called once per client tick (Phase.END) from {@code ChargeShootKeyMixin} at HEAD of
     * {@code ShootKey.autoShoot}. Returns {@code true} when holding a {@code tml_charge_weapon}
     * so TaCZ's default gun firing is completely bypassed.
     */
    public static boolean handleClientTick() {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || player.isSpectator() || !player.isAlive()) {
            resetState(false);
            return false;
        }
        ItemStack stack = player.getMainHandItem();
        ChargeWeaponConfig cfg = ChargeWeaponConfig.of(stack);
        if (cfg == null) {
            resetState(charging);
            return false;
        }
        if (!InputExtraCheck.isInGame() || mc.screen != null) {
            if (charging) cancelCharge(true);
            bufferedTapUntilMs = 0L;
            wasShootKeyDown = false;
            return true;
        }

        IGun gun = IGun.getIGunOrNull(stack);
        ResourceLocation gunId = gun == null ? null : gun.getGunId(stack);

        // Cancel charge cleanly if hotbar slot or weapon changed
        if (player.getInventory().selected != lastSelectedSlot
                || (gunId != null && !gunId.equals(lastGunId))) {
            if (charging) cancelCharge(true);
            bufferedTapUntilMs = 0L;
            lastSelectedSlot = player.getInventory().selected;
            lastGunId = gunId;
            wasShootKeyDown = ShootKey.SHOOT_KEY.isDown();
            return true;
        }

        long now = System.currentTimeMillis();
        boolean keyDown = ShootKey.SHOOT_KEY.isDown();
        ChargeWeaponConfig.SkinSpec skin = cfg.resolveSkin(stack);
        IGunOperator op = IGunOperator.fromLivingEntity(player);
        boolean aiming = op.getSynIsAiming() || op.getSynAimingProgress() > 0.35f;

        // Cancel charge if player starts sprinting hard
        if (charging && player.isSprinting() && op.getSynSprintTime() > 0.15f) {
            cancelCharge(true);
            bufferedTapUntilMs = 0L;
            wasShootKeyDown = keyDown;
            return true;
        }

        if (keyDown) {
            if (!charging) {
                if (now >= cooldownUntilMs && now >= switchUntilMs) {
                    bufferedTapUntilMs = 0L;
                    ChargeWeaponConfig.AmmoSpec active = cfg.resolveActiveAmmo(stack);
                    int avail = ChargeWeaponAmmoHelper.countAmmo(player, active.id);
                    if (avail <= 0 && ChargeWeaponAmmoHelper.findFirstAvailable(player, cfg) == null) {
                        if (!wasShootKeyDown) {
                            showToast(Component.translatable("taczmeshloader.bow.no_ammo"), 0xFF6B6B, 1400L);
                        }
                    } else {
                        beginCharge(player, stack, cfg, skin, aiming, now);
                    }
                }
            } else {
                float elapsedSec = (now - chargeStartMs) / 1000.0f;
                float prev = chargeProgress;
                chargeProgress = Math.max(0.01f, Math.min(1.0f, elapsedSec / skin.chargeTimeSec));
                if (chargeProgress >= 1.0f && prev < 1.0f && !fullChargeNotified) {
                    fullChargeNotified = true;
                    if (cfg.soundFullCharge != null) {
                        SoundPlayManager.playClientSound(player, cfg.soundFullCharge, 0.80f, 1.0f, 16);
                    }
                }
            }
        } else if (charging) {
            bufferedTapUntilMs = 0L;
            float elapsedSec = (now - chargeStartMs) / 1000.0f;
            float finalCharge = Math.max(chargeProgress, Math.min(1.0f, elapsedSec / skin.chargeTimeSec));
            stopChargeSound();
            charging = false;
            chargeStartMs = -1L;
            fullChargeNotified = false;

            if (finalCharge >= cfg.minChargeRatio) {
                fireBowShot(player, stack, skin, aiming, finalCharge, now);
            } else {
                // Smoothly relax draw instead of firing on an accidental micro-click
                ChargeWeaponNetwork.sendToServer(new ChargeWeaponNetwork.ActionC2SPacket(
                        ChargeWeaponNetwork.Action.CANCEL_CHARGE, 0f, aiming, player.getXRot(), player.getYRot()));
            }
        } else if (bufferedTapUntilMs > 0L) {
            if (now > bufferedTapUntilMs) {
                bufferedTapUntilMs = 0L;
            } else if (now >= cooldownUntilMs && now >= switchUntilMs) {
                bufferedTapUntilMs = 0L;
                ChargeWeaponConfig.AmmoSpec active = cfg.resolveActiveAmmo(stack);
                int avail = ChargeWeaponAmmoHelper.countAmmo(player, active.id);
                if (avail <= 0 && ChargeWeaponAmmoHelper.findFirstAvailable(player, cfg) == null) {
                    showToast(Component.translatable("taczmeshloader.bow.no_ammo"), 0xFF6B6B, 1400L);
                } else {
                    float quickCharge = Math.max(0.01f, cfg.minChargeRatio);
                    fireBowShot(player, stack, skin, aiming, quickCharge, now);
                }
            }
        } else if (chargeProgress > 0f) {
            chargeProgress = Math.max(0f, chargeProgress - 0.16f);
        }

        wasShootKeyDown = keyDown;
        return true;
    }

    private static void fireBowShot(LocalPlayer player, ItemStack stack,
                                    ChargeWeaponConfig.SkinSpec skin, boolean aiming,
                                    float finalCharge, long now) {
        chargeProgress = 0f;
        cooldownUntilMs = now + Math.round(skin.cooldownSec * 1000f);
        ChargeWeaponNetwork.sendToServer(new ChargeWeaponNetwork.ActionC2SPacket(
                ChargeWeaponNetwork.Action.RELEASE_FIRE,
                finalCharge,
                aiming,
                player.getXRot(),
                player.getYRot()));
        triggerAnimation(stack, GunAnimationConstant.INPUT_SHOOT);
        float kick = (0.30f + 0.60f * finalCharge) * (aiming ? 0.50f : 1.0f);
        player.setXRot(Math.max(-90f, player.getXRot() - kick));
    }

    private static void beginCharge(LocalPlayer player, ItemStack stack, ChargeWeaponConfig cfg,
                                    ChargeWeaponConfig.SkinSpec skin, boolean aiming, long now) {
        charging = true;
        chargeStartMs = now;
        chargeProgress = 0.01f;
        fullChargeNotified = false;

        ChargeWeaponNetwork.sendToServer(new ChargeWeaponNetwork.ActionC2SPacket(
                ChargeWeaponNetwork.Action.START_CHARGE, 0f, aiming, player.getXRot(), player.getYRot()));

        stopChargeSound();
        ResourceLocation drawSnd = skin.chargeSoundOverride != null
                ? skin.chargeSoundOverride
                : (aiming && cfg.soundChargeAim != null ? cfg.soundChargeAim : cfg.soundCharge);
        if (drawSnd != null) {
            float pitch = Math.max(0.75f, Math.min(1.65f, cfg.chargeTimeSec / skin.chargeTimeSec));
            activeChargeSound = SoundPlayManager.playClientSound(player, drawSnd, 0.85f, pitch, 16);
        }
    }

    public static void requestSwitchAmmo() {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null) return;
        ItemStack stack = player.getMainHandItem();
        ChargeWeaponConfig cfg = ChargeWeaponConfig.of(stack);
        if (cfg == null) return;
        long now = System.currentTimeMillis();
        if (now < switchUntilMs) return;
        bufferedTapUntilMs = 0L;
        if (charging) {
            cancelCharge(true);
        }
        switchUntilMs = now + Math.round(cfg.switchCooldownSec * 1000f);
        ChargeWeaponNetwork.sendToServer(new ChargeWeaponNetwork.ActionC2SPacket(
                ChargeWeaponNetwork.Action.SWITCH_AMMO, 0f, false, player.getXRot(), player.getYRot()));
    }

    public static boolean handleReloadKey() {
        if (!isActive()) return false;
        if (charging) {
            cancelCharge(true);
        }
        return true;
    }

    public static void cancelCharge(boolean notifyServer) {
        stopChargeSound();
        boolean wasCharging = charging;
        charging = false;
        chargeStartMs = -1L;
        fullChargeNotified = false;
        bufferedTapUntilMs = 0L;
        if (notifyServer && wasCharging) {
            Minecraft mc = Minecraft.getInstance();
            LocalPlayer p = mc.player;
            float rx = p != null ? p.getXRot() : 0f;
            float ry = p != null ? p.getYRot() : 0f;
            ChargeWeaponNetwork.sendToServer(new ChargeWeaponNetwork.ActionC2SPacket(
                    ChargeWeaponNetwork.Action.CANCEL_CHARGE, 0f, false, rx, ry));
        }
    }

    private static void resetState(boolean notifyServer) {
        cancelCharge(notifyServer);
        chargeProgress = 0f;
        cooldownUntilMs = 0L;
        switchUntilMs = 0L;
        lastSelectedSlot = -1;
        lastGunId = null;
        wasShootKeyDown = false;
        bufferedTapUntilMs = 0L;
    }

    private static void stopChargeSound() {
        if (activeChargeSound != null) {
            try {
                activeChargeSound.setStop();
            } catch (Throwable ignored) {}
            activeChargeSound = null;
        }
    }

    private static void triggerAnimation(ItemStack stack, String input) {
        try {
            TimelessAPI.getGunDisplay(stack).ifPresent(display -> {
                var sm = display.getAnimationStateMachine();
                if (sm != null) sm.trigger(input);
            });
        } catch (Throwable ignored) {}
    }

    public static void handleFeedback(ChargeWeaponNetwork.FeedbackS2CPacket msg) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null) return;

        switch (msg.type) {
            case AMMO_SWITCHED -> {
                Component name = Component.translatable(msg.textKey);
                int color = resolveAmmoColor(player, msg.resourceId, 0x77EE99);
                Component line = Component.translatable("taczmeshloader.bow.switched_ammo", name);
                Component sub = resolveEffectLabel(player, msg.resourceId);
                showToast(line, sub, msg.resourceId, color, 2400L);
                switchFlashUntilMs = System.currentTimeMillis() + 500L;
                triggerAnimation(player.getMainHandItem(), GunAnimationConstant.INPUT_FIRE_SELECT);
            }
            case AMMO_AUTO_SWITCHED -> {
                Component name = Component.translatable(msg.textKey);
                int color = resolveAmmoColor(player, msg.resourceId, 0xFFD166);
                Component line = Component.translatable("taczmeshloader.bow.auto_switched_ammo", name);
                Component sub = resolveEffectLabel(player, msg.resourceId);
                showToast(line, sub, msg.resourceId, color, 2600L);
                switchFlashUntilMs = System.currentTimeMillis() + 600L;
                triggerAnimation(player.getMainHandItem(), GunAnimationConstant.INPUT_FIRE_SELECT);
            }
            case ONLY_ONE_AMMO -> {
                Component name = Component.translatable(msg.textKey);
                int color = resolveAmmoColor(player, msg.resourceId, 0xCBD5E1);
                Component line = Component.translatable("taczmeshloader.bow.only_one_ammo", name);
                showToast(line, null, msg.resourceId, color, 1800L);
            }
            case NO_AMMO -> {
                cancelCharge(false);
                chargeProgress = 0f;
                Component line = Component.translatable("taczmeshloader.bow.no_ammo").withStyle(ChatFormatting.RED);
                showToast(line, null, null, 0xFF6B6B, 1800L);
            }
            case SHOT_CONFIRMED -> {
                // World sound already broadcast by server
            }
            case WORLD_SOUND -> {
                if (msg.resourceId == null) return;
                double dist = player.position().distanceTo(new Vec3(msg.x, msg.y, msg.z));
                float maxRange = Math.max(8.0f, msg.range);
                if (dist > maxRange) return;
                float atten = (float) Math.max(0.08, 1.0 - (dist / maxRange) * 0.88);
                float vol = Math.max(0.05f, Math.min(2.0f, msg.volume * atten));
                SoundPlayManager.playClientSound(player, msg.resourceId, vol, msg.pitch, Math.round(maxRange));
            }
            case ARROW_STUCK -> {
                if (mc.level == null) return;
                Entity ent = mc.level.getEntity(msg.count);
                if (ent instanceof EntityKineticBullet bullet
                        && (Object) bullet instanceof ChargeArrowAccess access) {
                    ChargeArrowData data = access.tml$getChargeArrowData();
                    if (data != null) {
                        applyClientStuck(bullet, data, msg.x, msg.y, msg.z, msg.volume, msg.pitch);
                        return;
                    }
                }
                if (PENDING_STUCK_ARROWS.size() >= MAX_PENDING_STUCK) {
                    Iterator<Integer> it = PENDING_STUCK_ARROWS.keySet().iterator();
                    if (it.hasNext()) {
                        it.next();
                        it.remove();
                    }
                }
                PENDING_STUCK_ARROWS.put(msg.count, new StuckSnapshot(msg.x, msg.y, msg.z, msg.volume, msg.pitch));
            }
        }
    }

    public static void applyClientStuck(EntityKineticBullet bullet, ChargeArrowData data,
                                        double x, double y, double z, float yRot, float xRot) {
        data.stuck = true;
        data.stuckX = x;
        data.stuckY = y;
        data.stuckZ = z;
        data.stuckYRot = yRot;
        data.stuckXRot = xRot;
        bullet.setPos(x, y, z);
        bullet.xo = x;
        bullet.yo = y;
        bullet.zo = z;
        bullet.setYRot(yRot);
        bullet.yRotO = yRot;
        bullet.setXRot(xRot);
        bullet.xRotO = xRot;
        bullet.setOldPosAndRot();
        bullet.setDeltaMovement(Vec3.ZERO);
        if ((Object) bullet instanceof ChargeBulletAccessor acc) {
            acc.tml$setIsTracerAmmo(false);
        }
    }

    public static void checkPendingStuck(EntityKineticBullet bullet, ChargeArrowData data) {
        if (bullet == null || data == null) return;
        StuckSnapshot snap = PENDING_STUCK_ARROWS.remove(bullet.getId());
        if (snap != null) {
            applyClientStuck(bullet, data, snap.x, snap.y, snap.z, snap.yRot, snap.xRot);
        }
    }

    /**
     * Spawns a slim, non-obstructive interpolated MC particle trail along each tick's arrow flight
     * segment. Strictly skips particles within 4.2 blocks of the camera so firing (even 3-arrow
     * volleys or ADS) never obscures the player's view.
     */
    public static void spawnArrowTrail(EntityKineticBullet bullet, ChargeArrowData data) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || bullet == null || data == null || data.stuck) return;
        if (bullet.tickCount <= 1) return;

        Vec3 camPos = mc.gameRenderer.getMainCamera().getPosition();
        double x1 = bullet.getX();
        double y1 = bullet.getY();
        double z1 = bullet.getZ();
        Vec3 vel = bullet.getDeltaMovement();
        double x0 = bullet.xo;
        double y0 = bullet.yo;
        double z0 = bullet.zo;

        float r = ((data.rgbColor >> 16) & 0xFF) / 255.0f;
        float g = ((data.rgbColor >> 8) & 0xFF) / 255.0f;
        float b = (data.rgbColor & 0xFF) / 255.0f;
        // Slim arrow-width ribbon (0.42 ~ 0.58) instead of chunky clouds
        float dustScale = 0.42f + 0.16f * data.chargeRatio;
        DustParticleOptions dust = new DustParticleOptions(new Vector3f(r, g, b), dustScale);
        ParticleOptions primary = resolveTrailParticle(data);

        int steps = Math.max(2, Math.min(4, (int) Math.ceil(vel.length() * 1.0)));
        final double minCamDistSq = 4.2 * 4.2;
        for (int i = 1; i <= steps; i++) {
            double t = (double) i / (double) steps;
            double px = x0 + (x1 - x0) * t;
            double py = y0 + (y1 - y0) * t;
            double pz = z0 + (z1 - z0) * t;
            if (camPos.distanceToSqr(px, py, pz) < minCamDistSq) continue;
            mc.level.addParticle(dust, px, py, pz, 0.0, 0.0, 0.0);
        }
        // Single crisp elemental accent particle at the arrow tail (only when well clear of camera)
        if (primary != null && camPos.distanceToSqr(x1, y1, z1) >= minCamDistSq) {
            mc.level.addParticle(primary, x1, y1, z1, -vel.x * 0.02, -vel.y * 0.02, -vel.z * 0.02);
        }
    }

    @Nullable
    private static ParticleOptions resolveTrailParticle(ChargeArrowData data) {
        return switch (data.effectType) {
            case PENETRATE -> ParticleTypes.ELECTRIC_SPARK;
            case EXPLOSION -> ParticleTypes.FLAME;
            case BURN -> ParticleTypes.FLAME;
            case ICE -> ParticleTypes.SNOWFLAKE;
            case VENOM -> ParticleTypes.SNEEZE;
            default -> data.chargeRatio >= 0.70f ? ParticleTypes.CRIT : null;
        };
    }

    private static int resolveAmmoColor(LocalPlayer player, @Nullable ResourceLocation ammoId, int fallback) {
        if (player == null || ammoId == null) return fallback;
        ChargeWeaponConfig cfg = ChargeWeaponConfig.of(player.getMainHandItem());
        if (cfg == null) return fallback;
        ChargeWeaponConfig.AmmoSpec spec = cfg.ammoById.get(ammoId);
        return spec != null ? spec.hudColor : fallback;
    }

    @Nullable
    private static Component resolveEffectLabel(LocalPlayer player, @Nullable ResourceLocation ammoId) {
        if (player == null || ammoId == null) return null;
        ChargeWeaponConfig cfg = ChargeWeaponConfig.of(player.getMainHandItem());
        if (cfg == null) return null;
        ChargeWeaponConfig.AmmoSpec spec = cfg.ammoById.get(ammoId);
        if (spec == null || spec.effect == null) return null;
        String key = switch (spec.effect.type) {
            case PENETRATE -> "taczmeshloader.bow.effect.penetrate";
            case EXPLOSION -> "taczmeshloader.bow.effect.explosion";
            case BURN -> "taczmeshloader.bow.effect.burn";
            case ICE -> "taczmeshloader.bow.effect.ice";
            case VENOM -> "taczmeshloader.bow.effect.venom";
            default -> "taczmeshloader.bow.effect.normal";
        };
        net.minecraft.network.chat.MutableComponent label = Component.translatable(key);
        if (spec.recoverable) {
            label.append(Component.literal(" · "))
                 .append(Component.translatable("taczmeshloader.bow.effect.recoverable"));
        }
        return label;
    }

    private static Component buildActionBarLine(Component main, @Nullable Component sub, int color) {
        net.minecraft.network.chat.MutableComponent out = main.copy().withStyle(Style.EMPTY.withColor(color));
        if (sub != null) {
            out.append(Component.literal(" · ").withStyle(ChatFormatting.DARK_GRAY))
               .append(sub.copy().withStyle(ChatFormatting.GRAY));
        }
        return out;
    }

    private static void showToast(Component text, int color, long durationMs) {
        showToast(text, null, null, color, durationMs);
    }

    private static void showToast(Component text, @Nullable Component subText,
                                  @Nullable ResourceLocation ammoId, int color, long durationMs) {
        toastText = text;
        toastSubText = subText;
        toastAmmoId = ammoId;
        toastColor = color;
        toastUntilMs = System.currentTimeMillis() + durationMs;
    }

    @SubscribeEvent
    public static void onItemTooltip(ItemTooltipEvent event) {
        ItemStack stack = event.getItemStack();
        if (stack.isEmpty()) return;
        IAmmo ammo = IAmmo.getIAmmoOrNull(stack);
        if (ammo == null) return;
        int max = ChargeWeaponAmmoHelper.getRecoverMax(stack);
        int used = ChargeWeaponAmmoHelper.getRecoverUsed(stack);
        if (max <= 0) {
            max = ChargeWeaponConfig.lookupMaxRecoverCount(ammo.getAmmoId(stack));
        }
        if (max <= 0) return;
        int remain = Math.max(0, max - used);
        if (remain <= 0) {
            event.getToolTip().add(
                    Component.translatable("taczmeshloader.bow.tooltip.recover_exhausted", max)
                            .withStyle(ChatFormatting.RED));
        } else {
            ChatFormatting color = (remain * 2 <= max) ? ChatFormatting.GOLD : ChatFormatting.GREEN;
            event.getToolTip().add(
                    Component.translatable("taczmeshloader.bow.tooltip.recover_left", remain, max)
                            .withStyle(color));
        }
    }

    @SubscribeEvent
    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        resetState(false);
        PENDING_STUCK_ARROWS.clear();
        ChargeWeaponConfig.clearCache();
    }
}
