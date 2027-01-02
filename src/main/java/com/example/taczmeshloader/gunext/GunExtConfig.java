package com.example.taczmeshloader.gunext;

import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.resource.index.CommonGunIndex;
import com.tacz.guns.resource.pojo.data.gun.GunData;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

import javax.annotation.Nullable;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Pure JSON data-driven combat/mode extensions parsed lazily from {@code GunData.getScriptParam()}.
 * Contains zero hardcoded weapon IDs, pack IDs, bone names, or client-only class references.
 */
public final class GunExtConfig {

    public static final class ModeSwitchSpec {
        @Nullable public final ResourceLocation nextId;
        public final boolean hiddenInCreative;
        public final int cooldownTicks;
        public final String hintKey;
        public final boolean saveModeAmmo;
        @Nullable public final ResourceLocation sound;
        public final String ammoPoolKey;

        public ModeSwitchSpec(@Nullable ResourceLocation nextId, boolean hiddenInCreative, int cooldownTicks,
                              String hintKey, boolean saveModeAmmo, @Nullable ResourceLocation sound) {
            this(nextId, hiddenInCreative, cooldownTicks, hintKey, saveModeAmmo, sound, "");
        }

        public ModeSwitchSpec(@Nullable ResourceLocation nextId, boolean hiddenInCreative, int cooldownTicks,
                              String hintKey, boolean saveModeAmmo, @Nullable ResourceLocation sound,
                              String ammoPoolKey) {
            this.nextId = nextId;
            this.hiddenInCreative = hiddenInCreative;
            this.cooldownTicks = Math.max(4, Math.min(200, cooldownTicks));
            this.hintKey = hintKey == null ? "" : hintKey;
            this.saveModeAmmo = saveModeAmmo;
            this.sound = sound;
            this.ammoPoolKey = ammoPoolKey == null ? "" : ammoPoolKey;
        }
    }

    public static final class MinigunSpinupSpec {
        public final int spinupTicks;
        public final int spindownTicks;
        public final boolean keepWarmOnRmb;
        public final boolean disableAds;
        public final boolean allowLmbSpinup;
        public final String spinBone;
        public final String spinAxis;
        @Nullable public final float[] spinAxisVec;
        public final float spinDegPerSec;
        public final float warmSpinDegPerSec;
        public final boolean showHudBar;
        public final int warmLoopTicks;
        @Nullable public final ResourceLocation soundSpinup;
        @Nullable public final ResourceLocation soundWarmLoop;
        @Nullable public final ResourceLocation soundSpindown;

        public MinigunSpinupSpec(int spinupTicks, int spindownTicks, boolean keepWarmOnRmb, boolean disableAds,
                                 boolean allowLmbSpinup, String spinBone, String spinAxis,
                                 @Nullable float[] spinAxisVec, float spinDegPerSec,
                                 float warmSpinDegPerSec, boolean showHudBar,
                                 int warmLoopTicks,
                                 @Nullable ResourceLocation soundSpinup,
                                 @Nullable ResourceLocation soundWarmLoop,
                                 @Nullable ResourceLocation soundSpindown) {
            this.spinupTicks = Math.max(1, Math.min(100, spinupTicks));
            this.spindownTicks = Math.max(1, Math.min(120, spindownTicks));
            this.keepWarmOnRmb = keepWarmOnRmb;
            this.disableAds = disableAds;
            this.allowLmbSpinup = allowLmbSpinup;
            this.spinBone = spinBone == null ? "" : spinBone;
            String ax = spinAxis == null ? "z" : spinAxis.toLowerCase(Locale.ROOT).trim();
            this.spinAxis = ("x".equals(ax) || "y".equals(ax)) ? ax : "z";
            this.spinAxisVec = spinAxisVec;
            this.spinDegPerSec = Math.max(0f, Math.min(10800f, spinDegPerSec));
            this.warmSpinDegPerSec = Math.max(0f, Math.min(10800f, warmSpinDegPerSec));
            this.showHudBar = showHudBar;
            this.warmLoopTicks = Math.max(4, Math.min(200, warmLoopTicks));
            this.soundSpinup = soundSpinup;
            this.soundWarmLoop = soundWarmLoop;
            this.soundSpindown = soundSpindown;
        }
    }

    public static final class BoundedRecoilSpec {
        public final float pitchFirst;
        public final float pitchStep;
        public final float pitchMax;
        public final float pitchJitter;
        public final float yawStep;
        public final float yawMax;
        public final int directionChangeShots;
        public final float crouchScale;
        public final int recoverDelayMs;
        public final float attackSpeed;
        public final float recoverSpeed;
        public final float hipScale;
        public final float adsScale;

        public BoundedRecoilSpec(float pitchFirst, float pitchStep, float pitchMax, float pitchJitter,
                                 float yawStep, float yawMax, int directionChangeShots, float crouchScale,
                                 int recoverDelayMs, float attackSpeed, float recoverSpeed) {
            this(pitchFirst, pitchStep, pitchMax, pitchJitter, yawStep, yawMax,
                    directionChangeShots, crouchScale, recoverDelayMs, attackSpeed, recoverSpeed, 1.0f, 1.0f);
        }

        public BoundedRecoilSpec(float pitchFirst, float pitchStep, float pitchMax, float pitchJitter,
                                 float yawStep, float yawMax, int directionChangeShots, float crouchScale,
                                 int recoverDelayMs, float attackSpeed, float recoverSpeed,
                                 float hipScale, float adsScale) {
            this.pitchFirst = Math.max(0f, Math.min(10f, pitchFirst));
            this.pitchStep = Math.max(0f, Math.min(5f, pitchStep));
            this.pitchMax = Math.max(0f, Math.min(30f, pitchMax));
            this.pitchJitter = Math.max(0f, Math.min(3f, pitchJitter));
            this.yawStep = Math.max(0f, Math.min(5f, yawStep));
            this.yawMax = Math.max(0f, Math.min(15f, yawMax));
            this.directionChangeShots = Math.max(1, Math.min(64, directionChangeShots));
            this.crouchScale = Math.max(0.1f, Math.min(2.0f, crouchScale));
            this.recoverDelayMs = Math.max(20, Math.min(500, recoverDelayMs));
            this.attackSpeed = Math.max(4f, Math.min(120f, attackSpeed));
            this.recoverSpeed = Math.max(2f, Math.min(60f, recoverSpeed));
            this.hipScale = Math.max(0f, Math.min(5.0f, hipScale));
            this.adsScale = Math.max(0f, Math.min(5.0f, adsScale));
        }
    }

    public static final class ChainLightningSpec {
        public final int cooldownTicks;
        public final int maxChains;
        public final float chainRadius;
        public final float damageRatio;
        public final float decay;
        public final boolean nonPlayerOnly;
        public final float[] beamColor;
        public final float beamWidth;
        public final int beamDurationTicks;
        public final boolean directBeam;
        @Nullable public final ResourceLocation sound;

        public ChainLightningSpec(int cooldownTicks, int maxChains, float chainRadius, float damageRatio,
                                  float decay, boolean nonPlayerOnly, float[] beamColor,
                                  float beamWidth, int beamDurationTicks, boolean directBeam,
                                  @Nullable ResourceLocation sound) {
            this.cooldownTicks = Math.max(0, Math.min(200, cooldownTicks));
            this.maxChains = Math.max(1, Math.min(12, maxChains));
            this.chainRadius = Math.max(1.0f, Math.min(16.0f, chainRadius));
            this.damageRatio = Math.max(0.05f, Math.min(2.0f, damageRatio));
            this.decay = Math.max(0.1f, Math.min(1.0f, decay));
            this.nonPlayerOnly = nonPlayerOnly;
            this.beamColor = beamColor;
            this.beamWidth = Math.max(0.03f, Math.min(0.6f, beamWidth));
            this.beamDurationTicks = Math.max(2, Math.min(30, beamDurationTicks));
            this.directBeam = directBeam;
            this.sound = sound;
        }
    }

