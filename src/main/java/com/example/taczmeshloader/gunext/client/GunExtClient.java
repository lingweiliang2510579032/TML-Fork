package com.example.taczmeshloader.gunext.client;

import com.example.taczmeshloader.gunext.GunExtBulletAccess;
import com.example.taczmeshloader.gunext.GunExtBulletData;
import com.example.taczmeshloader.gunext.GunExtConfig;
import com.example.taczmeshloader.gunext.GunExtNetwork;
import com.example.taczmeshloader.mixin.bow.ChargeBulletAccessor;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.client.gameplay.IClientPlayerGunOperator;
import com.tacz.guns.api.client.other.KeepingItemRenderer;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.event.common.GunFireEvent;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.api.item.gun.FireMode;
import com.tacz.guns.client.input.AimKey;
import com.tacz.guns.client.input.ShootKey;
import com.tacz.guns.client.sound.GunSoundInstance;
import com.tacz.guns.client.sound.SoundPlayManager;
import com.tacz.guns.entity.EntityKineticBullet;
import com.tacz.guns.resource.modifier.AttachmentPropertyManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import org.lwjgl.glfw.GLFW;

import javax.annotation.Nullable;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Client-side controller for data-driven gun extensions: mode switch sync, minigun spinup,
 * homing missile target lock-on, gravity grab input/tether state, and world VFX routing.
 */
@OnlyIn(Dist.CLIENT)
public final class GunExtClient {

    public static final class GrabVisual {
        public final int grabberId;
        public final int targetId;
        public final float r, g, b;
        public final int phase;
        public final long phaseStartMs;
        public final long phaseDurationMs;

        public GrabVisual(int grabberId, int targetId, float r, float g, float b) {
            this(grabberId, targetId, r, g, b, 1, System.currentTimeMillis(), 0L);
        }

        public GrabVisual(int grabberId, int targetId, float r, float g, float b,
                          int phase, long phaseStartMs, long phaseDurationMs) {
            this.grabberId = grabberId;
            this.targetId = targetId;
            this.r = r;
            this.g = g;
            this.b = b;
            this.phase = phase;
            this.phaseStartMs = phaseStartMs;
            this.phaseDurationMs = Math.max(0L, phaseDurationMs);
        }
    }

    public static final class MissileHudSnapshot {
        public final int charges;
        public final int maxCharges;
        public final float rechargeProgress;

        public MissileHudSnapshot(int charges, int maxCharges, float rechargeProgress) {
            this.charges = charges;
            this.maxCharges = maxCharges;
            this.rechargeProgress = rechargeProgress;
        }
    }

    public static final class WeakpointComboSnapshot {
        public final int combo;
        public final int maxCombo;
        public final long expireAtMs;
        public final long totalDurationMs;
        public final long lastHitMs;

        public WeakpointComboSnapshot(int combo, int maxCombo, long expireAtMs, long totalDurationMs, long lastHitMs) {
            this.combo = combo;
            this.maxCombo = maxCombo;
            this.expireAtMs = expireAtMs;
            this.totalDurationMs = totalDurationMs;
            this.lastHitMs = lastHitMs;
        }
    }

    public static final class TrackedMissileTarget {
        public final int entityId;
        public final float progress;
        public final boolean primaryLocked;
        public final long lockedMs;

        public TrackedMissileTarget(int entityId, float progress, boolean primaryLocked, long lockedMs) {
            this.entityId = entityId;
            this.progress = progress;
            this.primaryLocked = primaryLocked;
            this.lockedMs = lockedMs;
        }
    }

    private static final class MissileTrackEntry {
        final int entityId;
        int hitTicks;
        int missTicks;
        long lockedMs;

        MissileTrackEntry(int entityId, int hitTicks) {
            this.entityId = entityId;
            this.hitTicks = hitTicks;
            this.missTicks = 0;
            this.lockedMs = 0L;
        }
    }

    // Tracked weapons & mode-switch hand sync
    private static int lastSlot = -1;
    private static ResourceLocation lastGunId = null;

    // Minigun spinup state
    private static boolean clientSpinHeld = false;
    private static float spinProgress = 0f;
    private static float spinAngleRad = 0f;
    private static long lastRenderNs = System.nanoTime();
    private static long lastWarmLoopTick = -100L;
    @Nullable private static GunSoundInstance activeSpinSound = null;

    // Bounded T-pattern recoil state
    private static int recoilShotCount = 0;
    private static int recoilYawDir = 1;
    private static float targetRecoilPitch = 0f;
    private static float targetRecoilYaw = 0f;
    private static float appliedRecoilPitch = 0f;
    private static float appliedRecoilYaw = 0f;
    private static long lastBoundedShotMs = 0L;
    private static float lastPlayerXRot = 0f;
    private static boolean hasLastPlayerXRot = false;

    // Homing missile state
    private static final Map<ResourceLocation, MissileHudSnapshot> MISSILE_HUD = new ConcurrentHashMap<>();
    private static boolean missileModeActive = false;
    private static final List<MissileTrackEntry> TRACKED_MISSILE_TARGETS = new ArrayList<>();
    private static int primaryLockedTargetId = -1;
    private static long lockCompletedMs = 0L;
    private static int lastFireTick = -100;
    private static boolean prevRmbDown = false;
    private static boolean prevLmbDown = false;

    // Gravity grab state
    private static boolean clientGrabRequested = false;
    private static int grabThrowBlockTicks = 0;
    private static boolean passiveAimLocked = false;
    private static int passiveScanTick = 0;
    private static long grabLoopTick = -100L;
    private static final Map<Integer, GrabVisual> ACTIVE_GRABS = new ConcurrentHashMap<>();

    // Tracked special projectiles for glowing 3D rendering
    private static final Set<Integer> SPECIAL_BULLET_IDS = ConcurrentHashMap.newKeySet();

    // Weakpoint combo HUD state per weapon ID
    private static final Map<ResourceLocation, WeakpointComboSnapshot> WEAKPOINT_COMBO_HUD = new ConcurrentHashMap<>();

    // Hold-to-throw state (press & hold LMB to cook/hold projectile, release LMB to throw)
    private static boolean throwHoldActive = false;
    private static boolean throwReleaseFiring = false;
    private static int throwHoldCooldownTicks = 0;
    private static long lastPvePvpPressMs = 0L;

    private GunExtClient() {}

    // -------------------------------------------------------------------------
    // Public Queries for Mixins / Models / HUD / VFX
    // -------------------------------------------------------------------------

    @Nullable
    public static GunExtConfig.MinigunSpinupSpec activeSpinSpec(@Nullable ItemStack stack) {
        GunExtConfig cfg = GunExtConfig.of(stack);
        return cfg != null ? cfg.minigunSpinup : null;
    }

    public static float getSpinProgress() {
        return spinProgress;
    }

    public static float getSpinAngleRad() {
        return spinAngleRad;
    }

