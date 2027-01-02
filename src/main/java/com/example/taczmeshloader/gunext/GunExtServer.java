package com.example.taczmeshloader.gunext;

import com.example.taczmeshloader.mixin.bow.ChargeBulletAccessor;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.event.common.EntityHurtByGunEvent;
import com.tacz.guns.api.event.common.GunFinishReloadEvent;
import com.tacz.guns.api.event.common.GunFireEvent;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.api.item.gun.FireMode;
import com.tacz.guns.entity.EntityKineticBullet;
import com.tacz.guns.resource.index.CommonGunIndex;
import com.tacz.guns.resource.modifier.AttachmentPropertyManager;
import com.tacz.guns.resource.pojo.data.gun.BulletData;
import com.tacz.guns.resource.pojo.data.gun.GunData;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundRotateHeadPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.network.protocol.game.ClientboundTeleportEntityPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.AreaEffectCloud;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.EvokerFangs;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.Tags;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingChangeTargetEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.level.ExplosionEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.server.ServerLifecycleHooks;

import javax.annotation.Nullable;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Server-authoritative handler for data-driven {@code GunExtConfig} combat mechanics:
 * mode switching with NBT/skin preservation, minigun spinup, homing micro-missiles,
 * chain lightning arcs, Portal-style non-lethal gravity grab, auto-recharge energy pools,
 * bouncing grenades, and non-destructive explosive energy orbs.
 */
public final class GunExtServer {

    private static final String NBT_MODE_AMMO = "TmlModeAmmo";
    private static final String NBT_RECHARGE_TICK = "TmlRechargeTick";
    private static final String NBT_KILL_EVO_LAST_TICK = "TmlKillEvoLastTick";
    private static final TagKey<EntityType<?>> BOSS_TAG = Tags.EntityTypes.BOSSES;

    private static final class SpinState {
        ResourceLocation gunId;
        boolean held;
        float progress;
        long lastKeepAliveTick;
    }

    private static final class MissilePoolState {
        int charges;
        int accumTicks;
        long lastFireTick;
        int maxCap;
    }

    private static final class GrabSession {
        final UUID playerUuid;
        final ResourceLocation gunId;
        final int targetEntityId;
        final boolean origNoGravity;
        final long startTick;
        final Vec3 pullStartPos;
        Vec3 lastSafePos;
        long catchTick = -1L;
        int losLostTicks;
        boolean caught;
        final GunExtConfig.GravityGrabSpec spec;

        GrabSession(UUID playerUuid, ResourceLocation gunId, int targetEntityId,
                    boolean origNoGravity, long startTick, Vec3 pullStartPos, GunExtConfig.GravityGrabSpec spec) {
            this.playerUuid = playerUuid;
            this.gunId = gunId;
            this.targetEntityId = targetEntityId;
            this.origNoGravity = origNoGravity;
            this.startTick = startTick;
            this.pullStartPos = pullStartPos;
            this.lastSafePos = pullStartPos;
            this.spec = spec;
        }
    }

    private static final class ThrownMob {
        final int entityId;
        final UUID ownerUuid;
        final ResourceKey<Level> dim;
        Vec3 vel;
        int remainingTicks;
        final boolean origNoGravity;
        final GunExtConfig.GravityGrabSpec spec;

        ThrownMob(int entityId, UUID ownerUuid, ResourceKey<Level> dim, Vec3 vel,
                  int remainingTicks, boolean origNoGravity, GunExtConfig.GravityGrabSpec spec) {
            this.entityId = entityId;
            this.ownerUuid = ownerUuid;
            this.dim = dim;
            this.vel = vel;
            this.remainingTicks = remainingTicks;
            this.origNoGravity = origNoGravity;
            this.spec = spec;
        }
    }

    private static final class WeakpointComboState {
        int combo;
        int maxCombo;
        long expireTick;
    }

    private static final class WeakpointShotGroup {
        final UUID playerUuid;
        final ResourceLocation gunId;
        final long spawnTick;
        final GunExtConfig.WeakpointComboSpec spec;
        final int effectiveMax;
        int liveBullets;
        boolean incremented;
        boolean scoredWeakpoint;
        boolean resetTriggered;

        WeakpointShotGroup(UUID playerUuid, ResourceLocation gunId, long spawnTick,
                           GunExtConfig.WeakpointComboSpec spec, int effectiveMax) {
            this.playerUuid = playerUuid;
            this.gunId = gunId;
            this.spawnTick = spawnTick;
            this.spec = spec;
            this.effectiveMax = effectiveMax;
        }
    }

    private static final class TrackedWeakpointBullet {
        @Nullable final WeakpointShotGroup shotGroup;
        final boolean wasAds;
        final long spawnTick;

        TrackedWeakpointBullet(@Nullable WeakpointShotGroup shotGroup, boolean wasAds, long spawnTick) {
            this.shotGroup = shotGroup;
            this.wasAds = wasAds;
            this.spawnTick = spawnTick;
        }
    }

    private static final Map<UUID, Long> LAST_SWITCH_TICK = new ConcurrentHashMap<>();
    private static final Map<UUID, Long> LAST_CHAIN_TICK = new ConcurrentHashMap<>();
    private static final Map<UUID, Long> LAST_GRAB_COOLDOWN_TICK = new ConcurrentHashMap<>();
    private static final Map<UUID, Long> GRAB_THROW_LOCKOUT_UNTIL = new ConcurrentHashMap<>();
    private static final Map<UUID, SpinState> SPIN_STATES = new ConcurrentHashMap<>();
    private static final Map<UUID, Map<ResourceLocation, MissilePoolState>> MISSILE_POOLS = new ConcurrentHashMap<>();
    private static final Map<UUID, ResourceLocation> LAST_MISSILE_WEAPON = new ConcurrentHashMap<>();
    private static final Map<UUID, Integer> MISSILE_SALVO_INDEX = new ConcurrentHashMap<>();
    private static final Set<UUID> MISSILE_MODE_PLAYERS = ConcurrentHashMap.newKeySet();
    private static final Map<UUID, GrabSession> ACTIVE_GRABS = new ConcurrentHashMap<>();
    private static final Map<Integer, UUID> ACTIVE_GRABBED_ENTITIES = new ConcurrentHashMap<>();
    private static final Map<Integer, ThrownMob> THROWN_MOBS = new ConcurrentHashMap<>();
    private static final Map<UUID, Map<ResourceLocation, WeakpointComboState>> WEAKPOINT_COMBOS = new ConcurrentHashMap<>();
    private static final Map<UUID, WeakpointShotGroup> CURRENT_WEAKPOINT_SHOT = new ConcurrentHashMap<>();
    private static final Map<Integer, TrackedWeakpointBullet> WEAKPOINT_BULLETS = new ConcurrentHashMap<>();
    private static final ThreadLocal<Boolean> IN_CHAIN_LIGHTNING = ThreadLocal.withInitial(() -> Boolean.FALSE);

    public static boolean isEntityGrabbed(@Nullable Entity entity) {
        if (entity == null) return false;
        UUID owner = ACTIVE_GRABBED_ENTITIES.get(entity.getId());
        if (owner == null) return false;
        GrabSession s = ACTIVE_GRABS.get(owner);
        return s != null && s.targetEntityId == entity.getId();
    }

    public static boolean isEntityGrabbedOrThrown(@Nullable Entity entity) {
        if (entity == null) return false;
        return isEntityGrabbed(entity) || THROWN_MOBS.containsKey(entity.getId());
    }

    private GunExtServer() {}

    // -------------------------------------------------------------------------
    // Mode switching (G key)
    // -------------------------------------------------------------------------

    public static void handleModeSwitch(ServerPlayer player) {
        applyWeaponModeSwitch(player, false);
    }

    public static void handlePvePvpSwitch(ServerPlayer player) {
        applyWeaponModeSwitch(player, true);
    }

    private static void applyWeaponModeSwitch(ServerPlayer player, boolean pvePvpAxis) {
        if (player == null || !player.isAlive() || player.isSpectator()) return;
        ItemStack stack = player.getMainHandItem();
        if (stack.isEmpty() || !(stack.getItem() instanceof IGun gun)) return;

        ResourceLocation currentId = gun.getGunId(stack);
        GunExtConfig cfg = GunExtConfig.of(stack);
        if (cfg == null) return;
        GunExtConfig.ModeSwitchSpec spec = pvePvpAxis ? cfg.pvePvpSwitch : cfg.modeSwitch;
        if (spec == null || spec.nextId == null) return;
        if (spec.nextId.equals(currentId)) return;

        CommonGunIndex targetIdx = TimelessAPI.getCommonGunIndex(spec.nextId).orElse(null);
        if (targetIdx == null) return;

        long nowTick = player.serverLevel().getGameTime();
        Long last = LAST_SWITCH_TICK.get(player.getUUID());
        if (last != null && nowTick >= last && (nowTick - last) < spec.cooldownTicks) {
            return;
        }

        // Release active combat states cleanly on switch
        releaseGrab(player, true);
        GRAB_THROW_LOCKOUT_UNTIL.remove(player.getUUID());
        SPIN_STATES.remove(player.getUUID());
        MISSILE_MODE_PLAYERS.remove(player.getUUID());
        CURRENT_WEAKPOINT_SHOT.remove(player.getUUID());
        if (cfg.weakpointCombo != null) {
            int effMax = cfg.weakpointCombo.resolveMaxCombo(extractSkinId(stack, cfg.weakpointCombo.skinNbtKey));
            clearWeakpointCombo(player, currentId, cfg.weakpointCombo, effMax);
        }

        GunData targetData = targetIdx.getGunData();
        GunExtConfig targetExt = GunExtConfig.of(targetData);

        int savedCurAmmo = spec.saveModeAmmo ? Math.max(0, gun.getCurrentAmmoCount(stack) + (gun.hasBulletInBarrel(stack) ? 1 : 0)) : 0;
        if (spec.saveModeAmmo) {
            String curPoolKey = !spec.ammoPoolKey.isEmpty() ? spec.ammoPoolKey : currentId.toString();
            com.example.taczmeshloader.util.TmlItemData.updateTag(stack, root -> {
                CompoundTag ammoMap = root.contains(NBT_MODE_AMMO) ? root.getCompound(NBT_MODE_AMMO) : new CompoundTag();
                ammoMap.putInt(curPoolKey, savedCurAmmo);
                root.put(NBT_MODE_AMMO, ammoMap);
            });
        }

        gun.setGunId(stack, spec.nextId);
        gun.setBulletInBarrel(stack, false);

        if (spec.saveModeAmmo) {
            CompoundTag curRoot = com.example.taczmeshloader.util.TmlItemData.getTag(stack);
            CompoundTag ammoMap = curRoot != null ? curRoot.getCompound(NBT_MODE_AMMO) : new CompoundTag();
            GunExtConfig.ModeSwitchSpec targetSpec = targetExt != null
                    ? (pvePvpAxis ? targetExt.pvePvpSwitch : targetExt.modeSwitch) : null;
            String targetKey = (targetSpec != null && !targetSpec.ammoPoolKey.isEmpty())
                    ? targetSpec.ammoPoolKey : spec.nextId.toString();
            int targetMax = Math.max(0, com.tacz.guns.util.AttachmentDataUtils.getAmmoCountWithAttachment(stack, targetData));
            if (targetExt != null && targetExt.autoRecharge != null) {
                targetMax = Math.max(targetExt.autoRecharge.maxCharges, targetMax);
            }
            int restored = ammoMap.contains(targetKey) ? Math.min(targetMax, Math.max(0, ammoMap.getInt(targetKey))) : targetMax;
            gun.setCurrentAmmoCount(stack, restored);
        }
        com.example.taczmeshloader.util.TmlItemData.updateTag(stack, root -> root.remove(NBT_RECHARGE_TICK));
        if (cfg.killEvolution != null && !cfg.killEvolution.syncModeSwitch) {
            resetKillEvolutionOnStack(stack, cfg.killEvolution);
        }

        List<FireMode> fireModes = targetData.getFireModeSet();
        if (fireModes != null && !fireModes.isEmpty()) {
            gun.setFireMode(stack, fireModes.get(0));
        }
        AttachmentPropertyManager.postChangeEvent(player, stack);

        LAST_SWITCH_TICK.put(player.getUUID(), nowTick);
        player.getInventory().setChanged();
        player.inventoryMenu.broadcastChanges();
        GunExtNetwork.sendModeSwitchConfirm(player, spec.nextId);

        if (spec.sound != null) {
            GunExtNetwork.sendNearby(player.serverLevel(), player.getX(), player.getEyeY(), player.getZ(), 24.0,
                    GunExtNetwork.SyncS2CPacket.clientSound(player.getX(), player.getEyeY(), player.getZ(), spec.sound, 1.0f, 1.0f));
        }
        if (!spec.hintKey.isEmpty()) {
            player.displayClientMessage(Component.translatable(spec.hintKey), true);
        }
    }