    public static final class HomingMissileSpec {
        public final int maxMissiles;
        public final int rechargeTicks;
        public final float lockRange;
        public final float lockAngleDeg;
        public final int lockTicks;
        public final int fireIntervalTicks;
        public final float speed;
        public final float turnRateDeg;
        public final float damage;
        public final float explosionRadius;
        public final boolean breakBlocks;
        public final boolean disableAds;
        public final boolean toggleMode;
        public final int hudColor;
        public final int lockedColor;
        public final int scanSize;
        public final float sweepDegPerSec;
        public final int unlockGraceTicks;
        public final int unlockLongTicks;
        public final int maxLockTargets;
        public final float lockedRetentionMult;
        public final boolean stickyRedLock;
        public final float losKeepDot;
        public final int redLosGraceTicks;
        @Nullable public final ResourceLocation scanBaseTexture;
        @Nullable public final ResourceLocation scanSweepTexture;
        @Nullable public final ResourceLocation targetLockingTexture;
        @Nullable public final ResourceLocation targetLockedTexture;
        public final String hintEmptyKey;
        @Nullable public final ResourceLocation soundLock;
        @Nullable public final ResourceLocation soundLocked;
        @Nullable public final ResourceLocation soundFire;
        @Nullable public final ResourceLocation soundExplode;

        public HomingMissileSpec(int maxMissiles, int rechargeTicks, float lockRange, float lockAngleDeg,
                                 int lockTicks, int fireIntervalTicks, float speed, float turnRateDeg,
                                 float damage, float explosionRadius, boolean breakBlocks, boolean disableAds,
                                 boolean toggleMode, int hudColor, int lockedColor, int scanSize,
                                 float sweepDegPerSec, int unlockGraceTicks, int unlockLongTicks,
                                 int maxLockTargets, float lockedRetentionMult,
                                 boolean stickyRedLock, float losKeepDot, int redLosGraceTicks,
                                 @Nullable ResourceLocation scanBaseTexture,
                                 @Nullable ResourceLocation scanSweepTexture,
                                 @Nullable ResourceLocation targetLockingTexture,
                                 @Nullable ResourceLocation targetLockedTexture,
                                 String hintEmptyKey,
                                 @Nullable ResourceLocation soundLock,
                                 @Nullable ResourceLocation soundLocked,
                                 @Nullable ResourceLocation soundFire,
                                 @Nullable ResourceLocation soundExplode) {
            this.maxMissiles = Math.max(1, Math.min(12, maxMissiles));
            this.rechargeTicks = Math.max(20, Math.min(1200, rechargeTicks));
            this.lockRange = Math.max(6.0f, Math.min(64.0f, lockRange));
            this.lockAngleDeg = Math.max(2.0f, Math.min(35.0f, lockAngleDeg));
            this.lockTicks = Math.max(2, Math.min(60, lockTicks));
            this.fireIntervalTicks = Math.max(4, Math.min(60, fireIntervalTicks));
            this.speed = Math.max(0.4f, Math.min(4.0f, speed));
            this.turnRateDeg = Math.max(2.0f, Math.min(45.0f, turnRateDeg));
            this.damage = Math.max(1.0f, Math.min(200.0f, damage));
            this.explosionRadius = Math.max(0.8f, Math.min(8.0f, explosionRadius));
            this.breakBlocks = breakBlocks;
            this.disableAds = disableAds;
            this.toggleMode = toggleMode;
            this.hudColor = hudColor;
            this.lockedColor = lockedColor;
            this.scanSize = Math.max(32, Math.min(256, scanSize));
            this.sweepDegPerSec = Math.max(-1440f, Math.min(1440f, sweepDegPerSec));
            this.unlockGraceTicks = Math.max(1, Math.min(100, unlockGraceTicks));
            this.unlockLongTicks = Math.max(this.unlockGraceTicks, Math.min(200, unlockLongTicks));
            this.maxLockTargets = Math.max(1, Math.min(10, maxLockTargets));
            this.lockedRetentionMult = Math.max(1.0f, Math.min(3.0f, lockedRetentionMult));
            this.stickyRedLock = stickyRedLock;
            this.losKeepDot = Math.max(-0.2f, Math.min(0.95f, losKeepDot));
            this.redLosGraceTicks = Math.max(1, Math.min(60, redLosGraceTicks));
            this.scanBaseTexture = scanBaseTexture;
            this.scanSweepTexture = scanSweepTexture;
            this.targetLockingTexture = targetLockingTexture;
            this.targetLockedTexture = targetLockedTexture;
            this.hintEmptyKey = hintEmptyKey == null ? "" : hintEmptyKey;
            this.soundLock = soundLock;
            this.soundLocked = soundLocked;
            this.soundFire = soundFire;
            this.soundExplode = soundExplode;
        }
    }

    public static final class GravityGrabSpec {
        public final float range;
        public final float maxWidth;
        public final float maxHeight;
        public final float maxHealth;
        public final boolean excludeBoss;
        public final float holdDistance;
        public final float pullSpeed;
        public final float maxBreakDistance;
        public final int losGraceTicks;
        public final int cooldownTicks;
        public final boolean disableAds;
        public final boolean throwOnLmb;
        public final boolean passiveAimLock;
        public final int pullTicks;
        public final int maxHoldTicks;
        public final float throwSpeed;
        public final float throwLineDamage;
        public final float throwLineRange;
        public final float throwImpactDamage;
        public final float throwAoeRadius;
        public final String tooLargeHintKey;
        public final String noTargetHintKey;
        public final boolean showHudBar;
        public final int hudColor;
        public final float[] beamColor;
        @Nullable public final ResourceLocation soundLock;
        @Nullable public final ResourceLocation soundPull;
        @Nullable public final ResourceLocation soundCatch;
        @Nullable public final ResourceLocation soundHoldLoop;
        @Nullable public final ResourceLocation soundThrow;
        @Nullable public final ResourceLocation soundRelease;
        @Nullable public final ResourceLocation soundExplode;

        public GravityGrabSpec(float range, float maxWidth, float maxHeight, float maxHealth, boolean excludeBoss,
                               float holdDistance, float pullSpeed, float maxBreakDistance, int losGraceTicks,
                               int cooldownTicks, boolean disableAds,
                               boolean throwOnLmb, boolean passiveAimLock, int pullTicks, int maxHoldTicks,
                               float throwSpeed, float throwLineDamage, float throwLineRange,
                               float throwImpactDamage, float throwAoeRadius,
                               String tooLargeHintKey, String noTargetHintKey,
                               float[] beamColor, @Nullable ResourceLocation soundLock,
                               @Nullable ResourceLocation soundPull, @Nullable ResourceLocation soundCatch,
                               @Nullable ResourceLocation soundHoldLoop, @Nullable ResourceLocation soundThrow,
                               @Nullable ResourceLocation soundRelease, @Nullable ResourceLocation soundExplode) {
            this(range, maxWidth, maxHeight, maxHealth, excludeBoss,
                    holdDistance, pullSpeed, maxBreakDistance, losGraceTicks,
                    cooldownTicks, disableAds,
                    throwOnLmb, passiveAimLock, pullTicks, maxHoldTicks,
                    throwSpeed, throwLineDamage, throwLineRange,
                    throwImpactDamage, throwAoeRadius,
                    tooLargeHintKey, noTargetHintKey,
                    true, 0x38E2FF,
                    beamColor, soundLock,
                    soundPull, soundCatch,
                    soundHoldLoop, soundThrow,
                    soundRelease, soundExplode);
        }