    public static boolean shouldBlockShoot() {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || mc.screen != null) return false;
        ItemStack stack = player.getMainHandItem();
        GunExtConfig cfg = GunExtConfig.of(stack);
        if (cfg == null) return false;
        if (cfg.gravityGrab != null && cfg.gravityGrab.throwOnLmb && (isLocalPlayerGrabbing() || grabThrowBlockTicks > 0)) return true;
        if (cfg.homingMissile != null && cfg.homingMissile.toggleMode && missileModeActive) return true;
        if (cfg.minigunSpinup != null && spinProgress < 0.90f) return true;
        if (cfg.projectile != null && cfg.projectile.holdToThrow && !throwReleaseFiring) return true;
        return false;
    }

    public static void onHoldThrowShootAttempt() {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || mc.screen != null || !mc.isWindowActive() || mc.isPaused()) return;
        if (throwReleaseFiring || throwHoldActive || throwHoldCooldownTicks > 0) return;
        ItemStack stack = player.getMainHandItem();
        GunExtConfig cfg = GunExtConfig.of(stack);
        if (cfg == null || cfg.projectile == null || !cfg.projectile.holdToThrow) return;
        if (!canStartHoldThrow(player, stack)) return;
        startHoldThrow(player, cfg.projectile);
    }

    private static boolean canStartHoldThrow(LocalPlayer player, ItemStack stack) {
        if (!player.isAlive() || player.isSpectator()) return false;
        if (!(stack.getItem() instanceof IGun g)) return false;
        boolean hasAmmo = g.getCurrentAmmoCount(stack) > 0 || g.hasBulletInBarrel(stack);
        if (!hasAmmo) return false;
        try {
            IGunOperator op = IGunOperator.fromLivingEntity(player);
            if (op.getSynReloadState().getStateType().isReloading()) return false;
            if (op.getSynDrawCoolDown() > 0L) return false;
        } catch (Throwable ignored) {}
        return true;
    }

    private static void startHoldThrow(LocalPlayer player, GunExtConfig.ProjectileSpec spec) {
        throwHoldActive = true;
        triggerStateAnim(player, "tml_throw_hold");
        if (spec.soundHoldStart != null) {
            SoundPlayManager.playClientSound(player, spec.soundHoldStart, 0.85f, 1.0f, 24, false);
        }
    }

    public static boolean isMissileModeActive() {
        return missileModeActive;
    }

    public static int getLockedTargetId() {
        return primaryLockedTargetId;
    }

    public static long getLockCompletedMs() {
        return lockCompletedMs;
    }

    public static float getLockProgress(ItemStack stack) {
        GunExtConfig cfg = GunExtConfig.of(stack);
        if (cfg == null || cfg.homingMissile == null || TRACKED_MISSILE_TARGETS.isEmpty()) return 0f;
        int bestTicks = 0;
        for (MissileTrackEntry e : TRACKED_MISSILE_TARGETS) {
            if (e.entityId == primaryLockedTargetId) {
                return Math.max(0f, Math.min(1f, e.hitTicks / (float) cfg.homingMissile.lockTicks));
            }
            if (e.hitTicks > bestTicks) bestTicks = e.hitTicks;
        }
        return Math.max(0f, Math.min(1f, bestTicks / (float) cfg.homingMissile.lockTicks));
    }

    public static List<TrackedMissileTarget> getTrackedMissileTargets(@Nullable ItemStack stack) {
        GunExtConfig cfg = GunExtConfig.of(stack);
        if (cfg == null || cfg.homingMissile == null || TRACKED_MISSILE_TARGETS.isEmpty()) {
            return Collections.emptyList();
        }
        int need = Math.max(1, cfg.homingMissile.lockTicks);
        List<TrackedMissileTarget> out = new ArrayList<>(TRACKED_MISSILE_TARGETS.size());
        for (MissileTrackEntry e : TRACKED_MISSILE_TARGETS) {
            float p = Math.max(0f, Math.min(1f, e.hitTicks / (float) need));
            boolean isPrimary = cfg.homingMissile.stickyRedLock
                    ? (e.hitTicks >= need)
                    : ((e.entityId == primaryLockedTargetId) && (e.hitTicks >= need));
            out.add(new TrackedMissileTarget(e.entityId, p, isPrimary, e.lockedMs));
        }
        return out;
    }

    @Nullable
    public static MissileHudSnapshot getMissileHud(@Nullable ResourceLocation gunId,
                                                   @Nullable GunExtConfig.HomingMissileSpec spec) {
        if (gunId == null) return null;
        MissileHudSnapshot snap = MISSILE_HUD.get(gunId);
        if (snap == null && spec != null) {
            return new MissileHudSnapshot(spec.maxMissiles, spec.maxMissiles, 0f);
        }
        return snap;
    }

    public static boolean isLocalPlayerGrabbing() {
        Minecraft mc = Minecraft.getInstance();
        return mc.player != null && ACTIVE_GRABS.containsKey(mc.player.getId());
    }

    @Nullable
    public static GrabVisual getLocalPlayerGrab() {
        Minecraft mc = Minecraft.getInstance();
        return mc.player != null ? ACTIVE_GRABS.get(mc.player.getId()) : null;
    }

    public static Collection<GrabVisual> getActiveGrabs() {
        return ACTIVE_GRABS.values();
    }

    public static Collection<Integer> getSpecialBulletIds() {
        return SPECIAL_BULLET_IDS;
    }

    public static void trackSpecialBullet(int entityId) {
        SPECIAL_BULLET_IDS.add(entityId);
    }

    @Nullable
    public static WeakpointComboSnapshot getWeakpointComboHud(@Nullable ResourceLocation gunId) {
        if (gunId == null) return null;
        WeakpointComboSnapshot snap = WEAKPOINT_COMBO_HUD.get(gunId);
        if (snap == null) return null;
        if (snap.combo <= 0 || System.currentTimeMillis() >= snap.expireAtMs) {
            WEAKPOINT_COMBO_HUD.remove(gunId, snap);
            return null;
        }
        return snap;
    }

    // -------------------------------------------------------------------------
    // Server Confirm & Sync Handlers
    // -------------------------------------------------------------------------

    public static void onModeSwitched(ResourceLocation nextId) {
        if (nextId == null) return;
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null) return;

        ItemStack stack = player.getMainHandItem();
        if (!stack.isEmpty() && stack.getItem() instanceof IGun gun) {
            if (!nextId.equals(gun.getGunId(stack))) {
                gun.setGunId(stack, nextId);
            }
            TimelessAPI.getCommonGunIndex(nextId).ifPresent(idx -> {
                List<FireMode> modes = idx.getGunData().getFireModeSet();
                if (modes != null && !modes.isEmpty()) {
                    FireMode cur = gun.getFireMode(stack);
                    if (cur == FireMode.UNKNOWN || !modes.contains(cur)) {
                        gun.setFireMode(stack, modes.get(0));
                    }
                }
            });
            AttachmentPropertyManager.postChangeEvent(player, stack);
            KeepingItemRenderer.getRenderer().keep(stack, 1L);
            try {
                IClientPlayerGunOperator.fromLocalPlayer(player).draw(stack);
            } catch (Throwable ignored) {}
        }
        resetWeaponControls(player, true);
        lastGunId = nextId;
    }

    public static void handleSyncPacket(GunExtNetwork.SyncS2CPacket pkt) {
        if (pkt == null) return;
        Minecraft mc = Minecraft.getInstance();
        switch (pkt.type) {
            case MISSILE_STATE -> {
                if (pkt.rl != null) {
                    float progress = pkt.intD > 0 ? Math.max(0f, Math.min(1f, pkt.intC / (float) pkt.intD)) : 0f;
                    MISSILE_HUD.put(pkt.rl, new MissileHudSnapshot(pkt.intA, pkt.intB, progress));
                }
            }
            case GRAB_STATE -> {
                if (pkt.flag && pkt.intB >= 0) {
                    long durMs = Math.max(0, pkt.intD) * 50L;
                    ACTIVE_GRABS.put(pkt.intA, new GrabVisual(
                            pkt.intA, pkt.intB, pkt.fA, pkt.fB, pkt.fC,
                            pkt.intC, System.currentTimeMillis(), durMs));
                    if (mc.player != null && pkt.intA == mc.player.getId()) {
                        passiveAimLocked = false;
                        if (pkt.intC == 2) {
                            triggerStateAnim(mc.player, "tml_grab_catch");
                        } else {
                            triggerStateAnim(mc.player, "tml_grab_pull");
                        }
                    }
                } else {
                    GrabVisual prev = ACTIVE_GRABS.remove(pkt.intA);
                    if (mc.player != null && pkt.intA == mc.player.getId()) {
                        clientGrabRequested = false;
                        passiveAimLocked = false;
                        if (pkt.intC == 3) {
                            grabThrowBlockTicks = Math.max(grabThrowBlockTicks, 8);
                            triggerStateAnim(mc.player, "tml_grab_throw");
                        } else if (prev != null) {
                            triggerStateAnim(mc.player, "tml_grab_end");
                        }
                    }
                }
            }
            case CHAIN_LIGHTNING -> {
                if (pkt.points != null && pkt.points.length >= 6) {
                    GunExtWorldVfxRenderer.addChainLightning(
                            pkt.points, pkt.fA, pkt.fB, pkt.fC, pkt.fD, pkt.intA, pkt.intB, pkt.flag);
                    if (pkt.soundRl != null) {
                        playWorldOrLocalSound(mc, pkt.x, pkt.y, pkt.z, pkt.soundRl, 0.95f, 1.0f);
                    }
                }
            }
            case EXPLOSION_BURST -> {
                GunExtWorldVfxRenderer.addExplosionBurst(pkt.x, pkt.y, pkt.z, pkt.fD, pkt.fA, pkt.fB, pkt.fC);
                if (pkt.soundRl != null) {
                    playWorldOrLocalSound(mc, pkt.x, pkt.y, pkt.z, pkt.soundRl, 1.25f, 1.0f);
                }
            }
            case CLIENT_SOUND -> {
                if (pkt.soundRl != null) {
                    playWorldOrLocalSound(mc, pkt.x, pkt.y, pkt.z, pkt.soundRl, pkt.fA, pkt.fB);
                }
            }
            case WEAKPOINT_COMBO -> {
                if (pkt.rl != null) {
                    if (pkt.intA <= 0 || pkt.intC <= 0) {
                        WEAKPOINT_COMBO_HUD.remove(pkt.rl);
                    } else {
                        long now = System.currentTimeMillis();
                        WeakpointComboSnapshot prev = WEAKPOINT_COMBO_HUD.get(pkt.rl);
                        long hitMs = pkt.flag ? now : (prev != null ? prev.lastHitMs : 0L);
                        WEAKPOINT_COMBO_HUD.put(pkt.rl, new WeakpointComboSnapshot(
                                pkt.intA,
                                Math.max(1, pkt.intB),
                                now + pkt.intC * 50L,
                                Math.max(50L, pkt.intD * 50L),
                                hitMs
                        ));
                    }
                }
            }
            case BULLET_STATE -> {
                if (mc.level != null) {
                    Entity ent = mc.level.getEntity(pkt.intA);
                    if (ent != null) {
                        GunExtBulletData bd = ((Object) ent instanceof GunExtBulletAccess access)
                                ? access.tml$getGunExtBulletData() : null;
                        if (bd != null && bd.mode == GunExtBulletData.Mode.HOMING_MISSILE) {
                            if (pkt.intB >= 0) {
                                bd.targetEntityId = pkt.intB;
                            }
                            ent.setDeltaMovement(pkt.fA, pkt.fB, pkt.fC);
                            double dx = pkt.x - ent.getX();
                            double dy = pkt.y - ent.getY();
                            double dz = pkt.z - ent.getZ();
                            double distSq = dx * dx + dy * dy + dz * dz;
                            if (distSq > 2.25) {
                                ent.setPos(pkt.x, pkt.y, pkt.z);
                                ent.setOldPosAndRot();
                            } else if (distSq > 1e-4) {
                                ent.setPos(ent.getX() + dx * 0.55, ent.getY() + dy * 0.55, ent.getZ() + dz * 0.55);
                            }
                        } else if (bd != null && bd.mode == GunExtBulletData.Mode.RICOCHET) {
                            bd.resting = pkt.flag;
                            bd.targetEntityId = pkt.intB;
                            if ((pkt.intC & 2) != 0) {
                                bd.bounced = true;
                            }
                            if (pkt.intD > 0) {
                                bd.bouncesLeft = pkt.intD - 1;
                            }
                            ent.setDeltaMovement(pkt.fA, pkt.fB, pkt.fC);
                            double horiz = Math.sqrt((double) pkt.fA * pkt.fA + (double) pkt.fC * pkt.fC);
                            float yaw = (float) Math.toDegrees(Mth.atan2(pkt.fA, pkt.fC));
                            float pitch = (float) Math.toDegrees(Mth.atan2(pkt.fB, horiz));
                            boolean smoothMidFlight = (pkt.intC & 1) != 0;
                            if (smoothMidFlight) {
                                double dx = pkt.x - ent.getX();
                                double dy = pkt.y - ent.getY();
                                double dz = pkt.z - ent.getZ();
                                double distSq = dx * dx + dy * dy + dz * dz;
                                if (distSq > 2.25) {
                                    ent.setPos(pkt.x, pkt.y, pkt.z);
                                    ent.setOldPosAndRot();
                                } else if (distSq > 1e-4) {
                                    ent.setPos(ent.getX() + dx * 0.55, ent.getY() + dy * 0.55, ent.getZ() + dz * 0.55);
                                }
                                ent.setYRot(yaw);
                                ent.setXRot(pitch);
                            } else {
                                ent.setPos(pkt.x, pkt.y, pkt.z);
                                ent.setOldPosAndRot();
                                ent.setYRot(yaw);
                                ent.setXRot(pitch);
                                ent.yRotO = yaw;
                                ent.xRotO = pitch;
                            }
                        } else {
                            ent.setPos(pkt.x, pkt.y, pkt.z);
                            ent.setOldPosAndRot();
                            ent.setDeltaMovement(pkt.fA, pkt.fB, pkt.fC);
                            if (bd != null) {
                                bd.resting = pkt.flag;
                            }
                            if (pkt.flag && (Object) ent instanceof ChargeBulletAccessor acc) {
                                acc.tml$setGravity(0.0f);
                            }
                        }
                    }
                }
            }
        }
    }

    private static void playWorldOrLocalSound(Minecraft mc, double x, double y, double z,
                                              ResourceLocation rl, float vol, float pitch) {
        if (mc.player == null || mc.level == null) return;
        double d2 = mc.player.distanceToSqr(x, y, z);
        if (d2 <= 16.0) {
            SoundPlayManager.playClientSound(mc.player, rl, vol, pitch, 32, false);
        } else if (d2 <= 4096.0) {
            float atten = Math.max(0.08f, vol * (float) (1.0 - Math.sqrt(d2) / 64.0));
            SoundPlayManager.playClientSound(mc.player, rl, atten, pitch, 48, false);
        }
        try {
            mc.level.playLocalSound(x, y, z, SoundEvent.createVariableRangeEvent(rl),
                    SoundSource.PLAYERS, vol, pitch, false);
        } catch (Throwable ignored) {}
    }

    private static void triggerStateAnim(LocalPlayer player, String triggerName) {
        if (player == null || triggerName == null || triggerName.isEmpty()) return;
        try {
            ItemStack st = player.getMainHandItem();
            TimelessAPI.getGunDisplay(st).ifPresent(display -> {
                var sm = display.getAnimationStateMachine();
                if (sm != null) {
                    sm.trigger(triggerName);
                }
            });
        } catch (Throwable ignored) {}
    }

    // -------------------------------------------------------------------------
    // Per-Frame & Per-Tick Updates
    // -------------------------------------------------------------------------

    @SubscribeEvent
    public static void onClientGunFire(GunFireEvent event) {
        if (event == null || !event.getLogicalSide().isClient()) return;
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || !player.equals(event.getShooter())) return;
        ItemStack stack = player.getMainHandItem();
        GunExtConfig cfg = GunExtConfig.of(stack);
        if (cfg == null || cfg.boundedRecoil == null) return;
        GunExtConfig.BoundedRecoilSpec br = cfg.boundedRecoil;

        float aimProg = 0f;
        try {
            aimProg = IClientPlayerGunOperator.fromLocalPlayer(player).getClientAimingProgress(1.0f);
        } catch (Throwable ignored) {}
        float poseScale = (aimProg >= 0.5f) ? br.adsScale : br.hipScale;
        float s = poseScale * (player.isCrouching() ? br.crouchScale : 1.0f);
        recoilShotCount++;
        if (recoilShotCount == 1) {
            recoilYawDir = player.getRandom().nextBoolean() ? 1 : -1;
        } else if ((recoilShotCount % br.directionChangeShots) == 0) {
            recoilYawDir = -recoilYawDir;
        }

        float stepP = (recoilShotCount == 1 ? br.pitchFirst : br.pitchStep) * s
                + (player.getRandom().nextFloat() * 2f - 1f) * br.pitchJitter * s;
        targetRecoilPitch = Math.max(0f, Math.min(br.pitchMax * s, Math.max(appliedRecoilPitch, targetRecoilPitch) + stepP));

        float nextYaw = targetRecoilYaw + recoilYawDir * br.yawStep * s * (0.75f + 0.5f * player.getRandom().nextFloat());
        float maxYaw = br.yawMax * s;
        if (Math.abs(nextYaw) > maxYaw) {
            recoilYawDir = -recoilYawDir;
            nextYaw = Mth.clamp(nextYaw, -maxYaw, maxYaw);
        }
        targetRecoilYaw = nextYaw;
        lastBoundedShotMs = System.currentTimeMillis();
    }

    private static void tickBoundedRecoil(LocalPlayer player, float dt) {
        if (hasLastPlayerXRot) {
            float manualDown = player.getXRot() - lastPlayerXRot;
            if (manualDown > 0.001f && appliedRecoilPitch > 0f) {
                appliedRecoilPitch = Math.max(0f, appliedRecoilPitch - manualDown);
                targetRecoilPitch = Math.max(0f, targetRecoilPitch - manualDown);
            }
        }
        if (appliedRecoilPitch > 1e-4f || targetRecoilPitch > 1e-4f
                || Math.abs(appliedRecoilYaw) > 1e-4f || Math.abs(targetRecoilYaw) > 1e-4f) {
            GunExtConfig cfg = GunExtConfig.of(player.getMainHandItem());
            GunExtConfig.BoundedRecoilSpec br = cfg != null ? cfg.boundedRecoil : null;
            int recoverDelayMs = br != null ? br.recoverDelayMs : 80;
            float attackSpeed = br != null ? br.attackSpeed : 42.0f;
            float recoverSpeed = br != null ? br.recoverSpeed : 14.0f;

            boolean active = (System.currentTimeMillis() - lastBoundedShotMs) <= recoverDelayMs;
            if (!active) {
                float dec = (float) Math.exp(-recoverSpeed * dt);
                targetRecoilPitch *= dec;
                targetRecoilYaw *= dec;
                if (targetRecoilPitch < 0.002f && Math.abs(targetRecoilYaw) < 0.002f) {
                    targetRecoilPitch = 0f;
                    targetRecoilYaw = 0f;
                    recoilShotCount = 0;
                }
            }
            float rate = active ? attackSpeed : recoverSpeed;
            float a = 1.0f - (float) Math.exp(-rate * dt);
            float newP = appliedRecoilPitch + (targetRecoilPitch - appliedRecoilPitch) * a;
            float newY = appliedRecoilYaw + (targetRecoilYaw - appliedRecoilYaw) * a;
            float dP = newP - appliedRecoilPitch;
            float dY = newY - appliedRecoilYaw;
            player.setXRot(Mth.clamp(player.getXRot() - dP, -90f, 90f));
            player.setYRot(player.getYRot() + dY);
            appliedRecoilPitch = newP;
            appliedRecoilYaw = newY;
            if (!active && Math.abs(appliedRecoilPitch) < 0.002f && Math.abs(appliedRecoilYaw) < 0.002f) {
                appliedRecoilPitch = 0f;
                appliedRecoilYaw = 0f;
            }
        }
        lastPlayerXRot = player.getXRot();
        hasLastPlayerXRot = true;
    }

    @SubscribeEvent
    public static void onRenderTick(TickEvent.RenderTickEvent event) {
        if (event.phase != TickEvent.Phase.START) return;
        long now = System.nanoTime();
        float dt = Math.max(0f, Math.min(0.08f, (now - lastRenderNs) / 1e9f));
        lastRenderNs = now;

        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null) return;
        tickBoundedRecoil(player, dt);
        if (spinProgress <= 0.001f) return;

        GunExtConfig cfg = GunExtConfig.of(player.getMainHandItem());
        if (cfg != null && cfg.minigunSpinup != null && !cfg.minigunSpinup.spinBone.isEmpty()) {
            boolean inGame = mc.screen == null && mc.isWindowActive() && !mc.isPaused();
            boolean firingLmb = inGame && ShootKey.SHOOT_KEY.isDown()
                    && spinProgress >= 0.90f && !shouldBlockShoot();
            float degPerSec = firingLmb ? cfg.minigunSpinup.spinDegPerSec : cfg.minigunSpinup.warmSpinDegPerSec;
            if (degPerSec > 0f) {
                float radPerSec = (float) Math.toRadians(degPerSec);
                spinAngleRad = (spinAngleRad + radPerSec * spinProgress * dt) % (float) (Math.PI * 2.0);
            }
        }
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null) {
            resetAllClientState();
            return;
        }
        if (grabThrowBlockTicks > 0) grabThrowBlockTicks--;
        if (throwHoldCooldownTicks > 0) throwHoldCooldownTicks--;

        // Prune despawned client special bullets
        if (!SPECIAL_BULLET_IDS.isEmpty()) {
            Iterator<Integer> bit = SPECIAL_BULLET_IDS.iterator();
            while (bit.hasNext()) {
                int id = bit.next();
                Entity e = mc.level.getEntity(id);
                if (!(e instanceof EntityKineticBullet) || !e.isAlive()) {
                    bit.remove();
                } else if ((Object) e instanceof GunExtBulletAccess access) {
                    GunExtBulletData bd = access.tml$getGunExtBulletData();
                    if (bd != null && bd.mode == GunExtBulletData.Mode.HOMING_MISSILE) {
                        mc.level.addParticle(net.minecraft.core.particles.ParticleTypes.ELECTRIC_SPARK,
                                e.getX(), e.getY(), e.getZ(), 0, 0.01, 0);
                    }
                }
            }
        }

        // Prune dead grab visuals
        if (!ACTIVE_GRABS.isEmpty()) {
            Iterator<Map.Entry<Integer, GrabVisual>> it = ACTIVE_GRABS.entrySet().iterator();
            while (it.hasNext()) {
                GrabVisual gv = it.next().getValue();
                Entity g = mc.level.getEntity(gv.grabberId);
                Entity t = mc.level.getEntity(gv.targetId);
                if (g == null || !g.isAlive() || t == null || !t.isAlive()) {
                    it.remove();
                }
            }
        }

        int slot = player.getInventory().selected;
        ItemStack stack = player.getMainHandItem();
        ResourceLocation curId = (stack.getItem() instanceof IGun g) ? g.getGunId(stack) : null;
        if (slot != lastSlot || !Objects.equals(curId, lastGunId)) {
            resetWeaponControls(player, false);
            lastSlot = slot;
            lastGunId = curId;
            if (curId != null) {
                AttachmentPropertyManager.postChangeEvent(player, stack);
            }
        }

        if (curId == null || !player.isAlive() || player.isSpectator()) {
            prevRmbDown = false;
            prevLmbDown = false;
            return;
        }
        GunExtConfig cfg = GunExtConfig.of(stack);
        if (cfg == null) {
            prevRmbDown = false;
            prevLmbDown = false;
            return;
        }

        boolean inGame = mc.screen == null && mc.isWindowActive() && !mc.isPaused();
        boolean lmbDown = inGame && ShootKey.SHOOT_KEY.isDown();
        boolean rmbDown = inGame && AimKey.AIM_KEY.isDown();

        boolean reloading = false;
        try {
            reloading = IGunOperator.fromLivingEntity(player).getSynReloadState().getStateType().isReloading();
        } catch (Throwable ignored) {}
        if (missileModeActive && reloading) {
            missileModeActive = false;
            clearMissileLock();
            GunExtNetwork.sendAction(GunExtNetwork.Action.MISSILE_MODE_STOP, 0, 0f);
            triggerStateAnim(player, "tml_missile_end");
        }

        if (cfg.homingMissile != null) {
            tickMissileClient(mc, player, curId, cfg.homingMissile, lmbDown, rmbDown);
        }
        if (cfg.minigunSpinup != null) {
            boolean blockSpin = (cfg.homingMissile != null && cfg.homingMissile.toggleMode && missileModeActive) || reloading;
            tickMinigunClient(player, cfg.minigunSpinup, blockSpin ? false : lmbDown, blockSpin ? false : rmbDown);
        }
        if (cfg.gravityGrab != null) {
            tickGrabClient(mc, player, cfg.gravityGrab, lmbDown, rmbDown);
        }
        if (cfg.projectile != null && cfg.projectile.holdToThrow) {
            tickHoldToThrowClient(player, stack, cfg.projectile, inGame, lmbDown, reloading);
        }

        prevRmbDown = rmbDown;
        prevLmbDown = lmbDown;
    }

    private static void tickHoldToThrowClient(LocalPlayer player, ItemStack stack,
                                              GunExtConfig.ProjectileSpec spec,
                                              boolean inGame, boolean lmbDown, boolean reloading) {
        if (lmbDown && !throwHoldActive && throwHoldCooldownTicks == 0 && !reloading && canStartHoldThrow(player, stack)) {
            startHoldThrow(player, spec);
        } else if (throwHoldActive) {
            boolean hasAmmo = (stack.getItem() instanceof IGun g)
                    && (g.getCurrentAmmoCount(stack) > 0 || g.hasBulletInBarrel(stack));
            if (!inGame || reloading || !hasAmmo) {
                throwHoldActive = false;
                triggerStateAnim(player, "tml_throw_cancel");
            } else if (!lmbDown) {
                throwHoldActive = false;
                throwHoldCooldownTicks = 6;
                throwReleaseFiring = true;
                try {
                    IClientPlayerGunOperator.fromLocalPlayer(player).shoot();
                } catch (Throwable ignored) {
                } finally {
                    throwReleaseFiring = false;
                }
            }
        }
    }

    private static void tickMinigunClient(LocalPlayer player, GunExtConfig.MinigunSpinupSpec spec,
                                          boolean lmbDown, boolean rmbDown) {
        boolean wantSpin = (spec.allowLmbSpinup && lmbDown) || (spec.keepWarmOnRmb && rmbDown);
        if (wantSpin && !clientSpinHeld) {
            clientSpinHeld = true;
            GunExtNetwork.sendAction(GunExtNetwork.Action.SPINUP_START, 0, 0f);
            if (spec.soundSpinup != null && spinProgress < 0.5f) {
                SoundPlayManager.playClientSound(player, spec.soundSpinup, 0.9f, 1.0f, 32, false);
            }
            triggerStateAnim(player, "tml_spin_start");
        } else if (!wantSpin && clientSpinHeld) {
            clientSpinHeld = false;
            GunExtNetwork.sendAction(GunExtNetwork.Action.SPINUP_STOP, 0, 0f);
            if (spec.soundSpindown != null && spinProgress > 0.3f) {
                SoundPlayManager.playClientSound(player, spec.soundSpindown, 0.85f, 1.0f, 32, false);
            }
            triggerStateAnim(player, "tml_spin_stop");
        }

        if (wantSpin) {
            spinProgress = Math.min(1.0f, spinProgress + 1.0f / spec.spinupTicks);
            if (spinProgress >= 0.85f && spec.soundWarmLoop != null
                    && (player.tickCount - lastWarmLoopTick) >= spec.warmLoopTicks) {
                lastWarmLoopTick = player.tickCount;
                activeSpinSound = SoundPlayManager.playClientSound(player, spec.soundWarmLoop, 0.65f, 1.0f, 24, false);
            }
        } else {
            spinProgress = Math.max(0.0f, spinProgress - 1.0f / spec.spindownTicks);
        }
    }

    private static void clearMissileLock() {
        TRACKED_MISSILE_TARGETS.clear();
        primaryLockedTargetId = -1;
        lockCompletedMs = 0L;
    }

    private static final class ScanCandidate {
        final LivingEntity entity;
        final double metric;
        final boolean inCircle;
        final boolean inRetention;
        final boolean inView;
        final double dot;

        ScanCandidate(LivingEntity entity, double metric, boolean inCircle, boolean inRetention,
                      boolean inView, double dot) {
            this.entity = entity;
            this.metric = metric;
            this.inCircle = inCircle;
            this.inRetention = inRetention;
            this.inView = inView;
            this.dot = dot;
        }
    }

    private static void updateMissileTargetLock(Minecraft mc, LocalPlayer player,
                                                GunExtConfig.HomingMissileSpec spec) {
        int gw = mc.getWindow().getGuiScaledWidth();
        int gh = mc.getWindow().getGuiScaledHeight();
        float cx = gw * 0.5f;
        float cy = gh * 0.5f;
        float baseR = spec.scanSize * 0.5f;
        Vec3 eyes = player.getEyePosition(1.0f);
        Vec3 look = player.getViewVector(1.0f).normalize();
        float[] xy = new float[2];
        double cosScan = Math.cos(Math.toRadians(spec.lockAngleDeg));
        double cosRetention = Math.cos(Math.toRadians(spec.lockAngleDeg * spec.lockedRetentionMult));

        AABB box = player.getBoundingBox().inflate(spec.lockRange);
        List<ScanCandidate> sortedCircle = new ArrayList<>();
        Map<Integer, ScanCandidate> candidateById = new HashMap<>();

        for (LivingEntity le : player.level().getEntitiesOfClass(LivingEntity.class, box)) {
            if (!isValidMissileCandidate(player, le, spec.lockRange)) continue;
            Vec3 to = le.getBoundingBox().getCenter().subtract(eyes);
            double dist = to.length();
            double dot = dist > 1e-4 ? to.scale(1.0 / dist).dot(look) : 1.0;
            double bodyY = le.getY() + le.getBbHeight() * 0.52;
            boolean inCircle;
            boolean inRetention;
            boolean inView;
            double metric;
            if (GunExtWorldVfxRenderer.projectWorldToGui(le.getX(), bodyY, le.getZ(), gw, gh, xy)) {
                double dPx = Math.hypot(xy[0] - cx, xy[1] - cy);
                inView = xy[0] >= -10f && xy[0] <= gw + 10f
                        && xy[1] >= -10f && xy[1] <= gh + 10f
                        && dot >= spec.losKeepDot;
                inCircle = dPx <= baseR * 1.06;
                inRetention = spec.stickyRedLock ? inView : (dPx <= baseR * spec.lockedRetentionMult);
                metric = dPx;
            } else {
                inView = false;
                inCircle = dot >= cosScan;
                inRetention = spec.stickyRedLock ? false : (dot >= cosRetention);
                metric = (1.0 - dot) * 1000.0 + baseR;
            }
            ScanCandidate sc = new ScanCandidate(le, metric, inCircle, inRetention, inView, dot);
            candidateById.put(le.getId(), sc);
            if (inCircle) {
                sortedCircle.add(sc);
            }
        }
        sortedCircle.sort(Comparator.comparingDouble(c -> c.metric));

        // 1. Update existing tracked entries and expire targets that left the cone/LOS or died
        int preTrackSize = Math.max(1, TRACKED_MISSILE_TARGETS.size());
        Iterator<MissileTrackEntry> it = TRACKED_MISSILE_TARGETS.iterator();
        while (it.hasNext()) {
            MissileTrackEntry entry = it.next();
            ScanCandidate sc = candidateById.get(entry.entityId);
            boolean isReady = entry.hitTicks >= spec.lockTicks;
            if (spec.stickyRedLock) {
                if (isReady) {
                    if (sc != null && sc.inView) {
                        entry.missTicks = 0;
                    } else {
                        Entity raw = player.level().getEntity(entry.entityId);
                        if (!(raw instanceof LivingEntity rle) || !rle.isAlive()
                                || rle.distanceToSqr(player) > (spec.lockRange + 2.0) * (spec.lockRange + 2.0)) {
                            it.remove();
                            continue;
                        }
                        entry.missTicks++;
                        if (entry.missTicks >= spec.redLosGraceTicks) {
                            it.remove();
                        }
                    }
                } else {
                    if (sc != null && sc.inCircle) {
                        entry.missTicks = 0;
                        entry.hitTicks++;
                        if (entry.hitTicks == spec.lockTicks) {
                            entry.lockedMs = System.currentTimeMillis();
                            lockCompletedMs = entry.lockedMs;
                            ResourceLocation finSnd = spec.soundLocked != null ? spec.soundLocked : spec.soundLock;
                            if (finSnd != null) {
                                SoundPlayManager.playClientSound(player, finSnd, 0.90f, 1.28f, 16, false);
                            }
                        }
                    } else {
                        entry.missTicks++;
                        if (entry.missTicks >= spec.unlockGraceTicks) {
                            it.remove();
                        }
                    }
                }
                continue;
            }
            if (sc == null) {
                it.remove();
                continue;
            }
            boolean stillInside = isReady ? sc.inRetention : sc.inCircle;
            if (stillInside) {
                entry.missTicks = 0;
                if (entry.hitTicks < spec.lockTicks) {
                    entry.hitTicks++;
                }
            } else {
                boolean soloRetention = (preTrackSize == 1 && isReady && sc.dot >= 0.80);
                int timeout = soloRetention ? spec.unlockLongTicks : spec.unlockGraceTicks;
                entry.missTicks++;
                if (entry.missTicks >= timeout) {
                    it.remove();
                }
            }
        }

        // 2. Acquire up to spec.maxLockTargets simultaneously inside the scanner circle
        boolean playedAcquire = false;
        for (ScanCandidate sc : sortedCircle) {
            if (TRACKED_MISSILE_TARGETS.size() >= spec.maxLockTargets) break;
            int id = sc.entity.getId();
            boolean already = false;
            for (MissileTrackEntry e : TRACKED_MISSILE_TARGETS) {
                if (e.entityId == id) {
                    already = true;
                    break;
                }
            }
            if (!already) {
                TRACKED_MISSILE_TARGETS.add(new MissileTrackEntry(id, 1));
                if (!playedAcquire && spec.soundLock != null) {
                    playedAcquire = true;
                    SoundPlayManager.playClientSound(player, spec.soundLock, 0.55f, 1.0f, 16, false);
                }
            }
        }

        // 3. Keep or promote 1 primary RED locked target when >= lockTicks
        MissileTrackEntry currentPrimary = null;
        for (MissileTrackEntry e : TRACKED_MISSILE_TARGETS) {
            if (e.entityId == primaryLockedTargetId && e.hitTicks >= spec.lockTicks) {
                currentPrimary = e;
                break;
            }
        }
        if (currentPrimary == null) {
            MissileTrackEntry promoted = null;
            double bestMetric = Double.MAX_VALUE;
            for (MissileTrackEntry e : TRACKED_MISSILE_TARGETS) {
                if (e.hitTicks >= spec.lockTicks) {
                    if (!spec.stickyRedLock) {
                        promoted = e;
                        break;
                    }
                    ScanCandidate sc = candidateById.get(e.entityId);
                    double m = sc != null ? sc.metric : Double.MAX_VALUE * 0.5;
                    if (promoted == null || m < bestMetric) {
                        bestMetric = m;
                        promoted = e;
                    }
                }
            }
            if (promoted != null) {
                primaryLockedTargetId = promoted.entityId;
                if (promoted.lockedMs <= 0L) {
                    promoted.lockedMs = System.currentTimeMillis();
                    lockCompletedMs = promoted.lockedMs;
                    ResourceLocation finSnd = spec.soundLocked != null ? spec.soundLocked : spec.soundLock;
                    if (finSnd != null) {
                        SoundPlayManager.playClientSound(player, finSnd, 0.90f, 1.28f, 16, false);
                    }
                } else {
                    lockCompletedMs = promoted.lockedMs;
                }
            } else {
                primaryLockedTargetId = -1;
            }
        }
    }

    private static void tickMissileClient(Minecraft mc, LocalPlayer player, ResourceLocation gunId,
                                          GunExtConfig.HomingMissileSpec spec,
                                          boolean lmbDown, boolean rmbDown) {
        if (spec.toggleMode) {
            if (rmbDown && !prevRmbDown) {
                if (!missileModeActive) {
                    missileModeActive = true;
                    clearMissileLock();
                    if (clientSpinHeld) {
                        clientSpinHeld = false;
                        spinProgress = 0f;
                        GunExtNetwork.sendAction(GunExtNetwork.Action.SPINUP_STOP, 0, 0f);
                    }
                    GunExtNetwork.sendAction(GunExtNetwork.Action.MISSILE_MODE_START, 0, 0f);
                    if (spec.soundLock != null) {
                        SoundPlayManager.playClientSound(player, spec.soundLock, 0.85f, 1.0f, 16, false);
                    }
                    triggerStateAnim(player, "tml_missile_start");
                } else {
                    missileModeActive = false;
                    clearMissileLock();
                    GunExtNetwork.sendAction(GunExtNetwork.Action.MISSILE_MODE_STOP, 0, 0f);
                    triggerStateAnim(player, "tml_missile_end");
                }
            }
            if (!missileModeActive) return;

            MissileHudSnapshot hud = getMissileHud(gunId, spec);
            if (hud != null && hud.charges <= 0) {
                clearMissileLock();
                if (lmbDown && !prevLmbDown) {
                    GunExtNetwork.sendAction(GunExtNetwork.Action.MISSILE_FIRE, -1, 0f);
                }
                return;
            }

            updateMissileTargetLock(mc, player, spec);

            if (lmbDown && primaryLockedTargetId >= 0
                    && (player.tickCount - lastFireTick) >= spec.fireIntervalTicks) {
                lastFireTick = player.tickCount;
                GunExtNetwork.sendAction(GunExtNetwork.Action.MISSILE_FIRE, primaryLockedTargetId, 0f);
                triggerStateAnim(player, "tml_missile_fire");
                if (spec.stickyRedLock) {
                    int nextId = -1;
                    boolean passedCurrent = false;
                    for (MissileTrackEntry e : TRACKED_MISSILE_TARGETS) {
                        if (e.hitTicks < spec.lockTicks) continue;
                        if (nextId < 0) nextId = e.entityId;
                        if (passedCurrent) {
                            nextId = e.entityId;
                            break;
                        }
                        if (e.entityId == primaryLockedTargetId) {
                            passedCurrent = true;
                        }
                    }
                    if (nextId >= 0) {
                        primaryLockedTargetId = nextId;
                    }
                }
            }
            return;
        }

        if (!rmbDown) {
            if (missileModeActive) {
                missileModeActive = false;
                clearMissileLock();
                GunExtNetwork.sendAction(GunExtNetwork.Action.MISSILE_MODE_STOP, 0, 0f);
                triggerStateAnim(player, "tml_missile_end");
            }
            return;
        }

        if (!missileModeActive) {
            missileModeActive = true;
            clearMissileLock();
            GunExtNetwork.sendAction(GunExtNetwork.Action.MISSILE_MODE_START, 0, 0f);
            triggerStateAnim(player, "tml_missile_start");
        }

        MissileHudSnapshot hud = getMissileHud(gunId, spec);
        if (hud != null && hud.charges <= 0) {
            clearMissileLock();
            return;
        }

        updateMissileTargetLock(mc, player, spec);

        if (primaryLockedTargetId >= 0
                && (player.tickCount - lastFireTick) >= spec.fireIntervalTicks) {
            lastFireTick = player.tickCount;
            GunExtNetwork.sendAction(GunExtNetwork.Action.MISSILE_FIRE, primaryLockedTargetId, 0f);
            triggerStateAnim(player, "tml_missile_fire");
        }
    }

    private static boolean isValidMissileCandidate(LocalPlayer player, LivingEntity le, float range) {
        if (le == player || !le.isAlive() || le instanceof ArmorStand || le instanceof Player) return false;
        Vec3 eyes = player.getEyePosition(1.0f);
        Vec3 center = le.getBoundingBox().getCenter();
        double dist = center.distanceTo(eyes);
        if (dist < 0.5 || dist > range) return false;
        BlockHitResult blockHit = player.level().clip(new ClipContext(
                eyes, center, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        if (blockHit.getType() != HitResult.Type.MISS
                && blockHit.getLocation().distanceToSqr(eyes) < dist * dist - 0.5) {
            return false;
        }
        return true;
    }

    private static void tickGrabClient(Minecraft mc, LocalPlayer player, GunExtConfig.GravityGrabSpec spec,
                                       boolean lmbDown, boolean rmbDown) {
        if (spec.throwOnLmb) {
            if (rmbDown && !prevRmbDown) {
                if (isLocalPlayerGrabbing()) {
                    GunExtNetwork.sendAction(GunExtNetwork.Action.GRAB_STOP, 0, 0f);
                } else {
                    GunExtNetwork.sendAction(GunExtNetwork.Action.GRAB_START, 0, 0f);
                }
            }
            if (lmbDown && !prevLmbDown && isLocalPlayerGrabbing()) {
                grabThrowBlockTicks = 10;
                GunExtNetwork.sendAction(GunExtNetwork.Action.GRAB_THROW, 0, 0f);
            }
            if (spec.passiveAimLock && !isLocalPlayerGrabbing() && (player.tickCount - passiveScanTick) >= 4) {
                passiveScanTick = player.tickCount;
                boolean found = findPassiveLockTarget(player, spec);
                if (found && !passiveAimLocked) {
                    passiveAimLocked = true;
                    triggerStateAnim(player, "tml_grab_lock_on");
                    if (spec.soundLock != null) {
                        SoundPlayManager.playClientSound(player, spec.soundLock, 0.65f, 1.0f, 16, false);
                    }
                } else if (!found && passiveAimLocked) {
                    passiveAimLocked = false;
                    triggerStateAnim(player, "tml_grab_lock_off");
                    if (spec.soundRelease != null) {
                        SoundPlayManager.playClientSound(player, spec.soundRelease, 0.55f, 1.0f, 16, false);
                    }
                }
            }
        } else {
            if (rmbDown && !clientGrabRequested) {
                clientGrabRequested = true;
                GunExtNetwork.sendAction(GunExtNetwork.Action.GRAB_START, 0, 0f);
            } else if (!rmbDown && clientGrabRequested) {
                clientGrabRequested = false;
                GunExtNetwork.sendAction(GunExtNetwork.Action.GRAB_STOP, 0, 0f);
            }
        }
        if (isLocalPlayerGrabbing() && spec.soundHoldLoop != null && (player.tickCount - grabLoopTick) >= 12L) {
            grabLoopTick = player.tickCount;
            SoundPlayManager.playClientSound(player, spec.soundHoldLoop, 0.55f, 1.0f, 16, false);
        }
    }

    private static boolean findPassiveLockTarget(LocalPlayer player, GunExtConfig.GravityGrabSpec spec) {
        Vec3 eyes = player.getEyePosition(1.0f);
        Vec3 look = player.getViewVector(1.0f).normalize();
        Vec3 end = eyes.add(look.scale(spec.range));
        BlockHitResult blockHit = player.level().clip(new ClipContext(
                eyes, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        if (blockHit.getType() != HitResult.Type.MISS) {
            end = blockHit.getLocation();
        }
        AABB box = player.getBoundingBox().expandTowards(look.scale(spec.range)).inflate(0.6);
        EntityHitResult entityHit = ProjectileUtil.getEntityHitResult(
                player.level(), player, eyes, end, box,
                e -> e instanceof LivingEntity && !e.isSpectator() && e.isPickable());
        if (entityHit == null || !(entityHit.getEntity() instanceof LivingEntity target)) {
            return false;
        }
        boolean tooStrong = spec.excludeBoss && (!target.canChangeDimensions() || target.getMaxHealth() > spec.maxHealth);
        return target.isAlive()
                && !(target instanceof Player)
                && !(target instanceof ArmorStand)
                && !tooStrong
                && target.getBbWidth() <= spec.maxWidth
                && target.getBbHeight() <= spec.maxHeight;
    }

    private static void resetWeaponControls(@Nullable LocalPlayer player, boolean fromModeSwitch) {
        if (clientSpinHeld) {
            clientSpinHeld = false;
            GunExtNetwork.sendAction(GunExtNetwork.Action.SPINUP_STOP, 0, 0f);
        }
        spinProgress = 0f;
        spinAngleRad = 0f;
        recoilShotCount = 0;
        recoilYawDir = 1;
        targetRecoilPitch = 0f;
        targetRecoilYaw = 0f;
        appliedRecoilPitch = 0f;
        appliedRecoilYaw = 0f;
        lastBoundedShotMs = 0L;
        hasLastPlayerXRot = false;
        if (missileModeActive) {
            missileModeActive = false;
            GunExtNetwork.sendAction(GunExtNetwork.Action.MISSILE_MODE_STOP, 0, 0f);
        }
        clearMissileLock();
        prevRmbDown = false;
        prevLmbDown = false;
        passiveAimLocked = false;
        passiveScanTick = 0;
        grabThrowBlockTicks = 0;
        if (throwHoldActive && player != null && !fromModeSwitch) {
            triggerStateAnim(player, "tml_throw_cancel");
        }
        throwHoldActive = false;
        throwReleaseFiring = false;
        throwHoldCooldownTicks = 0;
        if (clientGrabRequested || (player != null && ACTIVE_GRABS.containsKey(player.getId()))) {
            clientGrabRequested = false;
            if (!fromModeSwitch) {
                GunExtNetwork.sendAction(GunExtNetwork.Action.GRAB_STOP, 0, 0f);
            }
            if (player != null) ACTIVE_GRABS.remove(player.getId());
        }
    }

    private static void resetAllClientState() {
        lastSlot = -1;
        lastGunId = null;
        clientSpinHeld = false;
        spinProgress = 0f;
        spinAngleRad = 0f;
        recoilShotCount = 0;
        recoilYawDir = 1;
        targetRecoilPitch = 0f;
        targetRecoilYaw = 0f;
        appliedRecoilPitch = 0f;
        appliedRecoilYaw = 0f;
        lastBoundedShotMs = 0L;
        hasLastPlayerXRot = false;
        missileModeActive = false;
        clearMissileLock();
        prevRmbDown = false;
        prevLmbDown = false;
        passiveAimLocked = false;
        passiveScanTick = 0;
        grabThrowBlockTicks = 0;
        throwHoldActive = false;
        throwReleaseFiring = false;
        throwHoldCooldownTicks = 0;
        clientGrabRequested = false;
        ACTIVE_GRABS.clear();
        MISSILE_HUD.clear();
        WEAKPOINT_COMBO_HUD.clear();
        SPECIAL_BULLET_IDS.clear();
    }

    @SubscribeEvent
    public static void onKeyInput(InputEvent.Key event) {
        if (event.getAction() != GLFW.GLFW_PRESS) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen != null || mc.player == null || !mc.isWindowActive() || mc.isPaused()) return;
        if (GunExtPvePvpKey.matchesKeyboardKey(event.getKey(), event.getScanCode())) {
            tryRequestPvePvpSwitch(mc.player);
        }
    }

    @SubscribeEvent
    public static void onMouseInput(InputEvent.MouseButton.Post event) {
        if (event.getAction() != GLFW.GLFW_PRESS) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen != null || mc.player == null || !mc.isWindowActive() || mc.isPaused()) return;
        if (GunExtPvePvpKey.matchesMouseButton(event.getButton())) {
            tryRequestPvePvpSwitch(mc.player);
        }
    }

    public static boolean tryRequestPvePvpSwitch(@Nullable LocalPlayer player) {
        if (player == null || !player.isAlive() || player.isSpectator()) return false;
        ItemStack stack = player.getMainHandItem();
        if (stack.isEmpty() || !(stack.getItem() instanceof IGun)) return false;
        GunExtConfig cfg = GunExtConfig.of(stack);
        if (cfg == null || cfg.pvePvpSwitch == null || cfg.pvePvpSwitch.nextId == null) return false;
        long now = System.currentTimeMillis();
        if (now - lastPvePvpPressMs < 180L) return true;
        lastPvePvpPressMs = now;
        GunExtNetwork.sendAction(GunExtNetwork.Action.PVE_PVP_SWITCH, 0, 0f);
        return true;
    }

    @SubscribeEvent
    public static void onClientLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        resetAllClientState();
    }
}