    // -------------------------------------------------------------------------
    // Client Action Handling (Spinup, Homing Missiles, Gravity Grab)
    // -------------------------------------------------------------------------

    public static void handleClientAction(ServerPlayer player, GunExtNetwork.Action action, int intArg, float floatArg) {
        if (player == null || !player.isAlive() || player.isSpectator()) return;
        ItemStack stack = player.getMainHandItem();
        if (stack.isEmpty() || !(stack.getItem() instanceof IGun gun)) {
            if (action == GunExtNetwork.Action.GRAB_STOP) releaseGrab(player, false);
            return;
        }
        ResourceLocation gunId = gun.getGunId(stack);
        GunExtConfig cfg = GunExtConfig.of(stack);
        if (cfg == null) {
            if (action == GunExtNetwork.Action.GRAB_STOP) releaseGrab(player, false);
            return;
        }
        long nowTick = player.serverLevel().getGameTime();

        switch (action) {
            case SPINUP_START -> {
                if (cfg.minigunSpinup == null) return;
                SpinState st = SPIN_STATES.computeIfAbsent(player.getUUID(), u -> new SpinState());
                if (!gunId.equals(st.gunId)) {
                    st.gunId = gunId;
                    st.progress = 0f;
                }
                st.held = true;
                st.lastKeepAliveTick = nowTick;
            }
            case SPINUP_STOP -> {
                SpinState st = SPIN_STATES.get(player.getUUID());
                if (st != null) st.held = false;
            }
            case MISSILE_FIRE -> {
                if (cfg.homingMissile == null) return;
                handleMissileFire(player, stack, gun, gunId, cfg.homingMissile, intArg, nowTick);
            }
            case GRAB_START -> {
                if (cfg.gravityGrab == null) return;
                if (cfg.gravityGrab.throwOnLmb && ACTIVE_GRABS.containsKey(player.getUUID())) {
                    releaseGrab(player, false);
                } else {
                    handleGrabStart(player, gunId, cfg.gravityGrab, nowTick);
                }
            }
            case GRAB_STOP -> releaseGrab(player, false);
            case GRAB_THROW -> {
                if (cfg.gravityGrab != null && cfg.gravityGrab.throwOnLmb) {
                    throwGrabbedTarget(player);
                }
            }
            case MISSILE_MODE_START -> {
                if (cfg.homingMissile != null) {
                    MISSILE_MODE_PLAYERS.add(player.getUUID());
                    SPIN_STATES.remove(player.getUUID());
                }
            }
            case MISSILE_MODE_STOP -> MISSILE_MODE_PLAYERS.remove(player.getUUID());
            case PVE_PVP_SWITCH -> handlePvePvpSwitch(player);
        }
    }

    public static boolean isSpunUp(@Nullable LivingEntity shooter, @Nullable ItemStack stack) {
        if (!(shooter instanceof ServerPlayer player)) return true;
        GrabSession gs = ACTIVE_GRABS.get(player.getUUID());
        if (gs != null && gs.spec.throwOnLmb) {
            return false;
        }
        Long throwUntil = GRAB_THROW_LOCKOUT_UNTIL.get(player.getUUID());
        if (throwUntil != null) {
            if (player.serverLevel().getGameTime() < throwUntil) return false;
            GRAB_THROW_LOCKOUT_UNTIL.remove(player.getUUID());
        }
        GunExtConfig cfg = GunExtConfig.of(stack);
        if (cfg != null && cfg.homingMissile != null && cfg.homingMissile.toggleMode
                && MISSILE_MODE_PLAYERS.contains(player.getUUID())) {
            return false;
        }
        if (cfg == null || cfg.minigunSpinup == null) return true;
        SpinState st = SPIN_STATES.get(player.getUUID());
        if (st == null) return false;
        if (!(stack.getItem() instanceof IGun gun) || !gun.getGunId(stack).equals(st.gunId)) return false;
        return st.progress >= 0.90f;
    }

    // -------------------------------------------------------------------------
    // Homing Micro-Missiles (tml_homing_missile)
    // -------------------------------------------------------------------------

    private static MissilePoolState getMissilePool(ServerPlayer player, ResourceLocation gunId,
                                                   GunExtConfig.HomingMissileSpec spec) {
        Map<ResourceLocation, MissilePoolState> map = MISSILE_POOLS.computeIfAbsent(
                player.getUUID(), u -> new ConcurrentHashMap<>());
        return map.computeIfAbsent(gunId, id -> {
            MissilePoolState st = new MissilePoolState();
            st.charges = spec.maxMissiles;
            st.maxCap = spec.maxMissiles;
            st.accumTicks = 0;
            st.lastFireTick = -100L;
            return st;
        });
    }