        public GravityGrabSpec(float range, float maxWidth, float maxHeight, float maxHealth, boolean excludeBoss,
                               float holdDistance, float pullSpeed, float maxBreakDistance, int losGraceTicks,
                               int cooldownTicks, boolean disableAds,
                               boolean throwOnLmb, boolean passiveAimLock, int pullTicks, int maxHoldTicks,
                               float throwSpeed, float throwLineDamage, float throwLineRange,
                               float throwImpactDamage, float throwAoeRadius,
                               String tooLargeHintKey, String noTargetHintKey,
                               boolean showHudBar, int hudColor,
                               float[] beamColor, @Nullable ResourceLocation soundLock,
                               @Nullable ResourceLocation soundPull, @Nullable ResourceLocation soundCatch,
                               @Nullable ResourceLocation soundHoldLoop, @Nullable ResourceLocation soundThrow,
                               @Nullable ResourceLocation soundRelease, @Nullable ResourceLocation soundExplode) {
            this.range = Math.max(2.0f, Math.min(24.0f, range));
            this.maxWidth = Math.max(0.4f, Math.min(6.0f, maxWidth));
            this.maxHeight = Math.max(0.5f, Math.min(8.0f, maxHeight));
            this.maxHealth = Math.max(10.0f, Math.min(2000.0f, maxHealth));
            this.excludeBoss = excludeBoss;
            this.holdDistance = Math.max(1.5f, Math.min(8.0f, holdDistance));
            this.pullSpeed = Math.max(0.10f, Math.min(1.0f, pullSpeed));
            this.maxBreakDistance = Math.max(this.range, Math.min(32.0f, maxBreakDistance));
            this.losGraceTicks = Math.max(0, Math.min(60, losGraceTicks));
            this.cooldownTicks = Math.max(2, Math.min(100, cooldownTicks));
            this.disableAds = disableAds;
            this.throwOnLmb = throwOnLmb;
            this.passiveAimLock = passiveAimLock;
            this.pullTicks = Math.max(4, Math.min(40, pullTicks));
            this.maxHoldTicks = Math.max(20, Math.min(400, maxHoldTicks));
            this.throwSpeed = Math.max(0.6f, Math.min(4.5f, throwSpeed));
            this.throwLineDamage = Math.max(0.0f, Math.min(200.0f, throwLineDamage));
            this.throwLineRange = Math.max(4.0f, Math.min(48.0f, throwLineRange));
            this.throwImpactDamage = Math.max(0.0f, Math.min(200.0f, throwImpactDamage));
            this.throwAoeRadius = Math.max(0.8f, Math.min(8.0f, throwAoeRadius));
            this.tooLargeHintKey = tooLargeHintKey == null ? "" : tooLargeHintKey;
            this.noTargetHintKey = noTargetHintKey == null ? "" : noTargetHintKey;
            this.showHudBar = showHudBar;
            this.hudColor = hudColor;
            this.beamColor = beamColor;
            this.soundLock = soundLock;
            this.soundPull = soundPull;
            this.soundCatch = soundCatch;
            this.soundHoldLoop = soundHoldLoop;
            this.soundThrow = soundThrow;
            this.soundRelease = soundRelease;
            this.soundExplode = soundExplode;
        }
    }

    public static final class AutoRechargeSpec {
        public final int maxCharges;
        public final int rechargeTicks;
        public final boolean disableManualReload;
        public final boolean disableAutoReload;
        public final boolean rechargeInInventory;
        public final int hudColor;
        @Nullable public final ResourceLocation soundReady;

        public AutoRechargeSpec(int maxCharges, int rechargeTicks, boolean disableManualReload,
                                boolean rechargeInInventory, int hudColor, @Nullable ResourceLocation soundReady) {
            this(maxCharges, rechargeTicks, disableManualReload, true, rechargeInInventory, hudColor, soundReady);
        }

        public AutoRechargeSpec(int maxCharges, int rechargeTicks, boolean disableManualReload,
                                boolean disableAutoReload, boolean rechargeInInventory,
                                int hudColor, @Nullable ResourceLocation soundReady) {
            this.maxCharges = Math.max(1, Math.min(64, maxCharges));
            this.rechargeTicks = Math.max(10, Math.min(2400, rechargeTicks));
            this.disableManualReload = disableManualReload;
            this.disableAutoReload = disableAutoReload;
            this.rechargeInInventory = rechargeInInventory;
            this.hudColor = hudColor;
            this.soundReady = soundReady;
        }
    }

    public static final class ProjectileSpec {
        public final GunExtBulletData.Mode mode;
        public final float gravityScale;
        public final float bounceWallRate;
        public final float bounceGroundRate;
        public final int maxBounces;
        public final int fuseTicks;
        public final boolean explodeOnImpact;
        public final float explosionDamage;
        public final float explosionRadius;
        public final boolean breakBlocks;
        public final float explosionKnockback;
        public final int rgbColor;
        public final float orbScale;
        public final boolean selfDamage;
        @Nullable public final ResourceLocation soundBounce;
        @Nullable public final ResourceLocation soundExplode;
        public final boolean holdToThrow;
        @Nullable public final ResourceLocation soundHoldStart;
        public final int postBounceFuseTicks;
        public final boolean homingOnBounce;
        public final float homingRange;
        public final float homingTurnDeg;

        public ProjectileSpec(GunExtBulletData.Mode mode, float gravityScale, float bounceWallRate,
                              float bounceGroundRate, int maxBounces, int fuseTicks, boolean explodeOnImpact,
                              float explosionDamage, float explosionRadius, boolean breakBlocks,
                              float explosionKnockback, int rgbColor, float orbScale, boolean selfDamage,
                              @Nullable ResourceLocation soundBounce, @Nullable ResourceLocation soundExplode) {
            this(mode, gravityScale, bounceWallRate, bounceGroundRate, maxBounces, fuseTicks, explodeOnImpact,
                    explosionDamage, explosionRadius, breakBlocks, explosionKnockback, rgbColor, orbScale, selfDamage,
                    soundBounce, soundExplode, false, null, 0, false, 0.0f, 22.0f);
        }

        public ProjectileSpec(GunExtBulletData.Mode mode, float gravityScale, float bounceWallRate,
                              float bounceGroundRate, int maxBounces, int fuseTicks, boolean explodeOnImpact,
                              float explosionDamage, float explosionRadius, boolean breakBlocks,
                              float explosionKnockback, int rgbColor, float orbScale, boolean selfDamage,
                              @Nullable ResourceLocation soundBounce, @Nullable ResourceLocation soundExplode,
                              boolean holdToThrow, @Nullable ResourceLocation soundHoldStart) {
            this(mode, gravityScale, bounceWallRate, bounceGroundRate, maxBounces, fuseTicks, explodeOnImpact,
                    explosionDamage, explosionRadius, breakBlocks, explosionKnockback, rgbColor, orbScale, selfDamage,
                    soundBounce, soundExplode, holdToThrow, soundHoldStart, 0, false, 0.0f, 22.0f);
        }

        public ProjectileSpec(GunExtBulletData.Mode mode, float gravityScale, float bounceWallRate,
                              float bounceGroundRate, int maxBounces, int fuseTicks, boolean explodeOnImpact,
                              float explosionDamage, float explosionRadius, boolean breakBlocks,
                              float explosionKnockback, int rgbColor, float orbScale, boolean selfDamage,
                              @Nullable ResourceLocation soundBounce, @Nullable ResourceLocation soundExplode,
                              boolean holdToThrow, @Nullable ResourceLocation soundHoldStart,
                              int postBounceFuseTicks) {
            this(mode, gravityScale, bounceWallRate, bounceGroundRate, maxBounces, fuseTicks, explodeOnImpact,
                    explosionDamage, explosionRadius, breakBlocks, explosionKnockback, rgbColor, orbScale, selfDamage,
                    soundBounce, soundExplode, holdToThrow, soundHoldStart, postBounceFuseTicks, false, 0.0f, 22.0f);
        }

        public ProjectileSpec(GunExtBulletData.Mode mode, float gravityScale, float bounceWallRate,
                              float bounceGroundRate, int maxBounces, int fuseTicks, boolean explodeOnImpact,
                              float explosionDamage, float explosionRadius, boolean breakBlocks,
                              float explosionKnockback, int rgbColor, float orbScale, boolean selfDamage,
                              @Nullable ResourceLocation soundBounce, @Nullable ResourceLocation soundExplode,
                              boolean holdToThrow, @Nullable ResourceLocation soundHoldStart,
                              int postBounceFuseTicks, boolean homingOnBounce,
                              float homingRange, float homingTurnDeg) {
            this.mode = mode;
            this.gravityScale = Math.max(0.0f, Math.min(4.0f, gravityScale));
            this.bounceWallRate = Math.max(0.0f, Math.min(1.0f, bounceWallRate));
            this.bounceGroundRate = Math.max(0.0f, Math.min(1.0f, bounceGroundRate));
            this.maxBounces = Math.max(0, Math.min(16, maxBounces));
            this.fuseTicks = Math.max(4, Math.min(200, fuseTicks));
            this.explodeOnImpact = explodeOnImpact;
            this.explosionDamage = Math.max(0.0f, Math.min(200.0f, explosionDamage));
            this.explosionRadius = Math.max(0.0f, Math.min(10.0f, explosionRadius));
            this.breakBlocks = breakBlocks;
            this.explosionKnockback = Math.max(0.0f, Math.min(3.0f, explosionKnockback));
            this.rgbColor = rgbColor;
            this.orbScale = Math.max(0.1f, Math.min(2.0f, orbScale));
            this.selfDamage = selfDamage;
            this.soundBounce = soundBounce;
            this.soundExplode = soundExplode;
            this.holdToThrow = holdToThrow;
            this.soundHoldStart = soundHoldStart;
            this.postBounceFuseTicks = Math.max(0, Math.min(200, postBounceFuseTicks));
            this.homingOnBounce = homingOnBounce;
            this.homingRange = Math.max(0.0f, Math.min(64.0f, homingRange));
            this.homingTurnDeg = Math.max(0.0f, Math.min(180.0f, homingTurnDeg));
        }
    }

    public static final class KillEvolutionSpec {
        public final String nbtKey;
        public final String stageNbtKey;
        public final int[] thresholds;
        public final boolean resetOnDeath;
        public final boolean syncModeSwitch;
        public final int bossKillWeight;
        public final boolean playersOnly;
        public final ResourceLocation[] stageSounds;
        public final String[] stageHintKeys;
        public final int decayTicks;

        public KillEvolutionSpec(String nbtKey, String stageNbtKey, int[] thresholds,
                                 boolean resetOnDeath, boolean syncModeSwitch,
                                 int bossKillWeight, boolean playersOnly,
                                 ResourceLocation[] stageSounds, String[] stageHintKeys,
                                 int decayTicks) {
            this.nbtKey = (nbtKey == null || nbtKey.isEmpty()) ? "TmlKillEvoCount" : nbtKey;
            this.stageNbtKey = (stageNbtKey == null || stageNbtKey.isEmpty()) ? "TmlKillEvoStage" : stageNbtKey;
            this.thresholds = (thresholds == null || thresholds.length == 0) ? new int[]{0, 3, 6, 9} : thresholds;
            this.resetOnDeath = resetOnDeath;
            this.syncModeSwitch = syncModeSwitch;
            this.bossKillWeight = Math.max(1, Math.min(100, bossKillWeight));
            this.playersOnly = playersOnly;
            this.stageSounds = stageSounds == null ? new ResourceLocation[0] : stageSounds;
            this.stageHintKeys = stageHintKeys == null ? new String[0] : stageHintKeys;
            this.decayTicks = Math.max(0, Math.min(72000, decayTicks));
        }

        public int resolveStage(int kills) {
            int stage = 0;
            for (int i = 0; i < thresholds.length; i++) {
                if (kills >= thresholds[i]) stage = i;
                else break;
            }
            return stage;
        }
    }

    public static final class WeakpointComboSpec {
        public final boolean requireAds;
        public final float adsThreshold;
        public final boolean requireHeadshot;
        public final boolean nonPlayerOnly;
        public final boolean bossOnlyCombo;
        public final boolean showWeakpointHighlight;
        public final boolean bossOnlyHighlight;
        public final float highlightMinHealth;
        public final float highlightRange;
        public final float highlightFovDeg;
        public final int highlightColor;
        public final int maxCombo;
        public final String skinNbtKey;
        public final Map<String, Integer> skinMaxCombo;
        public final int comboDurationTicks;
        public final boolean resetOnBodyHit;
        public final boolean resetOnMiss;
        public final boolean resetOnHipfire;
        @Nullable public final float[] headshotTotalMultipliers;
        @Nullable public final float[] comboBonusMultipliers;
        public final float baseMultiplier;
        public final float stepIncrement;
        public final boolean showHud;
        public final int hudColor;
        public final int hudMaxColor;

        public WeakpointComboSpec(boolean requireAds, float adsThreshold, boolean requireHeadshot,
                                  boolean nonPlayerOnly, boolean bossOnlyCombo,
                                  boolean showWeakpointHighlight, boolean bossOnlyHighlight,
                                  float highlightMinHealth, float highlightRange, float highlightFovDeg,
                                  int highlightColor, int maxCombo, String skinNbtKey,
                                  @Nullable Map<String, Integer> skinMaxCombo,
                                  int comboDurationTicks, boolean resetOnBodyHit,
                                  boolean resetOnMiss, boolean resetOnHipfire,
                                  @Nullable float[] headshotTotalMultipliers,
                                  @Nullable float[] comboBonusMultipliers,
                                  float baseMultiplier, float stepIncrement,
                                  boolean showHud, int hudColor, int hudMaxColor) {
            this.requireAds = requireAds;
            this.adsThreshold = Math.max(0.05f, Math.min(0.99f, adsThreshold));
            this.requireHeadshot = requireHeadshot;
            this.nonPlayerOnly = nonPlayerOnly;
            this.bossOnlyCombo = bossOnlyCombo;
            this.showWeakpointHighlight = showWeakpointHighlight;
            this.bossOnlyHighlight = bossOnlyHighlight;
            this.highlightMinHealth = Math.max(1.0f, Math.min(100000.0f, highlightMinHealth));
            this.highlightRange = Math.max(4.0f, Math.min(192.0f, highlightRange));
            this.highlightFovDeg = Math.max(4.0f, Math.min(89.0f, highlightFovDeg));
            this.highlightColor = highlightColor & 0xFFFFFF;
            this.maxCombo = Math.max(1, Math.min(64, maxCombo));
            this.skinNbtKey = (skinNbtKey == null || skinNbtKey.isEmpty()) ? "MeshSkin" : skinNbtKey;
            this.skinMaxCombo = (skinMaxCombo == null || skinMaxCombo.isEmpty())
                    ? java.util.Collections.emptyMap()
                    : java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(skinMaxCombo));
            this.comboDurationTicks = Math.max(20, Math.min(72000, comboDurationTicks));
            this.resetOnBodyHit = resetOnBodyHit;
            this.resetOnMiss = resetOnMiss;
            this.resetOnHipfire = resetOnHipfire;
            this.headshotTotalMultipliers = (headshotTotalMultipliers != null && headshotTotalMultipliers.length > 0)
                    ? headshotTotalMultipliers : null;
            this.comboBonusMultipliers = (comboBonusMultipliers != null && comboBonusMultipliers.length > 0)
                    ? comboBonusMultipliers : null;
            this.baseMultiplier = Math.max(0.05f, Math.min(20.0f, baseMultiplier));
            this.stepIncrement = Math.max(0.0f, Math.min(5.0f, stepIncrement));
            this.showHud = showHud;
            this.hudColor = hudColor & 0xFFFFFF;
            this.hudMaxColor = hudMaxColor & 0xFFFFFF;
        }