    private static void handleMissileFire(ServerPlayer player, ItemStack stack, IGun gun,
                                          ResourceLocation gunId, GunExtConfig.HomingMissileSpec spec,
                                          int targetEntityId, long nowTick) {
        ServerLevel sl = player.serverLevel();
        MissilePoolState pool = getMissilePool(player, gunId, spec);
        if ((nowTick - pool.lastFireTick) < spec.fireIntervalTicks) return;
        if (pool.charges <= 0) {
            if (!spec.hintEmptyKey.isEmpty()) {
                player.displayClientMessage(Component.translatable(spec.hintEmptyKey), true);
            }
            GunExtNetwork.sendToPlayer(player, GunExtNetwork.SyncS2CPacket.missileState(
                    gunId, pool.charges, spec.maxMissiles, pool.accumTicks, spec.rechargeTicks));
            return;
        }

        CommonGunIndex gunIdx = TimelessAPI.getCommonGunIndex(gunId).orElse(null);
        if (gunIdx == null) return;
        GunData gunData = gunIdx.getGunData();
        BulletData bulletData = gunData.getBulletData();
        if (bulletData == null) return;

        int resolvedTargetId = -1;
        Entity cand = sl.getEntity(targetEntityId);
        if (cand instanceof LivingEntity le && le.isAlive() && !(le instanceof ArmorStand) && le != player) {
            double maxR = spec.lockRange + 6.0;
            if (le.distanceToSqr(player) <= maxR * maxR) {
                resolvedTargetId = le.getId();
            }
        }
        if (resolvedTargetId < 0) {
            LivingEntity autoTarget = findBestConeTarget(player, spec.lockRange, spec.lockAngleDeg);
            if (autoTarget != null) resolvedTargetId = autoTarget.getId();
        }
        if (resolvedTargetId < 0) return;

        IGunOperator op = IGunOperator.fromLivingEntity(player);
        if (op.getCacheProperty() == null) {
            op.initialData();
        }

        EntityKineticBullet missile = new EntityKineticBullet(
                sl, player, stack, gunData.getAmmoId(), gunId, gun.getGunDisplayId(stack), true, gunData, bulletData);
        if ((Object) missile instanceof ChargeBulletAccessor acc) {
            acc.tml$setSpeed(spec.speed);
            acc.tml$setGravity(0.0f);
            acc.tml$setPierce(1);
            acc.tml$setExplosion(false);
            acc.tml$setIgniteEntity(false);
            acc.tml$setIgniteBlock(false);
            acc.tml$setIsTracerAmmo(true);
            acc.tml$setLife(115);
        }
        GunExtBulletData data = GunExtBulletData.forHomingMissile(spec, resolvedTargetId);
        if ((Object) missile instanceof GunExtBulletAccess access) {
            access.tml$setGunExtBulletData(data);
        }

        // Launch along alternating salvo loft arcs so homing missiles visibly fan out and curve onto target
        Vec3 eyes = player.getEyePosition();
        Vec3 look = player.getLookAngle().normalize();
        Vec3 right = look.cross(new Vec3(0, 1, 0));
        if (right.lengthSqr() < 1e-4) right = new Vec3(1, 0, 0);
        else right = right.normalize();
        Vec3 up = right.cross(look).normalize();
        Vec3 spawnPos = eyes.add(look.scale(0.65)).add(right.scale(0.24)).add(up.scale(-0.06));

        Entity targetEnt = sl.getEntity(resolvedTargetId);
        double targetDist = targetEnt != null ? targetEnt.getBoundingBox().getCenter().distanceTo(spawnPos) : 16.0;
        int salvoIdx = MISSILE_SALVO_INDEX.merge(player.getUUID(), 1, Integer::sum) - 1;

        GunExtHomingPhysics.LaunchResult probe = GunExtHomingPhysics.computeLaunchVelocity(
                look.x, look.y, look.z, targetDist, spec.speed, salvoIdx, 1.0f);
        Vec3 probeDir = new Vec3(probe.vx, probe.vy, probe.vz);
        float clearanceScale = 1.0f;
        if (probeDir.lengthSqr() > 1e-6) {
            BlockHitResult clearHit = sl.clip(new ClipContext(
                    spawnPos, spawnPos.add(probeDir.normalize().scale(3.0)),
                    ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
            if (clearHit.getType() != HitResult.Type.MISS) {
                double hitDist = clearHit.getLocation().distanceTo(spawnPos);
                clearanceScale = (float) Math.max(0.25, Math.min(1.0, (hitDist - 0.5) / 2.5));
            }
        }

        GunExtHomingPhysics.LaunchResult lr = GunExtHomingPhysics.computeLaunchVelocity(
                look.x, look.y, look.z, targetDist, spec.speed, salvoIdx, clearanceScale);
        missile.setPos(spawnPos.x, spawnPos.y, spawnPos.z);
        missile.setCameraXRot(player.getXRot());
        missile.setCameraYRot(player.getYRot());
        missile.setDeltaMovement(lr.vx, lr.vy, lr.vz);
        sl.addFreshEntity(missile);

        pool.charges = Math.max(0, pool.charges - 1);
        pool.lastFireTick = nowTick;

        if (spec.soundFire != null) {
            GunExtNetwork.sendNearby(sl, player.getX(), player.getEyeY(), player.getZ(), 48.0,
                    GunExtNetwork.SyncS2CPacket.clientSound(player.getX(), player.getEyeY(), player.getZ(),
                            spec.soundFire, 1.05f, 0.96f + sl.random.nextFloat() * 0.08f));
        }
        GunExtNetwork.sendToPlayer(player, GunExtNetwork.SyncS2CPacket.missileState(
                gunId, pool.charges, spec.maxMissiles, pool.accumTicks, spec.rechargeTicks));
    }

    @Nullable
    private static LivingEntity findBestConeTarget(ServerPlayer player, float range, float maxAngleDeg) {
        Vec3 eyes = player.getEyePosition();
        Vec3 look = player.getLookAngle().normalize();
        double cosMin = Math.cos(Math.toRadians(maxAngleDeg));
        AABB box = player.getBoundingBox().inflate(range);
        LivingEntity best = null;
        double bestScore = -1.0;
        for (LivingEntity le : player.level().getEntitiesOfClass(LivingEntity.class, box)) {
            if (le == player || !le.isAlive() || le instanceof ArmorStand || le instanceof Player) continue;
            Vec3 center = le.getBoundingBox().getCenter();
            Vec3 to = center.subtract(eyes);
            double dist = to.length();
            if (dist < 0.5 || dist > range) continue;
            double dot = to.scale(1.0 / dist).dot(look);
            if (dot < cosMin) continue;
            BlockHitResult blockHit = player.level().clip(new ClipContext(
                    eyes, center, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
            if (blockHit.getType() != HitResult.Type.MISS
                    && blockHit.getLocation().distanceToSqr(eyes) < dist * dist - 0.5) {
                continue;
            }
            if (dot > bestScore) {
                bestScore = dot;
                best = le;
            }
        }
        return best;
    }

    // -------------------------------------------------------------------------
    // Chain Lightning Passive (tml_chain_lightning)
    // -------------------------------------------------------------------------

    private static Vec3 computeMuzzleWorldPos(Entity owner) {
        Vec3 eyes = owner.getEyePosition();
        Vec3 look = owner.getLookAngle().normalize();
        Vec3 right = look.cross(new Vec3(0, 1, 0));
        right = right.lengthSqr() > 1e-4 ? right.normalize() : new Vec3(1, 0, 0);
        Vec3 up = right.cross(look).normalize();
        return eyes.add(look.scale(1.15)).add(right.scale(0.28)).add(up.scale(-0.24));
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onServerGunFire(GunFireEvent event) {
        if (event == null || event.isCanceled() || !event.getLogicalSide().isServer()) return;
        LivingEntity shooter = event.getShooter();
        ItemStack stack = event.getGunItemStack();
        if (shooter == null || stack == null || stack.isEmpty() || !(shooter.level() instanceof ServerLevel sl)) return;
        if (shooter instanceof ServerPlayer sp && MISSILE_MODE_PLAYERS.contains(sp.getUUID())) return;

        GunExtConfig cfg = GunExtConfig.of(stack);
        if (cfg == null) return;

        if (cfg.weakpointCombo != null && shooter instanceof ServerPlayer sp && stack.getItem() instanceof IGun gun) {
            ResourceLocation gunId = gun.getGunId(stack);
            GunExtConfig.WeakpointComboSpec wc = cfg.weakpointCombo;
            float aimProg = getServerAimProgress(sp);
            boolean isAds = !wc.requireAds || aimProg >= wc.adsThreshold;
            int effMax = wc.resolveMaxCombo(extractSkinId(stack, wc.skinNbtKey));
            if (!isAds) {
                CURRENT_WEAKPOINT_SHOT.remove(sp.getUUID());
                if (wc.resetOnHipfire) {
                    clearWeakpointCombo(sp, gunId, wc, effMax);
                }
            } else {
                CURRENT_WEAKPOINT_SHOT.put(sp.getUUID(),
                        new WeakpointShotGroup(sp.getUUID(), gunId, sl.getGameTime(), wc, effMax));
            }
        }

        if (cfg.chainLightning == null || !cfg.chainLightning.directBeam) return;
        GunExtConfig.ChainLightningSpec spec = cfg.chainLightning;

        Vec3 eyes = shooter.getEyePosition();
        Vec3 look = shooter.getLookAngle().normalize();
        double maxDist = 48.0;
        Vec3 endPos = eyes.add(look.scale(maxDist));

        BlockHitResult blockHit = sl.clip(new ClipContext(
                eyes, endPos, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, shooter));
        if (blockHit.getType() != HitResult.Type.MISS) {
            endPos = blockHit.getLocation();
        }
        AABB box = shooter.getBoundingBox().expandTowards(look.scale(maxDist)).inflate(1.0);
        EntityHitResult entityHit = ProjectileUtil.getEntityHitResult(
                sl, shooter, eyes, endPos, box,
                e -> e instanceof LivingEntity && e.isAlive() && !e.isSpectator()
                        && e.isPickable() && !(e instanceof ArmorStand) && e != shooter);
        if (entityHit != null && entityHit.getEntity() instanceof LivingEntity target) {
            endPos = target.getBoundingBox().getCenter();
        }

        GunExtNetwork.sendNearby(sl, endPos.x, endPos.y, endPos.z, 64.0,
                GunExtNetwork.SyncS2CPacket.chainLightning(
                        List.of(computeMuzzleWorldPos(shooter), endPos),
                        spec.beamColor[0], spec.beamColor[1], spec.beamColor[2],
                        spec.beamWidth, spec.beamDurationTicks, null,
                        shooter.getId(), true));
    }

    public static void triggerDirectLightningBeam(ServerLevel sl, EntityKineticBullet bullet, Vec3 hitPos) {
        // Direct shot beam is handled per fire in onServerGunFire when chainLightning.directBeam is enabled.
    }

    public static void triggerChainLightning(ServerLevel sl, EntityKineticBullet bullet,
                                             LivingEntity firstTarget, float baseDamage) {
        if (IN_CHAIN_LIGHTNING.get()) return;
        if (sl == null || bullet == null || firstTarget == null) return;
        ResourceLocation gunId = bullet.getGunId();
        GunExtConfig cfg = GunExtConfig.ofGunId(gunId);
        if (cfg == null || cfg.chainLightning == null) return;
        GunExtConfig.ChainLightningSpec spec = cfg.chainLightning;

        if (firstTarget instanceof ArmorStand) return;
        if (spec.nonPlayerOnly && firstTarget instanceof Player) return;

        Entity owner = bullet.getOwner();
        UUID ownerKey = owner != null ? owner.getUUID() : bullet.getUUID();
        long nowTick = sl.getGameTime();
        Long last = LAST_CHAIN_TICK.get(ownerKey);
        if (last != null && nowTick >= last && (nowTick - last) < spec.cooldownTicks) {
            return;
        }

        IN_CHAIN_LIGHTNING.set(Boolean.TRUE);
        try {
            List<Vec3> arcPoints = new ArrayList<>(spec.maxChains + 2);
            Set<Integer> visited = new HashSet<>();
            visited.add(firstTarget.getId());
            if (owner != null) {
                visited.add(owner.getId());
            }

            Vec3 curPos = firstTarget.getBoundingBox().getCenter();
            arcPoints.add(curPos);

            float currentDmg = Math.max(0.5f, baseDamage) * spec.damageRatio;
            double rSq = (double) spec.chainRadius * spec.chainRadius;

            for (int hop = 0; hop < spec.maxChains; hop++) {
                AABB search = new AABB(curPos, curPos).inflate(spec.chainRadius);
                LivingEntity nearest = null;
                double bestD2 = rSq;
                for (LivingEntity cand : sl.getEntitiesOfClass(LivingEntity.class, search)) {
                    if (visited.contains(cand.getId()) || !cand.isAlive() || cand instanceof ArmorStand) continue;
                    if (spec.nonPlayerOnly && cand instanceof Player) continue;
                    if (owner != null && cand.isAlliedTo(owner)) continue;
                    double d2 = cand.getBoundingBox().getCenter().distanceToSqr(curPos);
                    if (d2 <= bestD2) {
                        bestD2 = d2;
                        nearest = cand;
                    }
                }
                if (nearest == null) break;
                visited.add(nearest.getId());

                nearest.hurt(sl.damageSources().indirectMagic(bullet, owner), currentDmg);
                Vec3 nextPos = nearest.getBoundingBox().getCenter();
                arcPoints.add(nextPos);
                curPos = nextPos;
                currentDmg *= spec.decay;
            }

            if (arcPoints.size() >= 2) {
                LAST_CHAIN_TICK.put(ownerKey, nowTick);
                Vec3 p0 = arcPoints.get(0);
                GunExtNetwork.sendNearby(sl, p0.x, p0.y, p0.z, 64.0,
                        GunExtNetwork.SyncS2CPacket.chainLightning(
                                arcPoints,
                                spec.beamColor[0], spec.beamColor[1], spec.beamColor[2],
                                spec.beamWidth, spec.beamDurationTicks, spec.sound,
                                owner != null ? owner.getId() : -1, false));
            }
        } finally {
            IN_CHAIN_LIGHTNING.set(Boolean.FALSE);
        }
    }

    // -------------------------------------------------------------------------
    // Non-lethal Gravity Grab (tml_gravity_grab)
    // -------------------------------------------------------------------------

    private static void handleGrabStart(ServerPlayer player, ResourceLocation gunId,
                                        GunExtConfig.GravityGrabSpec spec, long nowTick) {
        releaseGrab(player, false);
        Long cdEnd = LAST_GRAB_COOLDOWN_TICK.get(player.getUUID());
        if (cdEnd != null && nowTick < cdEnd) {
            GunExtNetwork.sendToPlayer(player, GunExtNetwork.SyncS2CPacket.grabState(
                    player.getId(), -1, false, spec.beamColor[0], spec.beamColor[1], spec.beamColor[2]));
            return;
        }

        Vec3 eyes = player.getEyePosition();
        Vec3 look = player.getLookAngle().normalize();
        Vec3 end = eyes.add(look.scale(spec.range));

        BlockHitResult blockHit = player.level().clip(new ClipContext(
                eyes, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        if (blockHit.getType() != HitResult.Type.MISS) {
            end = blockHit.getLocation();
        }

        AABB searchBox = player.getBoundingBox().expandTowards(look.scale(spec.range)).inflate(1.2);
        EntityHitResult entityHit = ProjectileUtil.getEntityHitResult(
                player.level(), player, eyes, end, searchBox,
                e -> e instanceof LivingEntity && !e.isSpectator() && e.isPickable());

        if (entityHit == null || !(entityHit.getEntity() instanceof LivingEntity target)) {
            if (!spec.noTargetHintKey.isEmpty()) {
                player.displayClientMessage(Component.translatable(spec.noTargetHintKey), true);
            }
            GunExtNetwork.sendToPlayer(player, GunExtNetwork.SyncS2CPacket.grabState(
                    player.getId(), -1, false, spec.beamColor[0], spec.beamColor[1], spec.beamColor[2]));
            return;
        }

        boolean isBoss = spec.excludeBoss && (
                target.getType().is(BOSS_TAG)
                        || !target.canChangeDimensions(target.level(), target.level())
                        || target.getMaxHealth() > spec.maxHealth
        );
        boolean invalidTarget = !target.isAlive()
                || target instanceof Player
                || target instanceof ArmorStand
                || isBoss
                || target.getBbWidth() > spec.maxWidth
                || target.getBbHeight() > spec.maxHeight;

        if (invalidTarget) {
            if (!spec.tooLargeHintKey.isEmpty()) {
                player.displayClientMessage(Component.translatable(spec.tooLargeHintKey), true);
            }
            GunExtNetwork.sendToPlayer(player, GunExtNetwork.SyncS2CPacket.grabState(
                    player.getId(), -1, false, spec.beamColor[0], spec.beamColor[1], spec.beamColor[2]));
            return;
        }

        Vec3 startPos = target.position();
        GrabSession session = new GrabSession(
                player.getUUID(), gunId, target.getId(), target.isNoGravity(), nowTick, startPos, spec);
        ACTIVE_GRABS.put(player.getUUID(), session);
        ACTIVE_GRABBED_ENTITIES.put(target.getId(), player.getUUID());
        target.setNoGravity(true);
        target.fallDistance = 0f;
        target.setDeltaMovement(Vec3.ZERO);
        target.hurtMarked = false;
        suppressGrabbedEntityAi(target);
        ServerLevel sl = player.serverLevel();
        sl.getChunkSource().broadcast(target, new ClientboundSetEntityMotionPacket(target.getId(), Vec3.ZERO));

        GunExtNetwork.sendNearby(sl, player.getX(), player.getEyeY(), player.getZ(), 48.0,
                GunExtNetwork.SyncS2CPacket.grabState(
                        player.getId(), target.getId(), true,
                        spec.beamColor[0], spec.beamColor[1], spec.beamColor[2], 1, spec.pullTicks));
        if (spec.soundPull != null) {
            GunExtNetwork.sendNearby(sl, player.getX(), player.getEyeY(), player.getZ(), 32.0,
                    GunExtNetwork.SyncS2CPacket.clientSound(player.getX(), player.getEyeY(), player.getZ(),
                            spec.soundPull, 0.95f, 1.0f));
        }
    }

    private static void suppressGrabbedEntityAi(LivingEntity le) {
        if (le instanceof Mob mob) {
            mob.getNavigation().stop();
            mob.setTarget(null);
            try {
                if (mob.getBrain().hasMemoryValue(MemoryModuleType.ATTACK_TARGET)) {
                    mob.getBrain().eraseMemory(MemoryModuleType.ATTACK_TARGET);
                }
            } catch (Throwable ignored) {}
        }
        if (le instanceof Creeper creeper) {
            creeper.setSwellDir(-1);
        }
    }

    private static boolean isSpotClear(ServerLevel sl, LivingEntity le, Vec3 footPos) {
        AABB bb = le.getDimensions(le.getPose()).makeBoundingBox(footPos.x, footPos.y, footPos.z);
        return sl.noCollision(le, bb);
    }

    private static Vec3 computeSafeHoldFoot(ServerLevel sl, ServerPlayer player, LivingEntity le,
                                            float holdDist, Vec3 fallbackPos) {
        Vec3 eyes = player.getEyePosition();
        Vec3 look = player.getLookAngle().normalize();
        double minDist = Math.max(1.35, 0.5 * (player.getBbWidth() + le.getBbWidth()) + 0.40);
        double targetDist = Math.max(minDist, holdDist);

        BlockHitResult wallHit = sl.clip(new ClipContext(
                eyes, eyes.add(look.scale(targetDist)), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, le));
        if (wallHit.getType() != HitResult.Type.MISS) {
            double hitDist = wallHit.getLocation().distanceTo(eyes);
            targetDist = Math.max(minDist, hitDist - le.getBbWidth() * 0.5 - 0.25);
        }

        double halfH = le.getBbHeight() * 0.5;
        Vec3 baseFoot = eyes.add(look.scale(targetDist)).subtract(0.0, halfH, 0.0);
        if (isSpotClear(sl, le, baseFoot)) {
            return baseFoot;
        }
        for (double dy : new double[]{0.25, 0.50, 0.85, 1.20}) {
            Vec3 cand = new Vec3(baseFoot.x, baseFoot.y + dy, baseFoot.z);
            if (isSpotClear(sl, le, cand)) {
                return cand;
            }
        }
        for (double step : new double[]{0.35, 0.70, 1.05}) {
            double d = Math.max(minDist, targetDist - step);
            Vec3 retracted = eyes.add(look.scale(d)).subtract(0.0, halfH, 0.0);
            if (isSpotClear(sl, le, retracted)) {
                return retracted;
            }
            Vec3 lifted = new Vec3(retracted.x, retracted.y + 0.35, retracted.z);
            if (isSpotClear(sl, le, lifted)) {
                return lifted;
            }
        }
        double maxKeep = Math.max(holdDist + 2.5, 6.0);
        if (fallbackPos != null && fallbackPos.distanceToSqr(player.position()) <= maxKeep * maxKeep
                && isSpotClear(sl, le, fallbackPos)) {
            return fallbackPos;
        }
        return new Vec3(baseFoot.x, Math.max(baseFoot.y, player.getY()), baseFoot.z);
    }

    public static void releaseGrab(@Nullable ServerPlayer player, boolean silent) {
        if (player == null) return;
        GrabSession session = ACTIVE_GRABS.remove(player.getUUID());
        if (session == null) return;
        ACTIVE_GRABBED_ENTITIES.remove(session.targetEntityId, player.getUUID());
        ServerLevel sl = player.serverLevel();
        Entity ent = sl.getEntity(session.targetEntityId);
        if (ent != null) {
            ent.setNoGravity(session.origNoGravity);
            ent.setDeltaMovement(Vec3.ZERO);
            ent.hurtMarked = true;
            ent.fallDistance = 0f;
        }
        LAST_GRAB_COOLDOWN_TICK.put(player.getUUID(), sl.getGameTime() + session.spec.cooldownTicks);
        GunExtNetwork.sendNearby(sl, player.getX(), player.getEyeY(), player.getZ(), 48.0,
                GunExtNetwork.SyncS2CPacket.grabState(
                        player.getId(), -1, false,
                        session.spec.beamColor[0], session.spec.beamColor[1], session.spec.beamColor[2]));
        if (!silent && session.spec.soundRelease != null) {
            GunExtNetwork.sendNearby(sl, player.getX(), player.getEyeY(), player.getZ(), 24.0,
                    GunExtNetwork.SyncS2CPacket.clientSound(player.getX(), player.getEyeY(), player.getZ(),
                            session.spec.soundRelease, 0.85f, 1.0f));
        }
    }

    private static void tickGrabSession(ServerPlayer player, long nowTick) {
        GrabSession session = ACTIVE_GRABS.get(player.getUUID());
        if (session == null) return;
        ItemStack held = player.getMainHandItem();
        if (!player.isAlive() || player.isSpectator()
                || !(held.getItem() instanceof IGun gun)
                || !session.gunId.equals(gun.getGunId(held))) {
            releaseGrab(player, true);
            return;
        }
        ServerLevel sl = player.serverLevel();
        Entity target = sl.getEntity(session.targetEntityId);
        if (!(target instanceof LivingEntity le) || !le.isAlive() || le.level() != player.level()) {
            releaseGrab(player, true);
            return;
        }

        Vec3 safeFoot = computeSafeHoldFoot(sl, player, le, session.spec.holdDistance, session.lastSafePos);
        float faceYaw = (float) (Math.toDegrees(Math.atan2(
                player.getZ() - le.getZ(), player.getX() - le.getX())) - 90.0);

        if (!session.caught) {
            double maxDistSq = session.spec.maxBreakDistance * session.spec.maxBreakDistance;
            if (le.distanceToSqr(player) > maxDistSq) {
                releaseGrab(player, false);
                return;
            }
            double t = Math.min(1.0, (double) (nowTick - session.startTick + 1L) / (double) Math.max(1, session.spec.pullTicks));
            double ease = t * (2.0 - t);
            Vec3 nextFoot = session.pullStartPos.lerp(safeFoot, ease);
            if (isSpotClear(sl, le, nextFoot)) {
                le.setPos(nextFoot.x, nextFoot.y, nextFoot.z);
                session.lastSafePos = nextFoot;
            } else {
                Vec3 step = nextFoot.subtract(le.position());
                le.move(MoverType.SELF, step);
                if (le.horizontalCollision) {
                    Vec3 lift = new Vec3(le.getX(), le.getY() + 0.35, le.getZ());
                    if (isSpotClear(sl, le, lift)) {
                        le.setPos(lift.x, lift.y, lift.z);
                    }
                }
                session.lastSafePos = le.position();
            }

            if (t >= 1.0 || le.position().distanceToSqr(safeFoot) <= 0.85 * 0.85) {
                session.caught = true;
                session.catchTick = nowTick;
                session.lastSafePos = safeFoot;
                le.setPos(safeFoot.x, safeFoot.y, safeFoot.z);
                GunExtNetwork.sendNearby(sl, player.getX(), player.getEyeY(), player.getZ(), 48.0,
                        GunExtNetwork.SyncS2CPacket.grabState(
                                player.getId(), le.getId(), true,
                                session.spec.beamColor[0], session.spec.beamColor[1], session.spec.beamColor[2],
                                2, session.spec.maxHoldTicks));
                if (session.spec.soundCatch != null) {
                    GunExtNetwork.sendNearby(sl, player.getX(), player.getEyeY(), player.getZ(), 32.0,
                            GunExtNetwork.SyncS2CPacket.clientSound(player.getX(), player.getEyeY(), player.getZ(),
                                    session.spec.soundCatch, 0.95f, 1.0f));
                }
            }
        } else {
            session.lastSafePos = safeFoot;
            le.setPos(safeFoot.x, safeFoot.y, safeFoot.z);
            if (session.spec.throwOnLmb && session.catchTick >= 0L
                    && (nowTick - session.catchTick) >= session.spec.maxHoldTicks) {
                throwGrabbedTarget(player);
                return;
            }
        }

        le.setNoGravity(true);
        le.fallDistance = 0f;
        le.setDeltaMovement(Vec3.ZERO);
        le.hurtMarked = false;
        le.setYRot(faceYaw);
        le.setYHeadRot(faceYaw);
        le.setYBodyRot(faceYaw);
        suppressGrabbedEntityAi(le);
        sl.getChunkSource().broadcast(le, new ClientboundTeleportEntityPacket(le));
        sl.getChunkSource().broadcast(le, new ClientboundRotateHeadPacket(le, (byte) Mth.floor(faceYaw * 256.0f / 360.0f)));
    }

    public static void throwGrabbedTarget(@Nullable ServerPlayer player) {
        if (player == null) return;
        GrabSession session = ACTIVE_GRABS.remove(player.getUUID());
        if (session == null) return;
        ACTIVE_GRABBED_ENTITIES.remove(session.targetEntityId, player.getUUID());

        ServerLevel sl = player.serverLevel();
        GunExtConfig.GravityGrabSpec spec = session.spec;
        LAST_GRAB_COOLDOWN_TICK.put(player.getUUID(), sl.getGameTime() + spec.cooldownTicks);
        GRAB_THROW_LOCKOUT_UNTIL.put(player.getUUID(), sl.getGameTime() + 10L);

        GunExtNetwork.sendNearby(sl, player.getX(), player.getEyeY(), player.getZ(), 48.0,
                GunExtNetwork.SyncS2CPacket.grabState(
                        player.getId(), -1, false,
                        spec.beamColor[0], spec.beamColor[1], spec.beamColor[2], 3));
        if (spec.soundThrow != null) {
            GunExtNetwork.sendNearby(sl, player.getX(), player.getEyeY(), player.getZ(), 36.0,
                    GunExtNetwork.SyncS2CPacket.clientSound(player.getX(), player.getEyeY(), player.getZ(),
                            spec.soundThrow, 1.0f, 1.0f));
        }

        Vec3 eyes = player.getEyePosition();
        Vec3 look = player.getLookAngle().normalize();
        Vec3 beamEnd = eyes.add(look.scale(spec.throwLineRange));
        BlockHitResult bh = sl.clip(new ClipContext(eyes, beamEnd, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        if (bh.getType() != HitResult.Type.MISS) {
            beamEnd = bh.getLocation();
        }
        double beamLen = beamEnd.distanceTo(eyes);

        GunExtNetwork.sendNearby(sl, player.getX(), player.getEyeY(), player.getZ(), 64.0,
                GunExtNetwork.SyncS2CPacket.chainLightning(
                        List.of(computeMuzzleWorldPos(player), beamEnd),
                        spec.beamColor[0], spec.beamColor[1], spec.beamColor[2],
                        0.11f, 6, null, player.getId(), true));

        if (spec.throwLineDamage > 0f && beamLen > 0.5) {
            AABB lineBox = player.getBoundingBox().expandTowards(look.scale(beamLen)).inflate(2.5);
            for (LivingEntity cand : sl.getEntitiesOfClass(LivingEntity.class, lineBox)) {
                if (cand == player || !cand.isAlive() || cand instanceof ArmorStand || cand instanceof Player) continue;
                if (cand.isAlliedTo(player) || cand.getId() == session.targetEntityId) continue;
                Vec3 to = cand.getBoundingBox().getCenter().subtract(eyes);
                double proj = to.dot(look);
                if (proj < 0.0 || proj > beamLen) continue;
                double perpSq = to.subtract(look.scale(proj)).lengthSqr();
                if (perpSq <= 1.8 * 1.8) {
                    cand.hurt(sl.damageSources().indirectMagic(player, player), spec.throwLineDamage);
                }
            }
        }

        Entity ent = sl.getEntity(session.targetEntityId);
        if (ent instanceof LivingEntity le && le.isAlive()) {
            Vec3 launchVel = look.scale(spec.throwSpeed).add(0.0, 0.08, 0.0);
            le.setNoGravity(true);
            le.fallDistance = 0f;
            le.horizontalCollision = false;
            le.verticalCollision = false;
            le.setDeltaMovement(launchVel);
            le.hurtMarked = true;
            THROWN_MOBS.put(le.getId(), new ThrownMob(
                    le.getId(), player.getUUID(), sl.dimension(), launchVel, 28, session.origNoGravity, spec));
        }
    }

    private static int packRgb(float[] c) {
        int r = Math.max(0, Math.min(255, Math.round(c[0] * 255f)));
        int g = Math.max(0, Math.min(255, Math.round(c[1] * 255f)));
        int b = Math.max(0, Math.min(255, Math.round(c[2] * 255f)));
        return (r << 16) | (g << 8) | b;
    }

    // -------------------------------------------------------------------------
    // Non-destructive Explosion & Tick Loops
    // -------------------------------------------------------------------------

    public static void detonateNonDestructive(ServerLevel sl, @Nullable EntityKineticBullet bullet, Vec3 pos,
                                              float damage, float radius, float knockback,
                                              boolean breakBlocks, boolean selfDamage,
                                              int rgbColor, @Nullable ResourceLocation soundExplode,
                                              @Nullable Entity excludeDirectEntity) {
        Entity owner = bullet != null ? bullet.getOwner() : null;
        detonateNonDestructive(sl, bullet, owner, pos, damage, radius, knockback,
                breakBlocks, selfDamage, rgbColor, soundExplode, excludeDirectEntity);
    }

    public static void detonateNonDestructive(ServerLevel sl, @Nullable EntityKineticBullet bullet, @Nullable Entity owner,
                                              Vec3 pos, float damage, float radius, float knockback,
                                              boolean breakBlocks, boolean selfDamage,
                                              int rgbColor, @Nullable ResourceLocation soundExplode,
                                              @Nullable Entity excludeDirectEntity) {
        Entity source = bullet != null ? bullet : owner;
        if (breakBlocks && radius > 0f) {
            sl.explode(source, pos.x, pos.y, pos.z, Math.min(6f, radius), Level.ExplosionInteraction.TNT);
            return;
        }
        if (radius > 0.1f && damage > 0f) {
            AABB box = new AABB(pos, pos).inflate(radius);
            for (LivingEntity le : sl.getEntitiesOfClass(LivingEntity.class, box)) {
                if (!le.isAlive() || le instanceof ArmorStand) continue;
                if (le == excludeDirectEntity) continue;
                if (le == owner && !selfDamage) continue;
                double dist = le.getBoundingBox().getCenter().distanceTo(pos);
                if (dist > radius) continue;
                float falloff = Math.max(0.35f, 1.0f - (float) (dist / radius) * 0.55f);
                float dmg = damage * falloff;
                if (le == owner) dmg *= 0.35f;
                le.hurt(sl.damageSources().explosion(source, owner), dmg);
                if (knockback > 0f && dist > 1e-4) {
                    Vec3 push = le.getBoundingBox().getCenter().subtract(pos).normalize()
                            .scale(knockback * falloff);
                    le.push(push.x, Math.max(0.18 * knockback, push.y + 0.15), push.z);
                    le.hurtMarked = true;
                }
            }
        }
        float r = ((rgbColor >> 16) & 0xFF) / 255f;
        float g = ((rgbColor >> 8) & 0xFF) / 255f;
        float b = (rgbColor & 0xFF) / 255f;
        GunExtNetwork.sendNearby(sl, pos.x, pos.y, pos.z, 64.0,
                GunExtNetwork.SyncS2CPacket.explosionBurst(pos.x, pos.y, pos.z, radius, r, g, b, soundExplode));
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onGrabbedLivingAttack(LivingIncomingDamageEvent event) {
        if (event.getEntity().level().isClientSide()) return;
        DamageSource src = event.getSource();
        if (src != null && (isEntityGrabbedOrThrown(src.getEntity()) || isEntityGrabbedOrThrown(src.getDirectEntity()))) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onGrabbedChangeTarget(LivingChangeTargetEvent event) {
        if (event.getEntity().level().isClientSide()) return;
        if (isEntityGrabbed(event.getEntity()) && event.getNewAboutToBeSetTarget() != null) {
            event.setNewAboutToBeSetTarget(null);
            event.setCanceled(true);
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onGrabbedExplosionStart(ExplosionEvent.Start event) {
        if (event.getLevel().isClientSide()) return;
        Explosion exp = event.getExplosion();
        if (exp != null && (isEntityGrabbedOrThrown(exp.getDirectSourceEntity())
                || isEntityGrabbedOrThrown(exp.getIndirectSourceEntity())
                )) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onEntityJoinLevel(EntityJoinLevelEvent event) {
        if (event.getLevel().isClientSide()) return;
        Entity joined = event.getEntity();
        if ((joined instanceof Projectile proj && isEntityGrabbedOrThrown(proj.getOwner()))
                || (joined instanceof EvokerFangs fangs && isEntityGrabbedOrThrown(fangs.getOwner()))
                || (joined instanceof AreaEffectCloud cloud && isEntityGrabbedOrThrown(cloud.getOwner()))) {
            event.setCanceled(true);
            return;
        }
        if (!(joined instanceof EntityKineticBullet bullet)) return;
        GunExtConfig cfg = GunExtConfig.ofGunId(bullet.getGunId());
        if (cfg != null && cfg.weakpointCombo != null && bullet.getOwner() instanceof ServerPlayer sp) {
            long nowTick = event.getLevel().getGameTime();
            WeakpointShotGroup grp = CURRENT_WEAKPOINT_SHOT.get(sp.getUUID());
            if (grp != null && grp.spawnTick == nowTick && grp.gunId.equals(bullet.getGunId())) {
                grp.liveBullets++;
                WEAKPOINT_BULLETS.put(bullet.getId(), new TrackedWeakpointBullet(grp, true, nowTick));
            } else {
                WEAKPOINT_BULLETS.put(bullet.getId(), new TrackedWeakpointBullet(null, false, nowTick));
            }
        }
        if ((Object) bullet instanceof GunExtBulletAccess access && access.tml$getGunExtBulletData() != null) {
            return;
        }
        if (cfg == null || cfg.projectile == null) return;

        GunExtBulletData data = GunExtBulletData.fromProjectileSpec(cfg.projectile);
        if ((Object) bullet instanceof GunExtBulletAccess access) {
            access.tml$setGunExtBulletData(data);
        }
        if ((Object) bullet instanceof ChargeBulletAccessor acc) {
            if (data.gravityScale == 0.0f) {
                acc.tml$setGravity(0.0f);
            } else if (cfg.projectile.mode == GunExtBulletData.Mode.BOUNCE_GRENADE
                    || cfg.projectile.mode == GunExtBulletData.Mode.RICOCHET) {
                acc.tml$setGravity(0.042f * data.gravityScale);
                if (!data.explodeOnImpact && cfg.projectile.mode == GunExtBulletData.Mode.BOUNCE_GRENADE) {
                    acc.tml$setPierce(Math.max(16, data.bouncesLeft + 8));
                }
            }
            if (cfg.projectile.mode == GunExtBulletData.Mode.RICOCHET) {
                acc.tml$setPierce(Math.max(acc.tml$getPierce(), 32));
            }
            acc.tml$setExplosion(false);
            acc.tml$setIsTracerAmmo(false);
            acc.tml$setLife(Math.max(80, data.fuseTicks + 20));
        }
    }

    @SubscribeEvent
    public static void onPlayerTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;

        ServerLevel sl = player.serverLevel();
        long nowTick = sl.getGameTime();

        // 0. Ensure stacks spawned via commands/kits default UNKNOWN fire mode to index fire_mode[0]
        ItemStack heldInit = player.getMainHandItem();
        if (!heldInit.isEmpty() && heldInit.getItem() instanceof IGun heldGun
                && heldGun.getFireMode(heldInit) == FireMode.UNKNOWN) {
            TimelessAPI.getCommonGunIndex(heldGun.getGunId(heldInit)).ifPresent(idx -> {
                List<FireMode> modes = idx.getGunData().getFireModeSet();
                if (modes != null && !modes.isEmpty()) {
                    heldGun.setFireMode(heldInit, modes.get(0));
                }
            });
        }

        // 1. Minigun spinup state evolution
        SpinState spin = SPIN_STATES.get(player.getUUID());
        if (spin != null) {
            ItemStack main = player.getMainHandItem();
            GunExtConfig mCfg = GunExtConfig.of(main);
            if (mCfg != null && mCfg.minigunSpinup != null && main.getItem() instanceof IGun gun
                    && gun.getGunId(main).equals(spin.gunId)) {
                GunExtConfig.MinigunSpinupSpec sSpec = mCfg.minigunSpinup;
                if (spin.held) {
                    spin.progress = Math.min(1.0f, spin.progress + (1.0f / sSpec.spinupTicks));
                } else {
                    spin.progress = Math.max(0.0f, spin.progress - (1.0f / sSpec.spindownTicks));
                }
            } else {
                SPIN_STATES.remove(player.getUUID());
            }
        }

        // 2. Clear toggle missile mode if player switched away from a missile weapon
        if (MISSILE_MODE_PLAYERS.contains(player.getUUID())) {
            GunExtConfig heldCfg = GunExtConfig.of(player.getMainHandItem());
            if (heldCfg == null || heldCfg.homingMissile == null) {
                MISSILE_MODE_PLAYERS.remove(player.getUUID());
            }
        }

        // 3. Gravity grab active hold update
        if (ACTIVE_GRABS.containsKey(player.getUUID())) {
            tickGrabSession(player, nowTick);
        }

        // 3. Auto-recharge weapons (tml_auto_recharge)
        if (player.isAlive() && !player.isSpectator()) {
            tickAutoRecharge(player, sl);
        }

        // 4. Homing missile pools recharge & HUD sync
        tickMissilePools(player, nowTick);

        // 5. Optional kill-evolution idle decay (sampled once per second per player)
        if ((nowTick % 20L) == 0L && player.isAlive()) {
            tickKillEvolutionDecay(player, nowTick);
        }

        // 6. Weakpoint combo timeout & stale bullet tracker cleanup
        if ((nowTick % 10L) == 0L) {
            tickWeakpointComboExpiry(player, nowTick);
        }
    }

    // -------------------------------------------------------------------------
    // Weakpoint Detection & Combo Damage Stacking (tml_weakpoint_combo)
    // -------------------------------------------------------------------------

    private static float getServerAimProgress(LivingEntity entity) {
        try {
            return IGunOperator.fromLivingEntity(entity).getSynAimingProgress();
        } catch (Throwable ignored) {
            return 0f;
        }
    }

    private static String extractSkinId(@Nullable ItemStack stack, String key) {
        if (stack == null || stack.isEmpty() || key == null || key.isEmpty()) return "";
        CompoundTag tag = com.example.taczmeshloader.util.TmlItemData.getTag(stack);
        return (tag != null && tag.contains(key, 8)) ? tag.getString(key) : "";
    }

    private static int resolveHeldWeakpointMaxCombo(ServerPlayer player, ResourceLocation gunId,
                                                    GunExtConfig.WeakpointComboSpec spec) {
        ItemStack main = player.getMainHandItem();
        if (!main.isEmpty() && main.getItem() instanceof IGun gun && gunId.equals(gun.getGunId(main))) {
            return spec.resolveMaxCombo(extractSkinId(main, spec.skinNbtKey));
        }
        return spec.maxCombo;
    }

    private static void clearWeakpointCombo(ServerPlayer player, ResourceLocation gunId,
                                            GunExtConfig.WeakpointComboSpec spec, int effectiveMax) {
        Map<ResourceLocation, WeakpointComboState> byGun = WEAKPOINT_COMBOS.get(player.getUUID());
        if (byGun == null) return;
        WeakpointComboState st = byGun.remove(gunId);
        if (st != null && st.combo > 0) {
            GunExtNetwork.sendToPlayer(player, GunExtNetwork.SyncS2CPacket.weakpointComboState(
                    gunId, 0, Math.max(1, effectiveMax), 0, spec.comboDurationTicks, false));
        }
    }

    private static void tickWeakpointComboExpiry(ServerPlayer player, long nowTick) {
        Map<ResourceLocation, WeakpointComboState> byGun = WEAKPOINT_COMBOS.get(player.getUUID());
        if (byGun != null && !byGun.isEmpty()) {
            Iterator<Map.Entry<ResourceLocation, WeakpointComboState>> it = byGun.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<ResourceLocation, WeakpointComboState> e = it.next();
                WeakpointComboState st = e.getValue();
                if (st.combo <= 0 || nowTick >= st.expireTick) {
                    it.remove();
                    GunExtConfig cfg = GunExtConfig.ofGunId(e.getKey());
                    int dur = (cfg != null && cfg.weakpointCombo != null) ? cfg.weakpointCombo.comboDurationTicks : 400;
                    GunExtNetwork.sendToPlayer(player, GunExtNetwork.SyncS2CPacket.weakpointComboState(
                            e.getKey(), 0, Math.max(1, st.maxCombo), 0, dur, false));
                }
            }
        }
        if (!WEAKPOINT_BULLETS.isEmpty() && (nowTick % 100L) == 0L) {
            WEAKPOINT_BULLETS.entrySet().removeIf(en -> (nowTick - en.getValue().spawnTick) > 240L);
        }
    }

    @SubscribeEvent
    public static void onEntityLeaveLevel(EntityLeaveLevelEvent event) {
        if (event.getLevel().isClientSide() || !(event.getEntity() instanceof EntityKineticBullet bullet)) return;
        TrackedWeakpointBullet tb = WEAKPOINT_BULLETS.remove(bullet.getId());
        if (tb == null || tb.shotGroup == null) return;
        WeakpointShotGroup grp = tb.shotGroup;
        grp.liveBullets = Math.max(0, grp.liveBullets - 1);
        Entity.RemovalReason reason = bullet.getRemovalReason();
        boolean terminated = (reason == Entity.RemovalReason.DISCARDED || reason == Entity.RemovalReason.KILLED);
        if (terminated && grp.liveBullets == 0 && !grp.scoredWeakpoint && !grp.resetTriggered
                && grp.spec.resetOnMiss && event.getLevel() instanceof ServerLevel sl) {
            grp.resetTriggered = true;
            ServerPlayer sp = sl.getServer().getPlayerList().getPlayer(grp.playerUuid);
            if (sp != null) {
                clearWeakpointCombo(sp, grp.gunId, grp.spec, grp.effectiveMax);
            }
        }
    }

    @SubscribeEvent
    public static void onEntityHurtByGunPre(EntityHurtByGunEvent.Pre event) {
        if (event == null || !event.getLogicalSide().isServer()) return;
        ResourceLocation gunId = event.getGunId();
        if (gunId == null) return;
        GunExtConfig cfg = GunExtConfig.ofGunId(gunId);
        if (cfg == null || cfg.weakpointCombo == null) return;
        if (!(event.getAttacker() instanceof ServerPlayer sp)) return;
        Entity hurt = event.getHurtEntity();
        if (hurt == null || hurt instanceof ArmorStand) return;

        GunExtConfig.WeakpointComboSpec spec = cfg.weakpointCombo;
        Entity bulletEnt = event.getBullet();
        TrackedWeakpointBullet tb = bulletEnt != null ? WEAKPOINT_BULLETS.get(bulletEnt.getId()) : null;
        WeakpointShotGroup grp = tb != null ? tb.shotGroup : null;
        int effectiveMax = grp != null ? grp.effectiveMax : resolveHeldWeakpointMaxCombo(sp, gunId, spec);

        boolean wasAds = (tb != null) ? tb.wasAds : (!spec.requireAds || getServerAimProgress(sp) >= spec.adsThreshold);
        if (spec.requireAds && !wasAds) {
            if (spec.resetOnHipfire) {
                clearWeakpointCombo(sp, gunId, spec, effectiveMax);
            }
            return;
        }

        if (spec.nonPlayerOnly && hurt instanceof Player) {
            if (spec.resetOnBodyHit && (grp == null || !grp.scoredWeakpoint)) {
                if (grp != null) grp.resetTriggered = true;
                clearWeakpointCombo(sp, gunId, spec, effectiveMax);
            }
            return;
        }

        boolean bossQualifies = true;
        if (spec.bossOnlyCombo) {
            bossQualifies = (hurt instanceof LivingEntity le) && (
                    le.getType().is(BOSS_TAG)
                            || !le.canChangeDimensions(le.level(), le.level())
                            || le.getMaxHealth() >= spec.highlightMinHealth
            );
        }

        boolean isWeakHit = bossQualifies && (!spec.requireHeadshot || event.isHeadShot());
        if (!isWeakHit) {
            if (spec.resetOnBodyHit && (grp == null || !grp.scoredWeakpoint)) {
                if (grp != null) grp.resetTriggered = true;
                clearWeakpointCombo(sp, gunId, spec, effectiveMax);
            }
            return;
        }

        long nowTick = sp.serverLevel().getGameTime();
        Map<ResourceLocation, WeakpointComboState> byGun =
                WEAKPOINT_COMBOS.computeIfAbsent(sp.getUUID(), k -> new ConcurrentHashMap<>());
        WeakpointComboState st = byGun.computeIfAbsent(gunId, k -> new WeakpointComboState());
        if (nowTick >= st.expireTick) {
            st.combo = 0;
        }
        if (grp == null || !grp.incremented) {
            st.combo = Math.min(effectiveMax, Math.max(0, st.combo) + 1);
            if (grp != null) grp.incremented = true;
        } else {
            st.combo = Math.max(1, Math.min(effectiveMax, st.combo));
        }
        st.maxCombo = effectiveMax;
        st.expireTick = nowTick + spec.comboDurationTicks;
        if (grp != null) {
            grp.scoredWeakpoint = true;
        }

        if (spec.overridesTotalHeadshotMultiplier()) {
            float totalMult = spec.resolveTotalMultiplier(st.combo);
            if (event.isHeadShot()) {
                event.setHeadshotMultiplier(totalMult);
            } else {
                event.setBaseAmount(event.getBaseAmount() * totalMult);
            }
        } else {
            float bonusMult = spec.resolveBonusMultiplier(st.combo);
            if (event.isHeadShot()) {
                event.setHeadshotMultiplier(event.getHeadshotMultiplier() * bonusMult);
            } else {
                event.setBaseAmount(event.getBaseAmount() * bonusMult);
            }
        }

        GunExtNetwork.sendToPlayer(sp, GunExtNetwork.SyncS2CPacket.weakpointComboState(
                gunId, st.combo, effectiveMax, spec.comboDurationTicks, spec.comboDurationTicks, true));
    }

    @SubscribeEvent
    public static void onLevelTick(LevelTickEvent.Post event) {
        if (event.getLevel().isClientSide() || THROWN_MOBS.isEmpty()) return;
        if (!(event.getLevel() instanceof ServerLevel sl)) return;
        ResourceKey<Level> dim = sl.dimension();
        Iterator<Map.Entry<Integer, ThrownMob>> it = THROWN_MOBS.entrySet().iterator();
        while (it.hasNext()) {
            ThrownMob tm = it.next().getValue();
            if (!tm.dim.equals(dim)) continue;
            Entity ent = sl.getEntity(tm.entityId);
            if (!(ent instanceof LivingEntity le) || !le.isAlive()) {
                it.remove();
                continue;
            }
            tm.remainingTicks--;
            Vec3 center = le.getBoundingBox().getCenter();
            BlockHitResult blockHit = sl.clip(new ClipContext(
                    center, center.add(tm.vel), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, le));
            boolean hitBlock = blockHit.getType() != HitResult.Type.MISS
                    || (tm.remainingTicks < 27 && (le.horizontalCollision || le.verticalCollision));
            boolean hitMob = false;
            for (LivingEntity cand : sl.getEntitiesOfClass(LivingEntity.class, le.getBoundingBox().inflate(0.55))) {
                if (cand == le || !cand.isAlive() || cand instanceof ArmorStand) continue;
                if (cand.getUUID().equals(tm.ownerUuid)) continue;
                hitMob = true;
                break;
            }
            if (hitBlock || hitMob || tm.remainingTicks <= 0) {
                it.remove();
                le.setNoGravity(tm.origNoGravity);
                le.fallDistance = 0f;
                ServerPlayer owner = sl.getServer().getPlayerList().getPlayer(tm.ownerUuid);
                Vec3 impactPos = hitBlock && blockHit.getType() != HitResult.Type.MISS ? blockHit.getLocation() : center;
                if (tm.spec.throwImpactDamage > 0f) {
                    le.hurt(sl.damageSources().explosion(null, owner), tm.spec.throwImpactDamage);
                }
                detonateNonDestructive(
                        sl, null, owner, impactPos,
                        tm.spec.throwImpactDamage * 0.85f, tm.spec.throwAoeRadius,
                        0.65f, false, false, packRgb(tm.spec.beamColor), tm.spec.soundExplode, le);
            } else {
                tm.vel = tm.vel.add(0.0, -0.025, 0.0);
                le.setDeltaMovement(tm.vel);
                le.hurtMarked = true;
            }
        }
    }

    private static void tickAutoRecharge(ServerPlayer player, ServerLevel sl) {
        boolean reloadingMain = false;
        try {
            reloadingMain = IGunOperator.fromLivingEntity(player).getSynReloadState().getStateType().isReloading();
        } catch (Throwable ignored) {}
        boolean anyChanged = false;
        int invSize = player.getInventory().getContainerSize();
        for (int i = 0; i < invSize; i++) {
            if (i == player.getInventory().selected && reloadingMain) continue;
            ItemStack st = player.getInventory().getItem(i);
            if (st.isEmpty() || !(st.getItem() instanceof IGun gun)) continue;
            GunExtConfig cfg = GunExtConfig.of(st);
            if (cfg == null || cfg.autoRecharge == null) continue;
            GunExtConfig.AutoRechargeSpec spec = cfg.autoRecharge;
            boolean isMain = (i == player.getInventory().selected) || (st == player.getOffhandItem());
            if (!spec.rechargeInInventory && !isMain) continue;

            int cur = gun.getCurrentAmmoCount(st);
            int effectiveMax = GunExtConfig.resolveEffectiveMaxCharges(st, spec);
            CompoundTag curTag = com.example.taczmeshloader.util.TmlItemData.getTag(st);
            if (cur >= effectiveMax) {
                if (curTag != null && curTag.contains(NBT_RECHARGE_TICK)) {
                    com.example.taczmeshloader.util.TmlItemData.updateTag(st, t -> t.remove(NBT_RECHARGE_TICK));
                }
                continue;
            }
            int acc = (curTag != null ? curTag.getInt(NBT_RECHARGE_TICK) : 0) + 1;
            if (acc >= spec.rechargeTicks) {
                com.example.taczmeshloader.util.TmlItemData.updateTag(st, t -> t.putInt(NBT_RECHARGE_TICK, 0));
                gun.setCurrentAmmoCount(st, Math.min(effectiveMax, cur + 1));
                anyChanged = true;
                if (isMain && spec.soundReady != null) {
                    GunExtNetwork.sendToPlayer(player, GunExtNetwork.SyncS2CPacket.clientSound(
                            player.getX(), player.getEyeY(), player.getZ(), spec.soundReady, 0.7f, 1.1f));
                }
            } else {
                int finalAcc = acc;
                com.example.taczmeshloader.util.TmlItemData.updateTag(st, t -> t.putInt(NBT_RECHARGE_TICK, finalAcc));
            }
        }
        if (anyChanged) {
            player.getInventory().setChanged();
            player.inventoryMenu.broadcastChanges();
        }
    }

    @SubscribeEvent
    public static void onGunFinishReload(GunFinishReloadEvent event) {
        if (!event.getLogicalSide().isServer()) return;
        ItemStack st = event.getGunItemStack();
        if (st == null || st.isEmpty() || !(st.getItem() instanceof IGun gun)) return;
        GunExtConfig cfg = GunExtConfig.of(st);
        if (cfg == null || cfg.autoRecharge == null) return;
        int effectiveMax = GunExtConfig.resolveEffectiveMaxCharges(st, cfg.autoRecharge);
        boolean isFull = gun.getCurrentAmmoCount(st) >= effectiveMax;
        com.example.taczmeshloader.util.TmlItemData.updateTag(st, t -> {
            if (isFull) t.remove(NBT_RECHARGE_TICK);
            else t.putInt(NBT_RECHARGE_TICK, 0);
        });
    }

    private static void tickMissilePools(ServerPlayer player, long nowTick) {
        Map<ResourceLocation, MissilePoolState> map = MISSILE_POOLS.get(player.getUUID());
        ItemStack main = player.getMainHandItem();
        ResourceLocation heldMissileId = null;
        GunExtConfig.HomingMissileSpec heldSpec = null;
        if (!main.isEmpty() && main.getItem() instanceof IGun gun) {
            GunExtConfig cfg = GunExtConfig.of(main);
            if (cfg != null && cfg.homingMissile != null) {
                heldMissileId = gun.getGunId(main);
                heldSpec = cfg.homingMissile;
                getMissilePool(player, heldMissileId, heldSpec);
                map = MISSILE_POOLS.get(player.getUUID());
            }
        }

        if (map != null) {
            for (Map.Entry<ResourceLocation, MissilePoolState> e : map.entrySet()) {
                ResourceLocation id = e.getKey();
                MissilePoolState pool = e.getValue();
                GunExtConfig gCfg = GunExtConfig.ofGunId(id);
                if (gCfg == null || gCfg.homingMissile == null) continue;
                GunExtConfig.HomingMissileSpec spec = gCfg.homingMissile;
                if (pool.charges < spec.maxMissiles) {
                    pool.accumTicks++;
                    if (pool.accumTicks >= spec.rechargeTicks) {
                        pool.accumTicks = 0;
                        pool.charges++;
                        if (id.equals(heldMissileId)) {
                            GunExtNetwork.sendToPlayer(player, GunExtNetwork.SyncS2CPacket.missileState(
                                    id, pool.charges, spec.maxMissiles, pool.accumTicks, spec.rechargeTicks));
                        }
                    } else if (id.equals(heldMissileId) && (nowTick % 4) == 0) {
                        GunExtNetwork.sendToPlayer(player, GunExtNetwork.SyncS2CPacket.missileState(
                                id, pool.charges, spec.maxMissiles, pool.accumTicks, spec.rechargeTicks));
                    }
                } else {
                    pool.accumTicks = 0;
                }
            }
        }

        ResourceLocation prev = LAST_MISSILE_WEAPON.get(player.getUUID());
        if (heldMissileId != null && !heldMissileId.equals(prev)) {
            LAST_MISSILE_WEAPON.put(player.getUUID(), heldMissileId);
            MissilePoolState pool = getMissilePool(player, heldMissileId, heldSpec);
            GunExtNetwork.sendToPlayer(player, GunExtNetwork.SyncS2CPacket.missileState(
                    heldMissileId, pool.charges, heldSpec.maxMissiles, pool.accumTicks, heldSpec.rechargeTicks));
        } else if (heldMissileId == null && prev != null) {
            LAST_MISSILE_WEAPON.remove(player.getUUID());
        }
    }

    private static void resetKillEvolutionOnStack(ItemStack stack, GunExtConfig.KillEvolutionSpec spec) {
        if (stack == null || stack.isEmpty()) return;
        CompoundTag tag = com.example.taczmeshloader.util.TmlItemData.getTag(stack);
        if (tag == null || (!tag.contains(spec.nbtKey) && !tag.contains(spec.stageNbtKey) && !tag.contains(NBT_KILL_EVO_LAST_TICK))) {
            return;
        }
        com.example.taczmeshloader.util.TmlItemData.updateTag(stack, root -> {
            root.remove(spec.nbtKey);
            root.remove(spec.stageNbtKey);
            root.remove(NBT_KILL_EVO_LAST_TICK);
        });
    }

    private static void tickKillEvolutionDecay(ServerPlayer player, long nowTick) {
        boolean anyChanged = false;
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
            ItemStack st = player.getInventory().getItem(i);
            if (st.isEmpty() || !(st.getItem() instanceof IGun)) continue;
            GunExtConfig cfg = GunExtConfig.of(st);
            if (cfg == null || cfg.killEvolution == null || cfg.killEvolution.decayTicks <= 0) continue;
            GunExtConfig.KillEvolutionSpec spec = cfg.killEvolution;
            CompoundTag tag = com.example.taczmeshloader.util.TmlItemData.getTag(st);
            if (tag == null || !tag.contains(spec.nbtKey)) continue;
            long last = tag.getLong(NBT_KILL_EVO_LAST_TICK);
            if (nowTick > last && (nowTick - last) >= spec.decayTicks) {
                resetKillEvolutionOnStack(st, spec);
                anyChanged = true;
            }
        }
        if (anyChanged) {
            player.getInventory().setChanged();
            player.inventoryMenu.broadcastChanges();
        }
    }

    private static void recordKillEvolution(ServerPlayer killer, LivingEntity victim) {
        if (killer == victim || !killer.isAlive()) return;
        ItemStack stack = killer.getMainHandItem();
        if (stack.isEmpty() || !(stack.getItem() instanceof IGun)) return;
        GunExtConfig cfg = GunExtConfig.of(stack);
        if (cfg == null || cfg.killEvolution == null) return;
        GunExtConfig.KillEvolutionSpec spec = cfg.killEvolution;
        if (spec.playersOnly && !(victim instanceof Player)) return;

        int weight = victim.getType().is(BOSS_TAG) ? spec.bossKillWeight : 1;
        CompoundTag existing = com.example.taczmeshloader.util.TmlItemData.getTag(stack);
        int prevKills = (existing != null && existing.contains(spec.nbtKey)) ? Math.max(0, existing.getInt(spec.nbtKey)) : 0;
        int prevStage = spec.resolveStage(prevKills);
        int newKills = Math.min(1_000_000, prevKills + weight);
        int newStage = spec.resolveStage(newKills);
        long nowTick = killer.serverLevel().getGameTime();

        com.example.taczmeshloader.util.TmlItemData.updateTag(stack, tag -> {
            tag.putInt(spec.nbtKey, newKills);
            tag.putInt(spec.stageNbtKey, newStage);
            if (spec.decayTicks > 0) {
                tag.putLong(NBT_KILL_EVO_LAST_TICK, nowTick);
            }
        });
        killer.getInventory().setChanged();
        killer.inventoryMenu.broadcastChanges();

        if (newStage > prevStage) {
            if (spec.stageSounds.length > 0) {
                int sIdx = spec.stageSounds.length == 1 ? 0 : Math.min(newStage, spec.stageSounds.length - 1);
                ResourceLocation snd = spec.stageSounds[sIdx];
                if (snd != null) {
                    GunExtNetwork.sendNearby(killer.serverLevel(), killer.getX(), killer.getEyeY(), killer.getZ(), 24.0,
                            GunExtNetwork.SyncS2CPacket.clientSound(killer.getX(), killer.getEyeY(), killer.getZ(), snd, 1.0f, 1.0f));
                }
            }
            if (spec.stageHintKeys.length > 0) {
                int hIdx = spec.stageHintKeys.length == 1 ? 0 : Math.min(newStage, spec.stageHintKeys.length - 1);
                String key = spec.stageHintKeys[hIdx];
                if (key != null && !key.isEmpty()) {
                    killer.displayClientMessage(Component.translatable(key, newStage, newKills), true);
                }
            }
        }
    }

    @SubscribeEvent
    public static void onPlayerDeath(LivingDeathEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            releaseGrab(player, true);
            GRAB_THROW_LOCKOUT_UNTIL.remove(player.getUUID());
            SPIN_STATES.remove(player.getUUID());
            MISSILE_MODE_PLAYERS.remove(player.getUUID());
            WEAKPOINT_COMBOS.remove(player.getUUID());
            CURRENT_WEAKPOINT_SHOT.remove(player.getUUID());
            boolean anyReset = false;
            for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
                ItemStack st = player.getInventory().getItem(i);
                if (st.isEmpty() || !(st.getItem() instanceof IGun)) continue;
                GunExtConfig cfg = GunExtConfig.of(st);
                if (cfg != null && cfg.killEvolution != null && cfg.killEvolution.resetOnDeath) {
                    resetKillEvolutionOnStack(st, cfg.killEvolution);
                    anyReset = true;
                }
            }
            if (anyReset) {
                player.getInventory().setChanged();
                player.inventoryMenu.broadcastChanges();
            }
        }
        Entity attacker = event.getSource() != null ? event.getSource().getEntity() : null;
        if (attacker instanceof ServerPlayer killer && event.getEntity() != null) {
            recordKillEvolution(killer, event.getEntity());
        }
    }

    @SubscribeEvent
    public static void onPlayerLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            releaseGrab(player, true);
            UUID id = player.getUUID();
            LAST_SWITCH_TICK.remove(id);
            LAST_CHAIN_TICK.remove(id);
            LAST_GRAB_COOLDOWN_TICK.remove(id);
            GRAB_THROW_LOCKOUT_UNTIL.remove(id);
            SPIN_STATES.remove(id);
            MISSILE_POOLS.remove(id);
            LAST_MISSILE_WEAPON.remove(id);
            MISSILE_SALVO_INDEX.remove(id);
            MISSILE_MODE_PLAYERS.remove(id);
            WEAKPOINT_COMBOS.remove(id);
            CURRENT_WEAKPOINT_SHOT.remove(id);
        }
    }

    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        if (server != null) {
            for (GrabSession s : ACTIVE_GRABS.values()) {
                ServerPlayer sp = server.getPlayerList().getPlayer(s.playerUuid);
                if (sp != null) {
                    Entity ent = sp.serverLevel().getEntity(s.targetEntityId);
                    if (ent != null) ent.setNoGravity(s.origNoGravity);
                }
            }
            for (ThrownMob tm : THROWN_MOBS.values()) {
                ServerLevel sl = server.getLevel(tm.dim);
                if (sl != null) {
                    Entity ent = sl.getEntity(tm.entityId);
                    if (ent != null) ent.setNoGravity(tm.origNoGravity);
                }
            }
        }
        ACTIVE_GRABS.clear();
        ACTIVE_GRABBED_ENTITIES.clear();
        THROWN_MOBS.clear();
        LAST_SWITCH_TICK.clear();
        LAST_CHAIN_TICK.clear();
        LAST_GRAB_COOLDOWN_TICK.clear();
        GRAB_THROW_LOCKOUT_UNTIL.clear();
        SPIN_STATES.clear();
        MISSILE_POOLS.clear();
        LAST_MISSILE_WEAPON.clear();
        MISSILE_SALVO_INDEX.clear();
        MISSILE_MODE_PLAYERS.clear();
        WEAKPOINT_COMBOS.clear();
        CURRENT_WEAKPOINT_SHOT.clear();
        WEAKPOINT_BULLETS.clear();
    }
}