        public int resolveMaxCombo(@Nullable String skinId) {
            if (skinId != null && !skinId.isEmpty() && !skinMaxCombo.isEmpty()) {
                Integer ov = skinMaxCombo.get(skinId);
                if (ov != null && ov > 0) {
                    return Math.max(1, Math.min(64, ov));
                }
            }
            return maxCombo;
        }

        public boolean overridesTotalHeadshotMultiplier() {
            return headshotTotalMultipliers != null && headshotTotalMultipliers.length > 0;
        }

        public float resolveTotalMultiplier(int combo) {
            if (headshotTotalMultipliers == null || headshotTotalMultipliers.length == 0) {
                return resolveBonusMultiplier(combo);
            }
            int idx = Math.max(0, Math.min(combo - 1, headshotTotalMultipliers.length - 1));
            return Math.max(0.05f, headshotTotalMultipliers[idx]);
        }

        public float resolveBonusMultiplier(int combo) {
            if (comboBonusMultipliers != null && comboBonusMultipliers.length > 0) {
                int idx = Math.max(0, Math.min(combo - 1, comboBonusMultipliers.length - 1));
                return Math.max(0.05f, comboBonusMultipliers[idx]);
            }
            return Math.max(0.05f, baseMultiplier + Math.max(0, combo - 1) * stepIncrement);
        }
    }

    @Nullable public final ModeSwitchSpec modeSwitch;
    @Nullable public final ModeSwitchSpec pvePvpSwitch;
    @Nullable public final MinigunSpinupSpec minigunSpinup;
    @Nullable public final BoundedRecoilSpec boundedRecoil;
    @Nullable public final ChainLightningSpec chainLightning;
    @Nullable public final HomingMissileSpec homingMissile;
    @Nullable public final GravityGrabSpec gravityGrab;
    @Nullable public final AutoRechargeSpec autoRecharge;
    @Nullable public final ProjectileSpec projectile;
    @Nullable public final KillEvolutionSpec killEvolution;
    @Nullable public final WeakpointComboSpec weakpointCombo;
    public final boolean disableAdsFlag;

    private static final Object LOCK = new Object();
    private static final Map<GunData, GunExtConfig> CACHE = new WeakHashMap<>();
    private static final GunExtConfig ABSENT = new GunExtConfig(null, null, null, null, null, null, null, null, null, null, null, false);

    private GunExtConfig(@Nullable ModeSwitchSpec modeSwitch,
                         @Nullable ModeSwitchSpec pvePvpSwitch,
                         @Nullable MinigunSpinupSpec minigunSpinup,
                         @Nullable BoundedRecoilSpec boundedRecoil,
                         @Nullable ChainLightningSpec chainLightning,
                         @Nullable HomingMissileSpec homingMissile,
                         @Nullable GravityGrabSpec gravityGrab,
                         @Nullable AutoRechargeSpec autoRecharge,
                         @Nullable ProjectileSpec projectile,
                         @Nullable KillEvolutionSpec killEvolution,
                         @Nullable WeakpointComboSpec weakpointCombo,
                         boolean disableAdsFlag) {
        this.modeSwitch = modeSwitch;
        this.pvePvpSwitch = pvePvpSwitch;
        this.minigunSpinup = minigunSpinup;
        this.boundedRecoil = boundedRecoil;
        this.chainLightning = chainLightning;
        this.homingMissile = homingMissile;
        this.gravityGrab = gravityGrab;
        this.autoRecharge = autoRecharge;
        this.projectile = projectile;
        this.killEvolution = killEvolution;
        this.weakpointCombo = weakpointCombo;
        this.disableAdsFlag = disableAdsFlag;
    }

    @Nullable
    public static GunExtConfig of(@Nullable ItemStack stack) {
        if (stack == null || stack.isEmpty() || !(stack.getItem() instanceof IGun gun)) return null;
        return ofGunId(gun.getGunId(stack));
    }

    @Nullable
    public static GunExtConfig ofGunId(@Nullable ResourceLocation gunId) {
        if (gunId == null) return null;
        CommonGunIndex index = TimelessAPI.getCommonGunIndex(gunId).orElse(null);
        if (index == null) return null;
        return of(index.getGunData());
    }

    @Nullable
    public static GunExtConfig of(@Nullable GunData gunData) {
        if (gunData == null) return null;
        synchronized (LOCK) {
            GunExtConfig cached = CACHE.get(gunData);
            if (cached != null) return cached == ABSENT ? null : cached;
        }
        GunExtConfig parsed = parse(gunData.getScriptParam());
        synchronized (LOCK) {
            CACHE.put(gunData, parsed != null ? parsed : ABSENT);
        }
        return parsed;
    }

    public static boolean isHiddenInCreative(@Nullable ResourceLocation gunId) {
        GunExtConfig cfg = ofGunId(gunId);
        if (cfg == null) return false;
        if (cfg.modeSwitch != null && cfg.modeSwitch.hiddenInCreative) return true;
        return cfg.pvePvpSwitch != null && cfg.pvePvpSwitch.hiddenInCreative;
    }

    public static int resolveEffectiveMaxCharges(
            @Nullable ItemStack stack,
            @Nullable AutoRechargeSpec spec
    ) {
        if (spec == null) return 0;
        if (stack == null || stack.isEmpty() || !(stack.getItem() instanceof IGun gun)) {
            return spec.maxCharges;
        }
        CommonGunIndex idx = TimelessAPI.getCommonGunIndex(gun.getGunId(stack)).orElse(null);
        return resolveEffectiveMaxCharges(stack, idx != null ? idx.getGunData() : null, spec);
    }

    public static int resolveEffectiveMaxCharges(
            @Nullable ItemStack stack,
            @Nullable GunData gunData,
            @Nullable AutoRechargeSpec spec
    ) {
        if (spec == null) return 0;
        int max = spec.maxCharges;
        if (stack != null && !stack.isEmpty() && gunData != null && stack.getItem() instanceof IGun) {
            try {
                int withMag = com.tacz.guns.util.AttachmentDataUtils.getAmmoCountWithAttachment(stack, gunData);
                if (withMag > max) max = withMag;
            } catch (Throwable ignored) {
            }
        }
        return max;
    }

    public static boolean shouldDisableAds(@Nullable ItemStack stack) {
        GunExtConfig cfg = of(stack);
        if (cfg == null) return false;
        if (cfg.disableAdsFlag) return true;
        if (cfg.minigunSpinup != null && cfg.minigunSpinup.disableAds) return true;
        if (cfg.homingMissile != null && cfg.homingMissile.disableAds) return true;
        if (cfg.gravityGrab != null && cfg.gravityGrab.disableAds) return true;
        return false;
    }

    @Nullable
    private static GunExtConfig parse(@Nullable Map<String, Object> sp) {
        if (sp == null || sp.isEmpty()) return null;

        ModeSwitchSpec modeSwitch = parseModeSwitch(asMap(sp.get("tml_mode_switch")));
        Object rawPvePvp = sp.containsKey("tml_pve_pvp_switch") ? sp.get("tml_pve_pvp_switch") : sp.get("tml_alt_mode_switch");
        ModeSwitchSpec pvePvpSwitch = parseModeSwitch(asMap(rawPvePvp));
        MinigunSpinupSpec minigun = parseMinigun(asMap(sp.get("tml_minigun_spinup")));
        BoundedRecoilSpec boundedRecoil = parseBoundedRecoil(asMap(sp.get("tml_bounded_recoil")));
        ChainLightningSpec chain = parseChain(asMap(sp.get("tml_chain_lightning")));
        HomingMissileSpec missile = parseMissile(asMap(sp.get("tml_homing_missile")));
        GravityGrabSpec grab = parseGrab(asMap(sp.get("tml_gravity_grab")));
        AutoRechargeSpec recharge = parseRecharge(asMap(sp.get("tml_auto_recharge")));
        ProjectileSpec proj = parseProjectile(asMap(sp.get("tml_projectile")));
        KillEvolutionSpec killEvo = parseKillEvolution(asMap(sp.get("tml_kill_evolution")));
        WeakpointComboSpec weakCombo = parseWeakpointCombo(asMap(sp.get("tml_weakpoint_combo")));
        boolean disableAds = optBool(sp, "disable_ads", false);

        if (modeSwitch == null && pvePvpSwitch == null && minigun == null && boundedRecoil == null && chain == null
                && missile == null && grab == null && recharge == null && proj == null
                && killEvo == null && weakCombo == null && !disableAds) {
            return null;
        }
        return new GunExtConfig(modeSwitch, pvePvpSwitch, minigun, boundedRecoil, chain, missile, grab, recharge, proj, killEvo, weakCombo, disableAds);
    }

    @Nullable
    private static WeakpointComboSpec parseWeakpointCombo(@Nullable Map<?, ?> m) {
        if (m == null) return null;
        Map<String, Integer> skinMap = null;
        Map<?, ?> rawSkins = asMap(m.get("skin_max_combo"));
        if (rawSkins != null && !rawSkins.isEmpty()) {
            skinMap = new java.util.LinkedHashMap<>();
            for (Map.Entry<?, ?> e : rawSkins.entrySet()) {
                if (e.getKey() == null || e.getValue() == null) continue;
                String k = e.getKey().toString().trim();
                if (k.isEmpty()) continue;
                int v = -1;
                if (e.getValue() instanceof Number n) {
                    v = n.intValue();
                } else {
                    try { v = Integer.parseInt(e.getValue().toString().trim()); } catch (NumberFormatException ignored) {}
                }
                if (v > 0) {
                    skinMap.put(k, Math.max(1, Math.min(64, v)));
                }
            }
        }
        Object rawTotalMults = m.containsKey("headshot_total_multipliers")
                ? m.get("headshot_total_multipliers")
                : m.get("damage_multipliers");
        float[] totalMults = parsePositiveFloatArray(rawTotalMults, 64);
        float[] bonusMults = parsePositiveFloatArray(m.get("combo_bonus_multipliers"), 64);
        boolean resetBody = m.containsKey("reset_on_non_head")
                ? optBool(m, "reset_on_non_head", true)
                : optBool(m, "reset_on_body_hit", true);
        return new WeakpointComboSpec(
                optBool(m, "require_ads", true),
                optFloat(m, "ads_threshold", 0.5f),
                optBool(m, "require_headshot", true),
                optBool(m, "non_player_only", true),
                optBool(m, "boss_only_combo", false),
                optBool(m, "show_weakpoint_highlight", true),
                optBool(m, "boss_only_highlight", true),
                optFloat(m, "highlight_min_health", 80.0f),
                optFloat(m, "highlight_range", 64.0f),
                optFloat(m, "highlight_fov_deg", 28.0f),
                optColorInt(m, "highlight_color", 0xFF3B30),
                optInt(m, "max_combo", 10),
                optStr(m, "skin_nbt_key", "MeshSkin"),
                skinMap,
                optInt(m, "combo_duration_ticks", 400),
                resetBody,
                optBool(m, "reset_on_miss", true),
                optBool(m, "reset_on_hipfire", true),
                totalMults,
                bonusMults,
                optFloat(m, "base_multiplier", 1.0f),
                optFloat(m, "step_increment", 0.05f),
                optBool(m, "show_hud", true),
                optColorInt(m, "hud_color", 0xFFD86B),
                optColorInt(m, "hud_max_color", 0xFF5E3A)
        );
    }

    @Nullable
    private static float[] parsePositiveFloatArray(@Nullable Object v, int maxLen) {
        if (!(v instanceof List<?> list) || list.isEmpty()) return null;
        int len = Math.min(maxLen, list.size());
        float[] tmp = new float[len];
        int valid = 0;
        for (int i = 0; i < len; i++) {
            Object el = list.get(i);
            float f = Float.NaN;
            if (el instanceof Number n) {
                f = n.floatValue();
            } else if (el != null) {
                try { f = Float.parseFloat(el.toString().trim()); } catch (NumberFormatException ignored) {}
            }
            if (Float.isFinite(f) && f > 0.0f) {
                tmp[valid++] = f;
            }
        }
        return valid > 0 ? java.util.Arrays.copyOf(tmp, valid) : null;
    }

    @Nullable
    private static KillEvolutionSpec parseKillEvolution(@Nullable Map<?, ?> m) {
        if (m == null) return null;
        int[] thresholds = new int[]{0, 3, 6, 9};
        Object tObj = m.get("thresholds");
        if (tObj instanceof List<?> list && !list.isEmpty()) {
            int maxLen = Math.min(16, list.size());
            int[] parsed = new int[maxLen];
            int prev = -1;
            int valid = 0;
            for (int i = 0; i < maxLen; i++) {
                Object el = list.get(i);
                int v = el instanceof Number n ? n.intValue() : -1;
                if (v >= 0 && v > prev) {
                    parsed[valid++] = v;
                    prev = v;
                }
            }
            if (valid > 0) {
                thresholds = java.util.Arrays.copyOf(parsed, valid);
            }
        }
        ResourceLocation[] sounds = parseRlArrayOrSingle(m.get("stage_sound"));
        String[] hints = parseStrArrayOrSingle(m.get("stage_hint_key"));
        return new KillEvolutionSpec(
                optStr(m, "nbt_key", "TmlKillEvoCount"),
                optStr(m, "stage_nbt_key", "TmlKillEvoStage"),
                thresholds,
                optBool(m, "reset_on_death", true),
                optBool(m, "sync_mode_switch", true),
                optInt(m, "boss_kill_weight", 1),
                optBool(m, "players_only", false),
                sounds,
                hints,
                optInt(m, "decay_ticks", 0)
        );
    }

    private static ResourceLocation[] parseRlArrayOrSingle(@Nullable Object v) {
        if (v == null) return new ResourceLocation[0];
        if (v instanceof List<?> list) {
            ResourceLocation[] out = new ResourceLocation[list.size()];
            for (int i = 0; i < list.size(); i++) {
                Object el = list.get(i);
                if (el != null) {
                    String s = el.toString().trim();
                    if (!s.isEmpty()) out[i] = ResourceLocation.tryParse(s);
                }
            }
            return out;
        }
        String s = v.toString().trim();
        if (s.isEmpty()) return new ResourceLocation[0];
        ResourceLocation rl = ResourceLocation.tryParse(s);
        return rl == null ? new ResourceLocation[0] : new ResourceLocation[]{rl};
    }

    private static String[] parseStrArrayOrSingle(@Nullable Object v) {
        if (v == null) return new String[0];
        if (v instanceof List<?> list) {
            String[] out = new String[list.size()];
            for (int i = 0; i < list.size(); i++) {
                Object el = list.get(i);
                out[i] = el == null ? "" : el.toString().trim();
            }
            return out;
        }
        String s = v.toString().trim();
        return s.isEmpty() ? new String[0] : new String[]{s};
    }

    @Nullable
    private static ModeSwitchSpec parseModeSwitch(@Nullable Map<?, ?> m) {
        if (m == null) return null;
        ResourceLocation nextId = optRl(m, "next_id");
        boolean hidden = optBool(m, "hidden_in_creative", false);
        if (nextId == null && !hidden) return null;
        return new ModeSwitchSpec(
                nextId,
                hidden,
                optInt(m, "cooldown_ticks", 12),
                optStr(m, "hint_key", ""),
                optBool(m, "save_mode_ammo", true),
                optRl(m, "sound"),
                optStr(m, "ammo_pool_key", "")
        );
    }

    @Nullable
    private static MinigunSpinupSpec parseMinigun(@Nullable Map<?, ?> m) {
        if (m == null) return null;
        float[] axisVec = null;
        if (m.containsKey("spin_axis_vec")) {
            float[] raw = optVec3(m, "spin_axis_vec", null);
            if (raw != null) {
                float len = (float) Math.sqrt(raw[0] * raw[0] + raw[1] * raw[1] + raw[2] * raw[2]);
                if (len > 1e-4f) {
                    axisVec = new float[]{raw[0] / len, raw[1] / len, raw[2] / len};
                }
            }
        }
        float spinDeg = optFloat(m, "spin_deg_per_sec", 1440f);
        float warmSpinDeg = optFloat(m, "warm_spin_deg_per_sec", spinDeg);
        if (warmSpinDeg <= 0f && spinDeg > 0f) {
            warmSpinDeg = spinDeg;
        }
        boolean showHudBar = optBool(m, "show_hud_bar", true);
        return new MinigunSpinupSpec(
                optInt(m, "spinup_ticks", 13),
                optInt(m, "spindown_ticks", 20),
                optBool(m, "keep_warm_on_rmb", true),
                optBool(m, "disable_ads", true),
                optBool(m, "allow_lmb_spinup", true),
                optStr(m, "spin_bone", ""),
                optStr(m, "spin_axis", "z"),
                axisVec,
                spinDeg,
                warmSpinDeg,
                showHudBar,
                optInt(m, "warm_loop_ticks", 14),
                optRl(m, "sound_spinup"),
                optRl(m, "sound_warm_loop"),
                optRl(m, "sound_spindown")
        );
    }

    @Nullable
    private static BoundedRecoilSpec parseBoundedRecoil(@Nullable Map<?, ?> m) {
        if (m == null) return null;
        return new BoundedRecoilSpec(
                optFloat(m, "pitch_first", 0.65f),
                optFloat(m, "pitch_step", 0.24f),
                optFloat(m, "pitch_max", 1.25f),
                optFloat(m, "pitch_jitter", 0.06f),
                optFloat(m, "yaw_step", 0.16f),
                optFloat(m, "yaw_max", 0.56f),
                optInt(m, "direction_change_shots", 6),
                optFloat(m, "crouch_scale", 0.80f),
                optInt(m, "recover_delay_ms", 80),
                optFloat(m, "attack_speed", 42.0f),
                optFloat(m, "recover_speed", 14.0f),
                optFloat(m, "hip_scale", 1.0f),
                optFloat(m, "ads_scale", 1.0f)
        );
    }

    @Nullable
    private static ChainLightningSpec parseChain(@Nullable Map<?, ?> m) {
        if (m == null) return null;
        return new ChainLightningSpec(
                optInt(m, "cooldown_ticks", 7),
                optInt(m, "max_chains", 4),
                optFloat(m, "chain_radius", 5.5f),
                optFloat(m, "damage_ratio", 0.60f),
                optFloat(m, "decay", 0.75f),
                optBool(m, "non_player_only", true),
                optVec3(m, "beam_color", new float[]{0.35f, 0.80f, 1.0f}),
                optFloat(m, "beam_width", 0.12f),
                optInt(m, "beam_duration_ticks", 6),
                optBool(m, "direct_beam", false),
                optRl(m, "sound")
        );
    }

    @Nullable
    private static HomingMissileSpec parseMissile(@Nullable Map<?, ?> m) {
        if (m == null) return null;
        return new HomingMissileSpec(
                optInt(m, "max_missiles", 5),
                optInt(m, "recharge_ticks", 140),
                optFloat(m, "lock_range", 30.0f),
                optFloat(m, "lock_angle_deg", 14.0f),
                optInt(m, "lock_ticks", 10),
                optInt(m, "fire_interval_ticks", 10),
                optFloat(m, "speed", 1.35f),
                optFloat(m, "turn_rate_deg", 14.0f),
                optFloat(m, "damage", 19.0f),
                optFloat(m, "explosion_radius", 2.5f),
                optBool(m, "break_blocks", false),
                optBool(m, "disable_ads", true),
                optBool(m, "toggle_mode", false),
                optColorInt(m, "hud_color", 0x38D6FF),
                optColorInt(m, "locked_color", 0xFF2B2B),
                optInt(m, "scan_size", 88),
                optFloat(m, "sweep_deg_per_sec", -300.0f),
                optInt(m, "unlock_grace_ticks", 10),
                optInt(m, "unlock_long_ticks", 60),
                optInt(m, "max_lock_targets", 1),
                optFloat(m, "locked_retention_mult", 1.45f),
                optBool(m, "sticky_red_lock", false),
                optFloat(m, "los_keep_dot", 0.35f),
                optInt(m, "red_los_grace_ticks", 6),
                optRl(m, "scan_base_texture"),
                optRl(m, "scan_sweep_texture"),
                optRl(m, "target_locking_texture"),
                optRl(m, "target_locked_texture"),
                optStr(m, "hint_empty_key", ""),
                optRl(m, "sound_lock"),
                optRl(m, "sound_locked"),
                optRl(m, "sound_fire"),
                optRl(m, "sound_explode")
        );
    }

    @Nullable
    private static GravityGrabSpec parseGrab(@Nullable Map<?, ?> m) {
        if (m == null) return null;
        float[] beamColor = optVec3(m, "beam_color", new float[]{0.32f, 0.78f, 1.0f});
        int defaultHudColor = (clampByte(beamColor[0]) << 16) | (clampByte(beamColor[1]) << 8) | clampByte(beamColor[2]);
        return new GravityGrabSpec(
                optFloat(m, "range", 9.5f),
                optFloat(m, "max_width", 1.4f),
                optFloat(m, "max_height", 2.4f),
                optFloat(m, "max_health", 120.0f),
                optBool(m, "exclude_boss", true),
                optFloat(m, "hold_distance", 2.8f),
                optFloat(m, "pull_speed", 0.42f),
                optFloat(m, "max_break_distance", 14.0f),
                optInt(m, "los_grace_ticks", 10),
                optInt(m, "cooldown_ticks", 10),
                optBool(m, "disable_ads", true),
                optBool(m, "throw_on_lmb", false),
                optBool(m, "passive_aim_lock", false),
                optInt(m, "pull_ticks", 12),
                optInt(m, "max_hold_ticks", 100),
                optFloat(m, "throw_speed", 2.1f),
                optFloat(m, "throw_line_damage", 16.0f),
                optFloat(m, "throw_line_range", 18.0f),
                optFloat(m, "throw_impact_damage", 24.0f),
                optFloat(m, "throw_aoe_radius", 3.5f),
                optStr(m, "too_large_hint_key", ""),
                optStr(m, "no_target_hint_key", ""),
                optBool(m, "show_hud_bar", true),
                optColorInt(m, "hud_color", defaultHudColor),
                beamColor,
                optRl(m, "sound_lock"),
                optRl(m, "sound_pull"),
                optRl(m, "sound_catch"),
                optRl(m, "sound_hold_loop"),
                optRl(m, "sound_throw"),
                optRl(m, "sound_release"),
                optRl(m, "sound_explode")
        );
    }

    @Nullable
    private static AutoRechargeSpec parseRecharge(@Nullable Map<?, ?> m) {
        if (m == null) return null;
        return new AutoRechargeSpec(
                optInt(m, "max_charges", 5),
                optInt(m, "recharge_ticks", 95),
                optBool(m, "disable_manual_reload", true),
                optBool(m, "disable_auto_reload", true),
                optBool(m, "recharge_in_inventory", true),
                optColorInt(m, "hud_color", 0x38D6FF),
                optRl(m, "sound_ready")
        );
    }

    @Nullable
    private static ProjectileSpec parseProjectile(@Nullable Map<?, ?> m) {
        if (m == null) return null;
        String modeStr = optStr(m, "mode", "normal").toLowerCase(Locale.ROOT).trim();
        GunExtBulletData.Mode mode = switch (modeStr) {
            case "bounce_grenade", "grenade", "bounce" -> GunExtBulletData.Mode.BOUNCE_GRENADE;
            case "energy_orb", "orb" -> GunExtBulletData.Mode.ENERGY_ORB;
            case "ricochet", "pierce_ricochet", "mirror_bounce" -> GunExtBulletData.Mode.RICOCHET;
            default -> GunExtBulletData.Mode.NONE;
        };
        if (mode == GunExtBulletData.Mode.NONE) return null;
        float[] col = optVec3(m, "orb_color", new float[]{0.25f, 0.78f, 1.0f});
        int rgb = (clampByte(col[0]) << 16) | (clampByte(col[1]) << 8) | clampByte(col[2]);
        if (m.containsKey("rgb_color")) {
            rgb = optColorInt(m, "rgb_color", rgb);
        }
        return new ProjectileSpec(
                mode,
                optFloat(m, "gravity_scale", mode == GunExtBulletData.Mode.BOUNCE_GRENADE ? 1.0f : 0.0f),
                optFloat(m, "bounce_wall_rate", mode == GunExtBulletData.Mode.RICOCHET ? 1.0f : 0.55f),
                optFloat(m, "bounce_ground_rate", mode == GunExtBulletData.Mode.RICOCHET ? 1.0f : 0.35f),
                optInt(m, "max_bounces", mode == GunExtBulletData.Mode.RICOCHET ? 1 : 4),
                optInt(m, "fuse_ticks", mode == GunExtBulletData.Mode.RICOCHET ? 100 : 36),
                optBool(m, "explode_on_impact", mode == GunExtBulletData.Mode.ENERGY_ORB),
                optFloat(m, "explosion_damage", mode == GunExtBulletData.Mode.RICOCHET ? 0.0f : 18.0f),
                optFloat(m, "explosion_radius", mode == GunExtBulletData.Mode.RICOCHET ? 0.0f : 3.5f),
                optBool(m, "break_blocks", false),
                optFloat(m, "explosion_knockback", 0.45f),
                rgb,
                optFloat(m, "orb_scale", 0.34f),
                optBool(m, "self_damage", mode == GunExtBulletData.Mode.BOUNCE_GRENADE),
                optRl(m, "sound_bounce"),
                optRl(m, "sound_explode"),
                optBool(m, "hold_to_throw", false),
                optRl(m, "sound_hold_start"),
                optInt(m, "post_bounce_fuse_ticks", 0),
                optBool(m, "homing_on_bounce", false),
                optFloat(m, "homing_range", 0.0f),
                optFloat(m, "homing_turn_deg", 22.0f)
        );
    }

    private static int clampByte(float v) {
        return Math.max(0, Math.min(255, Math.round(v * 255f)));
    }

    @Nullable
    private static Map<?, ?> asMap(@Nullable Object obj) {
        return obj instanceof Map<?, ?> m ? m : null;
    }

    private static String optStr(Map<?, ?> m, String k, String def) {
        Object v = m.get(k);
        return v != null ? v.toString().trim() : def;
    }

    private static boolean optBool(Map<?, ?> m, String k, boolean def) {
        Object v = m.get(k);
        if (v instanceof Boolean b) return b;
        if (v instanceof String s) return Boolean.parseBoolean(s.trim());
        return def;
    }

    private static int optInt(Map<?, ?> m, String k, int def) {
        Object v = m.get(k);
        if (v instanceof Number n) return n.intValue();
        if (v instanceof String s) {
            try { return Integer.parseInt(s.trim()); } catch (NumberFormatException ignored) {}
        }
        return def;
    }

    private static float optFloat(Map<?, ?> m, String k, float def) {
        Object v = m.get(k);
        if (v instanceof Number n) {
            float f = n.floatValue();
            return Float.isFinite(f) ? f : def;
        }
        if (v instanceof String s) {
            try {
                float f = Float.parseFloat(s.trim());
                return Float.isFinite(f) ? f : def;
            } catch (NumberFormatException ignored) {}
        }
        return def;
    }

    private static int optColorInt(Map<?, ?> m, String k, int def) {
        Object v = m.get(k);
        if (v instanceof Number n) return n.intValue();
        if (v instanceof String s) {
            String t = s.trim();
            try {
                if (t.startsWith("#")) return Integer.parseInt(t.substring(1), 16);
                if (t.startsWith("0x") || t.startsWith("0X")) return Integer.parseInt(t.substring(2), 16);
                return Integer.parseInt(t);
            } catch (NumberFormatException ignored) {}
        }
        return def;
    }

    @Nullable
    private static ResourceLocation optRl(Map<?, ?> m, String k) {
        Object v = m.get(k);
        if (v == null) return null;
        String s = v.toString().trim();
        return s.isEmpty() ? null : ResourceLocation.tryParse(s);
    }

    private static float[] optVec3(Map<?, ?> m, String k, float[] def) {
        Object v = m.get(k);
        if (v instanceof List<?> list && list.size() >= 3) {
            float[] out = new float[3];
            for (int i = 0; i < 3; i++) {
                Object el = list.get(i);
                if (el instanceof Number n && Float.isFinite(n.floatValue())) {
                    out[i] = n.floatValue();
                } else {
                    return def;
                }
            }
            return out;
        }
        return def;
    }
}
