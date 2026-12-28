package com.example.taczmeshloader.lrtactical;

import me.xjqsh.lrtactical.api.item.IMeleeWeapon;
import me.xjqsh.lrtactical.api.melee.MeleeAction;
import me.xjqsh.lrtactical.capability.CombatProperties;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.living.LivingFallEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Server-authoritative handler for data-driven LRTactical melee energy & special burst skills.
 * Only classloaded when LRTactical is installed; zero hardcoded weapon or pack IDs.
 */
public final class LrMeleeSkillServer {

    private static final class SkillState {
        float energy;
        long lastSwingTick;
    }

    private static final class PendingBurst {
        final ResourceKey<Level> dimension;
        final ResourceLocation weaponId;
        final long executeTick;
        final float baseDamage;
        final MeleeSkillRegistry.SkillSpec spec;

        PendingBurst(ResourceKey<Level> dimension, ResourceLocation weaponId, long executeTick,
                     float baseDamage, MeleeSkillRegistry.SkillSpec spec) {
            this.dimension = dimension;
            this.weaponId = weaponId;
            this.executeTick = executeTick;
            this.baseDamage = baseDamage;
            this.spec = spec;
        }
    }

    private static final class PendingWhirlwind {
        final ResourceKey<Level> dimension;
        final ResourceLocation weaponId;
        final long executeTick;
        final MeleeSkillRegistry.WhirlwindSpec spec;

        PendingWhirlwind(ResourceKey<Level> dimension, ResourceLocation weaponId, long executeTick,
                          MeleeSkillRegistry.WhirlwindSpec spec) {
            this.dimension = dimension;
            this.weaponId = weaponId;
            this.executeTick = executeTick;
            this.spec = spec;
        }
    }

    private static final class ActiveWhirlwind {
        final ResourceKey<Level> dimension;
        final ResourceLocation weaponId;
        Vec3 pos;
        final Vec3 vel;
        int ageTicks;
        final MeleeSkillRegistry.WhirlwindSpec spec;
        final Map<Integer, Integer> lastHitAge = new HashMap<>();

        ActiveWhirlwind(ResourceKey<Level> dimension, ResourceLocation weaponId,
                        Vec3 pos, Vec3 vel, MeleeSkillRegistry.WhirlwindSpec spec) {
            this.dimension = dimension;
            this.weaponId = weaponId;
            this.pos = pos;
            this.vel = vel;
            this.spec = spec;
        }
    }

    private static final class TargetSnapshot {
        final LivingEntity living;
        final boolean aliveBefore;
        final float healthBefore;
        final int hurtTimeBefore;

        TargetSnapshot(LivingEntity living) {
            this.living = living;
            this.aliveBefore = living.isAlive();
            this.healthBefore = living.getHealth();
            this.hurtTimeBefore = living.hurtTime;
        }
    }

    /**
     * Pure deterministic rush session state for server execution and headless unit testing
     * (horizontal direction normalization, distance clamping, single-hit deduplication, PVP scaling).
     */
    public static final class RushSessionState {
        public final ResourceLocation weaponId;
        public final MeleeSkillRegistry.RushSpec spec;
        public final String skinId;
        public final double dirX;
        public final double dirZ;
        public int ticksElapsed;
        public double distanceTravelled;
        public boolean dashStarted;
        public boolean motionEnded;
        public boolean wallStopped;
        public boolean exitMomentumApplied;
        public boolean finished;
        public final Set<Integer> hitEntityIds = new HashSet<>();

        public RushSessionState(ResourceLocation weaponId, MeleeSkillRegistry.RushSpec spec,
                                String skinId, float yRotDeg) {
            this.weaponId = weaponId;
            this.spec = spec;
            this.skinId = skinId == null ? "" : skinId;
            double[] dir = computeHorizontalDirection(yRotDeg);
            this.dirX = dir[0];
            this.dirZ = dir[1];
        }

        public static double[] computeHorizontalDirection(float yRotDeg) {
            double rad = Math.toRadians(Double.isFinite(yRotDeg) ? yRotDeg : 0.0);
            double dx = -Math.sin(rad);
            double dz = Math.cos(rad);
            double len = Math.hypot(dx, dz);
            if (!Double.isFinite(len) || len < 1.0e-6) {
                return new double[]{0.0, 1.0};
            }
            return new double[]{dx / len, dz / len};
        }

        public int totalTicks() {
            return spec.totalActiveTicks();
        }

        public boolean isInDashWindow() {
            return !finished
                    && !motionEnded
                    && ticksElapsed >= spec.preDelayTicks
                    && ticksElapsed < (spec.preDelayTicks + spec.durationTicks)
                    && distanceTravelled < (spec.maxDistance - 1.0e-5);
        }

        public double computeStepDistance(double availableClearDistance) {
            if (!isInDashWindow()) return 0.0;
            double remaining = Math.max(0.0, spec.maxDistance - distanceTravelled);
            double clear = Double.isFinite(availableClearDistance) ? Math.max(0.0, availableClearDistance) : 0.0;
            return Math.min(Math.min(spec.speed, remaining), clear);
        }

        public void recordMoved(double movedDistance) {
            if (Double.isFinite(movedDistance) && movedDistance > 0.0) {
                distanceTravelled += movedDistance;
            }
            if (distanceTravelled >= spec.maxDistance - 1.0e-4) {
                motionEnded = true;
            }
        }

        public boolean tryRecordHit(int entityId) {
            return hitEntityIds.add(entityId);
        }

        public float computeFinalDamage(boolean targetIsPlayer) {
            return targetIsPlayer ? (spec.damage * spec.pvpDamageScale) : spec.damage;
        }

        public static final int EXIT_JUMP_BOOST_TICKS = 18;

        public double computeExitCarrySpeed() {
            return Math.max(0.0, Math.min(0.95, spec.speed * 0.72));
        }

        public double computeExitJumpSpeed() {
            return Math.max(0.55, Math.min(0.95, spec.speed * 0.65));
        }

        public boolean isWallStop(double desiredStep, double safeMoved, double actualMoved) {
            return desiredStep > 0.15 && (safeMoved < 0.05 || actualMoved < 0.02);
        }

        public boolean advanceTick() {
            ticksElapsed++;
            if (ticksElapsed >= spec.preDelayTicks + spec.durationTicks) {
                motionEnded = true;
            }
            if (ticksElapsed >= totalTicks()) {
                finished = true;
            }
            return !finished;
        }
    }

    private static final class ActiveRush {
        final ResourceKey<Level> dimension;
        final RushSessionState session;

        ActiveRush(ResourceKey<Level> dimension, RushSessionState session) {
            this.dimension = dimension;
            this.session = session;
        }
    }

    private static final Map<UUID, List<PendingBurst>> PENDING_BURSTS = new ConcurrentHashMap<>();
    private static final Map<UUID, List<PendingWhirlwind>> PENDING_WHIRLWINDS = new ConcurrentHashMap<>();
    private static final Map<UUID, List<ActiveWhirlwind>> ACTIVE_WHIRLWINDS = new ConcurrentHashMap<>();
    private static final Map<UUID, Long> LAST_WHIRLWIND_TICK = new ConcurrentHashMap<>();
    private static final Map<UUID, ResourceLocation> LAST_SYNCED_ID = new ConcurrentHashMap<>();
    private static final Map<UUID, Map<ResourceLocation, SkillState>> PLAYER_STATES = new ConcurrentHashMap<>();
    private static final Map<UUID, Long> LAST_LIFESTEAL_TICK = new ConcurrentHashMap<>();
    private static final Map<UUID, ActiveRush> ACTIVE_RUSHES = new ConcurrentHashMap<>();
    private static final Map<UUID, Map<ResourceLocation, Long>> RUSH_COOLDOWN_UNTIL = new ConcurrentHashMap<>();
    private static final Map<UUID, Long> RUSH_FALL_GRACE_UNTIL = new ConcurrentHashMap<>();
    private static final ThreadLocal<List<TargetSnapshot>> TARGET_SNAPSHOTS = new ThreadLocal<>();

    private LrMeleeSkillServer() {}

    private static SkillState getState(ServerPlayer player, ResourceLocation weaponId) {
        return PLAYER_STATES
                .computeIfAbsent(player.getUUID(), u -> new ConcurrentHashMap<>())
                .computeIfAbsent(weaponId, w -> new SkillState());
    }

    private static float clampEnergy(float raw, MeleeSkillRegistry.SkillSpec spec) {
        return Math.max(0f, Math.min(spec.maxEnergy, raw));
    }

    private static float addEnergy(ServerPlayer player, SkillState state, ResourceLocation weaponId,
                                   MeleeSkillRegistry.SkillSpec spec, float delta) {
        float before = clampEnergy(state.energy, spec);
        float after = clampEnergy(before + delta, spec);
        if (Math.abs(after - before) > 1e-4f) {
            state.energy = after;
            boolean justReady = before < spec.maxEnergy - 0.01f && after >= spec.maxEnergy - 0.01f;
            MeleeSkillNetwork.sendEnergySync(player, weaponId, after, justReady);
            if (justReady && !spec.readyHintKey.isEmpty()) {
                player.displayClientMessage(Component.translatable(spec.readyHintKey), true);
            }
        }
        return after;
    }

    public static void onPreAttack(ServerPlayer player, ItemStack stack, CombatProperties combat, MeleeAction action) {
        if (player == null || !player.isAlive() || player.isSpectator()) return;
        if (stack.isEmpty() || !(stack.getItem() instanceof IMeleeWeapon melee)) return;

        ResourceLocation weaponId = melee.getId(stack);
        if (action == MeleeAction.RIGHT) {
            MeleeSkillRegistry.WhirlwindSpec wSpec = MeleeSkillRegistry.getWhirlwind(weaponId);
            if (wSpec != null) {
                ServerLevel sl = player.serverLevel();
                long nowTick = sl.getGameTime();
                Long last = LAST_WHIRLWIND_TICK.get(player.getUUID());
                if (last == null || nowTick < last || (nowTick - last) >= wSpec.cooldownTicks) {
                    LAST_WHIRLWIND_TICK.put(player.getUUID(), nowTick);
                    PENDING_WHIRLWINDS.computeIfAbsent(player.getUUID(), k -> new ArrayList<>(2))
                            .add(new PendingWhirlwind(sl.dimension(), weaponId, nowTick + wSpec.delayTicks, wSpec));
                }
            }
        }

        MeleeSkillRegistry.SkillSpec spec = MeleeSkillRegistry.get(weaponId);
        if (spec == null) return;

        SkillState state = getState(player, weaponId);
        if (action == MeleeAction.LEFT) {
            state.lastSwingTick = player.serverLevel().getGameTime();
            if (spec.gainOnLeftSwing > 0f) {
                addEnergy(player, state, weaponId, spec, spec.gainOnLeftSwing);
            }
            return;
        }

        if (action == MeleeAction.RIGHT) {
            float cur = clampEnergy(state.energy, spec);
            if (cur >= spec.maxEnergy - 0.01f) {
                state.energy = 0f;
                state.lastSwingTick = 0L;
                MeleeSkillNetwork.sendEnergySync(player, weaponId, 0f, false);

                if (combat != null) {
                    int desiredCd = Math.max(combat.getCoolDownTick(), spec.cooldownTicks);
                    combat.setCoolDownTick(desiredCd);
                }

                float baseDamage = 10.0f;
                try {
                    baseDamage = Math.max(6.0f, (float) player.getAttributeValue(Attributes.ATTACK_DAMAGE));
                } catch (Throwable ignored) {}

                ServerLevel sl = player.serverLevel();
                long execTick = sl.getGameTime() + spec.triggerDelayTicks;
                PENDING_BURSTS.computeIfAbsent(player.getUUID(), k -> new ArrayList<>(2))
                        .add(new PendingBurst(sl.dimension(), weaponId, execTick, baseDamage, spec));

                if (!spec.triggerHintKey.isEmpty()) {
                    player.displayClientMessage(Component.translatable(spec.triggerHintKey), true);
                }
            }
        }
    }

    public static void capturePostAttackTargets(Player entity, MeleeAction action, List<Entity> targets) {
        TARGET_SNAPSHOTS.remove();
        if (!(entity instanceof ServerPlayer sp) || sp.level().isClientSide) return;
        if (action != MeleeAction.LEFT && action != MeleeAction.RIGHT) return;
        if (targets == null || targets.isEmpty()) return;
        ItemStack stack = sp.getMainHandItem();
        if (stack.isEmpty() || !(stack.getItem() instanceof IMeleeWeapon melee)) return;
        ResourceLocation weaponId = melee.getId(stack);
        boolean wantSkill = action == MeleeAction.LEFT && MeleeSkillRegistry.get(weaponId) != null;
        boolean wantLifesteal = MeleeLifestealRegistry.get(weaponId) != null;
        if (!wantSkill && !wantLifesteal) return;

        List<TargetSnapshot> snaps = new ArrayList<>(targets.size());
        for (Entity e : targets) {
            if (e instanceof LivingEntity le && le != sp && le.isAlive()) {
                snaps.add(new TargetSnapshot(le));
            }
        }
        if (!snaps.isEmpty()) {
            TARGET_SNAPSHOTS.set(snaps);
        }
    }

    public static void finishPostAttackHits(Player entity, MeleeAction action) {
        List<TargetSnapshot> snaps = TARGET_SNAPSHOTS.get();
        TARGET_SNAPSHOTS.remove();
        if (snaps == null || snaps.isEmpty()) return;
        if (!(entity instanceof ServerPlayer sp) || sp.level().isClientSide) return;

        ItemStack stack = sp.getMainHandItem();
        if (stack.isEmpty() || !(stack.getItem() instanceof IMeleeWeapon melee)) return;
        ResourceLocation weaponId = melee.getId(stack);

        if (action == MeleeAction.LEFT) {
            int hits = 0;
            int kills = 0;
            for (TargetSnapshot snap : snaps) {
                boolean died = snap.aliveBefore && !snap.living.isAlive();
                boolean damaged = died
                        || snap.living.getHealth() < snap.healthBefore - 1e-4f
                        || snap.living.hurtTime > snap.hurtTimeBefore;
                if (damaged) hits++;
                if (died) kills++;
            }
            if (hits > 0 || kills > 0) {
                onPostAttackHits(sp, stack, action, hits, kills);
            }
        }

        MeleeLifestealRegistry.LifestealSpec lsSpec = MeleeLifestealRegistry.get(weaponId);
        if (lsSpec != null && sp.isAlive() && sp.getHealth() < sp.getMaxHealth()) {
            applyPassiveLifesteal(sp, snaps, lsSpec);
        }
    }

    private static void applyPassiveLifesteal(ServerPlayer player, List<TargetSnapshot> snaps,
                                              MeleeLifestealRegistry.LifestealSpec spec) {
        ServerLevel sl = player.serverLevel();
        long nowTick = sl.getGameTime();
        Long lastTick = LAST_LIFESTEAL_TICK.get(player.getUUID());
        if (lastTick != null && nowTick >= lastTick && (nowTick - lastTick) < spec.cooldownTicks) {
            return;
        }
        float totalDealt = 0f;
        for (TargetSnapshot snap : snaps) {
            LivingEntity le = snap.living;
            if (le instanceof ArmorStand) continue;
            if (spec.nonPlayerOnly && le instanceof Player) continue;
            if (spec.hostileOnly && !(le instanceof Enemy)) continue;
            float dealt = (snap.aliveBefore && !le.isAlive())
                    ? snap.healthBefore
                    : Math.max(0f, snap.healthBefore - le.getHealth());
            totalDealt += dealt;
        }
        if (totalDealt <= 0.01f) return;
        float heal = Math.min(spec.maxHealPerHit, totalDealt * spec.ratio);
        if (heal <= 0.01f) return;
        player.heal(heal);
        LAST_LIFESTEAL_TICK.put(player.getUUID(), nowTick);
        if (spec.particle) {
            sl.sendParticles(ParticleTypes.ELECTRIC_SPARK,
                    player.getX(), player.getY(0.55), player.getZ(), 4, 0.25, 0.25, 0.25, 0.05);
        }
    }

    public static void onPostAttackHits(ServerPlayer player, ItemStack stack, MeleeAction action, int hits, int kills) {
        if (player == null || !player.isAlive() || action != MeleeAction.LEFT) return;
        if (hits <= 0 && kills <= 0) return;
        if (stack.isEmpty() || !(stack.getItem() instanceof IMeleeWeapon melee)) return;

        ResourceLocation weaponId = melee.getId(stack);
        if (action == MeleeAction.RIGHT) {
            MeleeSkillRegistry.WhirlwindSpec wSpec = MeleeSkillRegistry.getWhirlwind(weaponId);
            if (wSpec != null) {
                ServerLevel sl = player.serverLevel();
                long nowTick = sl.getGameTime();
                Long last = LAST_WHIRLWIND_TICK.get(player.getUUID());
                if (last == null || nowTick < last || (nowTick - last) >= wSpec.cooldownTicks) {
                    LAST_WHIRLWIND_TICK.put(player.getUUID(), nowTick);
                    PENDING_WHIRLWINDS.computeIfAbsent(player.getUUID(), k -> new ArrayList<>(2))
                            .add(new PendingWhirlwind(sl.dimension(), weaponId, nowTick + wSpec.delayTicks, wSpec));
                }
            }
        }

        MeleeSkillRegistry.SkillSpec spec = MeleeSkillRegistry.get(weaponId);
        if (spec == null) return;

        float gain = hits * spec.gainOnHit + kills * spec.gainOnKill;
        if (gain > 0f) {
            addEnergy(player, getState(player, weaponId), weaponId, spec, gain);
        }
    }

    @SubscribeEvent
    public static void onPlayerTick(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || event.side.isClient()) return;
        if (!(event.player instanceof ServerPlayer player)) return;

        ServerLevel level = player.serverLevel();
        long nowTick = level.getGameTime();

        List<PendingBurst> pending = PENDING_BURSTS.get(player.getUUID());
        if (pending != null && !pending.isEmpty()) {
            Iterator<PendingBurst> it = pending.iterator();
            while (it.hasNext()) {
                PendingBurst burst = it.next();
                if (!level.dimension().equals(burst.dimension)) {
                    it.remove();
                    continue;
                }
                if (nowTick >= burst.executeTick) {
                    it.remove();
                    executeBurst(player, level, burst);
                }
            }
        }

        tickPlayerWhirlwinds(player, level, nowTick);
        tickPlayerRush(player, level, nowTick);

        if ((player.tickCount % 2) != 0) return;
        ItemStack stack = player.getMainHandItem();
        if (stack.isEmpty() || !(stack.getItem() instanceof IMeleeWeapon melee)) {
            LAST_SYNCED_ID.remove(player.getUUID());
            return;
        }
        ResourceLocation weaponId = melee.getId(stack);
        MeleeSkillRegistry.SkillSpec spec = MeleeSkillRegistry.get(weaponId);
        if (spec == null) {
            LAST_SYNCED_ID.remove(player.getUUID());
            return;
        }

        SkillState state = getState(player, weaponId);
        ResourceLocation prevId = LAST_SYNCED_ID.put(player.getUUID(), weaponId);
        boolean switchedToThis = !weaponId.equals(prevId);
        float cur = clampEnergy(state.energy, spec);
        if (spec.passivePerSec > 0f && player.isAlive() && !player.isSpectator()) {
            if (cur < spec.maxEnergy) {
                float after = addEnergy(player, state, weaponId, spec, spec.passivePerSec * 0.1f);
                if (switchedToThis && Math.abs(after - cur) <= 1e-4f) {
                    MeleeSkillNetwork.sendEnergySync(player, weaponId, after, false);
                }
            } else if (switchedToThis) {
                MeleeSkillNetwork.sendEnergySync(player, weaponId, cur, false);
            }
            return;
        }
        if (spec.decayPerSec > 0f && cur > 0f && player.isAlive()) {
            long elapsed = state.lastSwingTick > 0L ? Math.max(0L, nowTick - state.lastSwingTick) : Long.MAX_VALUE;
            int grace = (cur >= spec.maxEnergy - 0.01f) ? spec.readyDecayDelayTicks : spec.decayDelayTicks;
            if (elapsed > grace) {
                if (switchedToThis) {
                    float drop = ((elapsed - grace) / 20.0f) * spec.decayPerSec;
                    float after = Math.max(0f, cur - drop);
                    state.energy = after;
                    MeleeSkillNetwork.sendEnergySync(player, weaponId, after, false);
                } else {
                    addEnergy(player, state, weaponId, spec, -spec.decayPerSec * 0.1f);
                }
                return;
            }
        }
        if (switchedToThis) {
            MeleeSkillNetwork.sendEnergySync(player, weaponId, cur, false);
        }
    }

    private static void executeBurst(ServerPlayer player, ServerLevel level, PendingBurst burst) {
        if (!player.isAlive() || player.isSpectator()) return;

        MeleeSkillRegistry.SkillSpec spec = burst.spec;
        double radius = spec.aoeRadius;
        double radiusSq = radius * radius;
        double pointBlankSq = (radius * 0.72) * (radius * 0.72);
        float damage = burst.baseDamage * spec.aoeDamageMultiplier;

        float yawRad = (float) Math.toRadians(player.getYRot());
        double fwdX = -Math.sin(yawRad);
        double fwdZ = Math.cos(yawRad);
        double ix = player.getX() + fwdX * spec.vfx.impactForwardOffset;
        double iz = player.getZ() + fwdZ * spec.vfx.impactForwardOffset;

        Vec3 eye = player.getEyePosition();
        Vec3 look = player.getLookAngle();
        double wallReach = Math.max(4.6, spec.vfx.impactForwardOffset + 2.6);
        BlockHitResult lookHit = level.clip(new ClipContext(
                eye, eye.add(look.scale(wallReach)),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));

        int surfaceFace;
        Vec3 surfPos;
        Vec3 impactCenter;
        BlockState groundState;

        if (lookHit.getType() == HitResult.Type.BLOCK && !lookHit.isInside()) {
            Direction d = lookHit.getDirection();
            surfaceFace = d.get3DDataValue();
            surfPos = lookHit.getLocation();
            groundState = level.getBlockState(lookHit.getBlockPos());
            impactCenter = d.getAxis() == Direction.Axis.Y
                    ? surfPos
                    : surfPos.add(d.getStepX() * 0.35, d.getStepY() * 0.35, d.getStepZ() * 0.35);
        } else {
            BlockHitResult groundHit = level.clip(new ClipContext(
                    new Vec3(ix, player.getY() + 1.2, iz),
                    new Vec3(ix, player.getY() - 4.5, iz),
                    ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
            boolean hasGround = groundHit.getType() == HitResult.Type.BLOCK && !groundHit.isInside();
            if (hasGround) {
                surfaceFace = Direction.UP.get3DDataValue();
                surfPos = groundHit.getLocation();
                impactCenter = surfPos;
                groundState = level.getBlockState(groundHit.getBlockPos());
            } else {
                surfaceFace = -1;
                surfPos = new Vec3(ix, player.getY() + 0.2, iz);
                impactCenter = surfPos;
                groundState = null;
            }
        }

        ix = impactCenter.x;
        double iy = impactCenter.y;
        iz = impactCenter.z;
        Vec3 playerPos = player.position();
        AABB box = new AABB(ix - radius, iy - 3.5, iz - radius, ix + radius, iy + Math.max(3.5, radius * 0.65), iz + radius)
                .minmax(player.getBoundingBox().inflate(radius * 0.75, 3.0, radius * 0.75));
        List<LivingEntity> candidates = level.getEntitiesOfClass(LivingEntity.class, box);

        Vec3 fallbackForward = player.getLookAngle();
        int hitCount = 0;

        for (LivingEntity target : candidates) {
            if (target == player || !target.isAlive() || target.isSpectator()) continue;
            if (target instanceof ArmorStand as && as.isMarker()) continue;
            if (target instanceof Player tp && (tp.isCreative() || !player.canHarmPlayer(tp))) continue;
            if (target.isAlliedTo(player)) continue;

            double dxI = target.getX() - impactCenter.x;
            double dzI = target.getZ() - impactCenter.z;
            double dyI = Math.abs(target.getY() - impactCenter.y);
            double dSqI = dxI * dxI + dzI * dzI;

            double dxP = target.getX() - playerPos.x;
            double dzP = target.getZ() - playerPos.z;
            double dyP = Math.abs(target.getY() - playerPos.y);
            double dSqP = dxP * dxP + dzP * dzP;

            double maxDy = Math.max(3.5, radius * 0.75);
            if ((dSqI > radiusSq || dyI > maxDy) && (dSqP > pointBlankSq || dyP > maxDy)) continue;

            target.invulnerableTime = 0;
            boolean hurt = target.hurt(player.damageSources().playerAttack(player), damage);
            if (!hurt) continue;

            hitCount++;
            double len = Math.hypot(dxI, dzI);
            double pushX = len > 1e-4 ? (dxI / len) : fallbackForward.x;
            double pushZ = len > 1e-4 ? (dzI / len) : fallbackForward.z;
            if (spec.aoeKnockback > 0f) {
                target.knockback(spec.aoeKnockback, -pushX, -pushZ);
                target.push(0.0, 0.22, 0.0);
                target.hurtMarked = true;
            }
            level.sendParticles(ParticleTypes.SWEEP_ATTACK,
                    target.getX(), target.getY(0.55), target.getZ(), 1, 0.15, 0.1, 0.15, 0.0);
            level.sendParticles(ParticleTypes.ELECTRIC_SPARK,
                    target.getX(), target.getY(0.60), target.getZ(), 10, 0.35, 0.35, 0.35, 0.18);
        }

        if (hitCount > 0 && spec.aoeHealPerHit > 0f && spec.aoeMaxHeal > 0f) {
            player.heal(Math.min(spec.aoeMaxHeal, hitCount * spec.aoeHealPerHit));
        }

        if ("void_rift".equalsIgnoreCase(spec.vfx.groundImpactStyle)
                || "void_slash".equalsIgnoreCase(spec.vfx.groundImpactStyle)) {
            boolean wall = surfaceFace >= 0 && Direction.from3DDataValue(surfaceFace).getAxis() != Direction.Axis.Y;
            double spreadY = wall ? 1.35 : 0.35;
            level.sendParticles(ParticleTypes.ELECTRIC_SPARK, surfPos.x, surfPos.y + (wall ? 0.0 : 0.22), surfPos.z,
                    40, wall ? 0.55 : 1.25, spreadY, wall ? 0.55 : 1.25, 0.22);
            level.sendParticles(ParticleTypes.SOUL_FIRE_FLAME, surfPos.x, surfPos.y + (wall ? 0.0 : 0.18), surfPos.z,
                    26, wall ? 0.45 : 1.15, wall ? 1.10 : 0.22, wall ? 0.45 : 1.15, 0.09);
            level.sendParticles(ParticleTypes.END_ROD, surfPos.x, surfPos.y + (wall ? 0.0 : 0.25), surfPos.z,
                    16, wall ? 0.40 : 1.00, wall ? 1.05 : 0.30, wall ? 0.40 : 1.00, 0.06);
            level.sendParticles(ParticleTypes.PORTAL, surfPos.x, surfPos.y + (wall ? 0.0 : 0.15), surfPos.z,
                    24, wall ? 0.50 : 1.10, wall ? 1.10 : 0.25, wall ? 0.50 : 1.10, 0.35);
        } else {
            if (groundState != null && !groundState.isAir()) {
                level.sendParticles(new BlockParticleOption(ParticleTypes.BLOCK, groundState),
                        ix, iy + 0.12, iz, 42, 1.2, 0.5, 1.2, 0.28);
            }
            level.sendParticles(ParticleTypes.ELECTRIC_SPARK, ix, iy + 0.25, iz, 36, 1.35, 0.45, 1.35, 0.24);
            level.sendParticles(ParticleTypes.SOUL_FIRE_FLAME, ix, iy + 0.22, iz, 20, 1.15, 0.25, 1.15, 0.10);
            level.sendParticles(ParticleTypes.EXPLOSION, ix, iy + 0.35, iz, 1, 0.0, 0.0, 0.0, 0.0);
        }

        if (spec.sound != null) {
            level.playSound(player, ix, iy, iz,
                    SoundEvent.createVariableRangeEvent(spec.sound), SoundSource.PLAYERS, 1.35f, 1.0f);
        }

        MeleeSkillNetwork.sendBurstNearby(level, player, burst.weaponId, impactCenter, surfPos, surfaceFace, yawRad, spec);
    }

    private static void tickPlayerWhirlwinds(ServerPlayer player, ServerLevel level, long nowTick) {
        List<PendingWhirlwind> pList = PENDING_WHIRLWINDS.get(player.getUUID());
        if (pList != null && !pList.isEmpty()) {
            Iterator<PendingWhirlwind> it = pList.iterator();
            while (it.hasNext()) {
                PendingWhirlwind pw = it.next();
                if (!level.dimension().equals(pw.dimension)) {
                    it.remove();
                    continue;
                }
                if (nowTick < pw.executeTick) continue;
                it.remove();
                if (!player.isAlive() || player.isSpectator()) continue;
                ItemStack held = player.getMainHandItem();
                if (held.isEmpty() || !(held.getItem() instanceof IMeleeWeapon melee)
                        || !pw.weaponId.equals(melee.getId(held))) {
                    continue;
                }
                Vec3 eyes = player.getEyePosition();
                Vec3 look = player.getLookAngle().normalize();
                Vec3 desiredOrigin = eyes.add(look.scale(1.1)).add(0.0, -0.25, 0.0);
                BlockHitResult spawnClip = level.clip(new ClipContext(
                        eyes, desiredOrigin, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
                Vec3 origin = spawnClip.getType() == HitResult.Type.BLOCK
                        ? eyes.add(look.scale(Math.max(0.2, spawnClip.getLocation().distanceTo(eyes) - 0.15)))
                        : desiredOrigin;
                Vec3 vel = look.scale(pw.spec.speed);
                ACTIVE_WHIRLWINDS.computeIfAbsent(player.getUUID(), k -> new ArrayList<>(4))
                        .add(new ActiveWhirlwind(level.dimension(), pw.weaponId, origin, vel, pw.spec));
                MeleeSkillNetwork.sendWhirlwindNearby(level, player, pw.weaponId, origin, vel, pw.spec);
                if (pw.spec.sound != null) {
                    level.playSound(null, origin.x, origin.y, origin.z,
                            SoundEvent.createVariableRangeEvent(pw.spec.sound), SoundSource.PLAYERS, 1.05f, 1.15f);
                }
            }
        }

        List<ActiveWhirlwind> aList = ACTIVE_WHIRLWINDS.get(player.getUUID());
        if (aList == null || aList.isEmpty()) return;
        Iterator<ActiveWhirlwind> ait = aList.iterator();
        while (ait.hasNext()) {
            ActiveWhirlwind aw = ait.next();
            if (!level.dimension().equals(aw.dimension) || aw.ageTicks >= aw.spec.lifeTicks) {
                ait.remove();
                continue;
            }
            Vec3 nextPos = aw.pos.add(aw.vel);
            BlockHitResult blockHit = level.clip(new ClipContext(
                    aw.pos, nextPos, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
            if (blockHit.getType() == HitResult.Type.BLOCK && !blockHit.isInside()) {
                Vec3 hp = blockHit.getLocation();
                level.sendParticles(ParticleTypes.ELECTRIC_SPARK, hp.x, hp.y, hp.z,
                        18, 0.35, 0.35, 0.35, 0.16);
                MeleeSkillNetwork.sendWhirlwindImpactNearby(level, player, aw.weaponId, hp, aw.spec);
                ait.remove();
                continue;
            }

            aw.pos = nextPos;
            aw.ageTicks++;
            if ((aw.ageTicks % 2) == 0) {
                level.sendParticles(ParticleTypes.ELECTRIC_SPARK, aw.pos.x, aw.pos.y, aw.pos.z,
                        3, 0.25, 0.25, 0.25, 0.05);
            }

            AABB scan = new AABB(aw.pos, aw.pos).inflate(aw.spec.hitRadius);
            Vec3 pushDir = aw.vel.lengthSqr() > 1e-6 ? aw.vel.normalize() : player.getLookAngle().normalize();
            List<LivingEntity> victims = level.getEntitiesOfClass(LivingEntity.class, scan);
            for (LivingEntity target : victims) {
                if (target == player || !target.isAlive() || target.isSpectator()) continue;
                if (target instanceof ArmorStand as && as.isMarker()) continue;
                if (target instanceof Player tp && (tp.isCreative() || !player.canHarmPlayer(tp))) continue;
                if (target.isAlliedTo(player)) continue;
                if (!target.getBoundingBox().inflate(aw.spec.hitRadius * 0.75).contains(aw.pos)) continue;

                Integer lastHit = aw.lastHitAge.get(target.getId());
                if (lastHit != null && (aw.ageTicks - lastHit) < aw.spec.hitIntervalTicks) continue;
                aw.lastHitAge.put(target.getId(), aw.ageTicks);

                float hpBefore = target.getHealth();
                boolean aliveBefore = target.isAlive();
                target.invulnerableTime = 0;
                if (!target.hurt(level.damageSources().indirectMagic(player, player), aw.spec.damage)) continue;

                if (aw.spec.knockback > 0f) {
                    target.push(pushDir.x * aw.spec.knockback, 0.18, pushDir.z * aw.spec.knockback);
                    target.hurtMarked = true;
                }
                Vec3 hitPos = target.getBoundingBox().getCenter();
                level.sendParticles(ParticleTypes.ELECTRIC_SPARK, hitPos.x, hitPos.y, hitPos.z,
                        10, 0.30, 0.30, 0.30, 0.14);
                MeleeSkillNetwork.sendWhirlwindImpactNearby(level, player, aw.weaponId, hitPos, aw.spec);

                if (!(target instanceof Player) && !(target instanceof ArmorStand)
                        && aw.spec.lifestealRatio > 0f && player.isAlive() && player.getHealth() < player.getMaxHealth()) {
                    float dealt = (aliveBefore && !target.isAlive()) ? hpBefore : Math.max(0f, hpBefore - target.getHealth());
                    float heal = Math.min(aw.spec.maxHealPerHit, dealt * aw.spec.lifestealRatio);
                    if (heal > 0.01f) {
                        player.heal(heal);
                    }
                }
            }
            if (aw.ageTicks >= aw.spec.lifeTicks) {
                ait.remove();
            }
        }
    }

    // =========================================================================
    // Generic active melee rush skill (tml_melee_rush)
    // =========================================================================

    public static int remainingRushCooldown(UUID playerUuid, ResourceLocation weaponId, long nowTick) {
        if (playerUuid == null || weaponId == null) return 0;
        Map<ResourceLocation, Long> perWeapon = RUSH_COOLDOWN_UNTIL.get(playerUuid);
        if (perWeapon == null) return 0;
        Long until = perWeapon.get(weaponId);
        if (until == null || nowTick >= until) return 0;
        return (int) Math.min(Integer.MAX_VALUE, until - nowTick);
    }

    public static boolean tryCommitRushCooldown(UUID playerUuid, ResourceLocation weaponId, long nowTick, int cooldownTicks) {
        if (playerUuid == null || weaponId == null) return false;
        Map<ResourceLocation, Long> perWeapon = RUSH_COOLDOWN_UNTIL.computeIfAbsent(playerUuid, k -> new ConcurrentHashMap<>());
        Long until = perWeapon.get(weaponId);
        if (until != null && nowTick < until) {
            return false;
        }
        perWeapon.put(weaponId, nowTick + Math.max(1, cooldownTicks));
        return true;
    }

    public static boolean isRushFallProtected(UUID playerUuid, long nowTick) {
        if (playerUuid == null) return false;
        if (ACTIVE_RUSHES.containsKey(playerUuid)) return true;
        Long until = RUSH_FALL_GRACE_UNTIL.get(playerUuid);
        return until != null && nowTick <= until;
    }

    public static void clearRushStateForPlayer(UUID playerUuid) {
        if (playerUuid == null) return;
        ACTIVE_RUSHES.remove(playerUuid);
        RUSH_COOLDOWN_UNTIL.remove(playerUuid);
        RUSH_FALL_GRACE_UNTIL.remove(playerUuid);
    }

    public static void onRushTriggerRequest(ServerPlayer player) {
        if (player == null || !player.isAlive() || player.isSpectator() || player.isPassenger()) return;
        ItemStack stack = player.getMainHandItem();
        if (stack.isEmpty() || !(stack.getItem() instanceof IMeleeWeapon melee)) return;
        ResourceLocation weaponId = melee.getId(stack);
        MeleeSkillRegistry.RushSpec spec = MeleeSkillRegistry.getRush(weaponId);
        if (spec == null) return;

        UUID uuid = player.getUUID();
        if (ACTIVE_RUSHES.containsKey(uuid)) return;
        List<PendingBurst> bursts = PENDING_BURSTS.get(uuid);
        if (bursts != null && !bursts.isEmpty()) return;

        ServerLevel level = player.serverLevel();
        long nowTick = level.getGameTime();
        int remCd = remainingRushCooldown(uuid, weaponId, nowTick);
        if (remCd > 0) {
            MeleeSkillNetwork.sendRushSync(player, weaponId, false, remCd, 0);
            return;
        }

        if (!tryCommitRushCooldown(uuid, weaponId, nowTick, spec.cooldownTicks)) return;

        String skinId = (stack.hasTag() && stack.getTag().contains("MeshSkin"))
                ? stack.getTag().getString("MeshSkin") : "";
        RushSessionState session = new RushSessionState(weaponId, spec, skinId, player.getYRot());
        ACTIVE_RUSHES.put(uuid, new ActiveRush(level.dimension(), session));
        RUSH_FALL_GRACE_UNTIL.put(uuid, nowTick + session.totalTicks() + 15L);

        if (spec.sound != null) {
            level.playSound(null, player.getX(), player.getY(), player.getZ(),
                    SoundEvent.createVariableRangeEvent(spec.sound), SoundSource.PLAYERS, 1.15f, 1.0f);
        }
        MeleeSkillNetwork.sendRushSync(player, weaponId, true, spec.cooldownTicks, session.totalTicks());
    }

    private static void cancelActiveRush(ServerPlayer player, ActiveRush active, long nowTick, boolean notifyClient) {
        ACTIVE_RUSHES.remove(player.getUUID());
        Vec3 vel = player.getDeltaMovement();
        player.setDeltaMovement(vel.x * 0.2, vel.y, vel.z * 0.2);
        player.hurtMarked = true;
        if (notifyClient) {
            int remCd = remainingRushCooldown(player.getUUID(), active.session.weaponId, nowTick);
            MeleeSkillNetwork.sendRushSync(player, active.session.weaponId, false, remCd, 0);
        }
    }

    private static void tickPlayerRush(ServerPlayer player, ServerLevel level, long nowTick) {
        UUID uuid = player.getUUID();
        ActiveRush active = ACTIVE_RUSHES.get(uuid);
        if (active == null) return;

        RushSessionState session = active.session;
        if (!player.isAlive() || player.isSpectator() || player.isPassenger()
                || !level.dimension().equals(active.dimension)) {
            cancelActiveRush(player, active, nowTick, player.isAlive());
            return;
        }

        ItemStack held = player.getMainHandItem();
        if (held.isEmpty() || !(held.getItem() instanceof IMeleeWeapon melee)
                || !session.weaponId.equals(melee.getId(held))) {
            cancelActiveRush(player, active, nowTick, true);
            return;
        }

        player.fallDistance = 0f;
        RUSH_FALL_GRACE_UNTIL.put(uuid, nowTick + Math.max(15L, session.totalTicks() - session.ticksElapsed + 15L));

        if (session.isInDashWindow()) {
            boolean firstDashTick = !session.dashStarted;
            if (firstDashTick) {
                session.dashStarted = true;
                int colorRgb = session.spec.vfx.colorForSkin(session.weaponId, session.skinId);
                MeleeSkillNetwork.sendRushVfxNearby(level, player, session.weaponId,
                        player.position().add(0.0, 0.9, 0.0), session.dirX, session.dirZ, session.spec, colorRgb);
            }

            double desiredStep = session.computeStepDistance(session.spec.speed);
            Vec3 beforePos = player.position();
            double safeMoved = probeSafeHorizontalStep(player, level, session.dirX, session.dirZ, desiredStep);
            double dyBoost = (firstDashTick && session.spec.upwardBoost > 0.0) ? session.spec.upwardBoost : 0.0;

            if (safeMoved > 1.0e-4) {
                player.move(MoverType.SELF, new Vec3(session.dirX * safeMoved, dyBoost, session.dirZ * safeMoved));
            }
            Vec3 afterPos = player.position();
            double actualMoved = Math.hypot(afterPos.x - beforePos.x, afterPos.z - beforePos.z);
            session.recordMoved(actualMoved);

            double velMag = Math.max(0.0, Math.min(safeMoved, session.spec.speed));
            double curVy = player.getDeltaMovement().y;
            double vy = firstDashTick
                    ? Math.max(curVy, session.spec.upwardBoost)
                    : Math.max(-0.08, curVy * 0.5);

            performRushHitScan(player, level, session, beforePos, afterPos);

            boolean isWallStop = session.isWallStop(desiredStep, safeMoved, actualMoved);
            boolean reachedEnd = session.distanceTravelled >= session.spec.maxDistance - 1.0e-4
                    || (session.ticksElapsed + 1) >= (session.spec.preDelayTicks + session.spec.durationTicks);
            if (isWallStop) {
                session.motionEnded = true;
                session.wallStopped = true;
                session.exitMomentumApplied = true;
                player.setDeltaMovement(session.dirX * velMag * 0.15, Math.max(0.0, curVy), session.dirZ * velMag * 0.15);
                player.hurtMarked = true;
                int remCd = remainingRushCooldown(uuid, session.weaponId, nowTick);
                MeleeSkillNetwork.sendRushSync(player, session.weaponId, false, remCd, 0);
            } else if (reachedEnd) {
                session.motionEnded = true;
                session.exitMomentumApplied = true;
                double carry = session.computeExitCarrySpeed();
                player.setDeltaMovement(session.dirX * carry, Math.max(0.0, curVy), session.dirZ * carry);
                player.hurtMarked = true;
                grantRushExitBoost(player, uuid, session.weaponId, nowTick);
            } else {
                player.setDeltaMovement(session.dirX * velMag, vy, session.dirZ * velMag);
                player.hurtMarked = true;
            }
        } else if (session.motionEnded && !session.exitMomentumApplied && !session.wallStopped) {
            session.exitMomentumApplied = true;
            double carry = session.computeExitCarrySpeed();
            player.setDeltaMovement(session.dirX * carry, Math.max(0.0, player.getDeltaMovement().y), session.dirZ * carry);
            player.hurtMarked = true;
            grantRushExitBoost(player, uuid, session.weaponId, nowTick);
        }

        if (!session.advanceTick()) {
            ACTIVE_RUSHES.remove(uuid);
        }
    }

    private static void grantRushExitBoost(ServerPlayer player, UUID uuid, ResourceLocation weaponId, long nowTick) {
        Long grace = RUSH_FALL_GRACE_UNTIL.get(uuid);
        long newGrace = nowTick + 45L;
        if (grace == null || newGrace > grace) {
            RUSH_FALL_GRACE_UNTIL.put(uuid, newGrace);
        }
        int remCd = remainingRushCooldown(uuid, weaponId, nowTick);
        MeleeSkillNetwork.sendRushSync(player, weaponId, false, remCd, RushSessionState.EXIT_JUMP_BOOST_TICKS);
    }

    private static double probeSafeHorizontalStep(ServerPlayer player, ServerLevel level,
                                                  double dirX, double dirZ, double desiredDist) {
        if (desiredDist <= 1.0e-4) return 0.0;
        AABB box = player.getBoundingBox();
        double moved = 0.0;
        double stepUp = Math.min(0.6, Math.max(0.0, player.getStepHeight()));
        while (moved < desiredDist - 1.0e-4) {
            double sub = Math.min(0.25, desiredDist - moved);
            AABB next = box.move(dirX * sub, 0.0, dirZ * sub);
            if (level.noCollision(player, next)) {
                box = next;
                moved += sub;
                continue;
            }
            if (stepUp > 0.0) {
                AABB stepped = box.move(dirX * sub, stepUp, dirZ * sub);
                if (level.noCollision(player, stepped)) {
                    box = stepped;
                    moved += sub;
                    continue;
                }
            }
            break;
        }
        return moved;
    }

    private static void performRushHitScan(ServerPlayer player, ServerLevel level,
                                           RushSessionState session, Vec3 startPos, Vec3 endPos) {
        MeleeSkillRegistry.RushSpec spec = session.spec;
        double halfW = spec.hitWidth * 0.5;
        Vec3 forwardTip = endPos.add(session.dirX * spec.hitForward, 0.0, session.dirZ * spec.hitForward);
        double minX = Math.min(startPos.x, Math.min(endPos.x, forwardTip.x)) - halfW;
        double maxX = Math.max(startPos.x, Math.max(endPos.x, forwardTip.x)) + halfW;
        double minY = Math.min(startPos.y, endPos.y) - 0.35;
        double maxY = Math.max(startPos.y, endPos.y) + spec.hitHeight;
        double minZ = Math.min(startPos.z, Math.min(endPos.z, forwardTip.z)) - halfW;
        double maxZ = Math.max(startPos.z, Math.max(endPos.z, forwardTip.z)) + halfW;
        AABB sweepBox = new AABB(minX, minY, minZ, maxX, maxY, maxZ);

        double segLen = Math.hypot(endPos.x - startPos.x, endPos.z - startPos.z) + spec.hitForward;
        List<LivingEntity> candidates = level.getEntitiesOfClass(LivingEntity.class, sweepBox);
        for (LivingEntity target : candidates) {
            if (target == player || !target.isAlive() || target.isSpectator()) continue;
            if (target instanceof ArmorStand as && as.isMarker()) continue;
            if (target instanceof Player tp && (tp.isCreative() || tp.getAbilities().invulnerable || !player.canHarmPlayer(tp))) {
                continue;
            }
            if (target.isAlliedTo(player)) continue;

            // Oriented corridor check along horizontal dash vector
            double relX = target.getX() - startPos.x;
            double relZ = target.getZ() - startPos.z;
            double along = relX * session.dirX + relZ * session.dirZ;
            double perp = Math.abs(relX * (-session.dirZ) + relZ * session.dirX);
            double entityPad = Math.max(0.3, target.getBbWidth() * 0.5);
            if (along < -0.5 || along > segLen + entityPad || perp > halfW + entityPad) continue;

            if (!session.tryRecordHit(target.getId())) continue;

            float dmg = session.computeFinalDamage(target instanceof Player);
            if (dmg > 0.0f) {
                target.invulnerableTime = 0;
                if (!target.hurt(player.damageSources().playerAttack(player), dmg)) continue;
            }
            if (spec.knockback > 0.0f) {
                target.knockback(spec.knockback, -session.dirX, -session.dirZ);
                target.push(0.0, 0.16, 0.0);
                target.hurtMarked = true;
            }
            level.sendParticles(ParticleTypes.SWEEP_ATTACK,
                    target.getX(), target.getY(0.55), target.getZ(), 1, 0.12, 0.1, 0.12, 0.0);
        }
    }

    @SubscribeEvent
    public static void onLivingFall(LivingFallEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        long nowTick = player.serverLevel().getGameTime();
        if (isRushFallProtected(player.getUUID(), nowTick)) {
            event.setDistance(0.0f);
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onLivingDeath(LivingDeathEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            UUID id = player.getUUID();
            ACTIVE_RUSHES.remove(id);
            RUSH_FALL_GRACE_UNTIL.remove(id);
        }
    }

    @SubscribeEvent
    public static void onPlayerChangedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() != null) {
            UUID id = event.getEntity().getUUID();
            ACTIVE_RUSHES.remove(id);
            RUSH_FALL_GRACE_UNTIL.remove(id);
        }
    }

    @SubscribeEvent
    public static void onPlayerLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() != null) {
            UUID id = event.getEntity().getUUID();
            PENDING_BURSTS.remove(id);
            PENDING_WHIRLWINDS.remove(id);
            ACTIVE_WHIRLWINDS.remove(id);
            LAST_WHIRLWIND_TICK.remove(id);
            LAST_SYNCED_ID.remove(id);
            PLAYER_STATES.remove(id);
            LAST_LIFESTEAL_TICK.remove(id);
            clearRushStateForPlayer(id);
        }
    }

    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        PENDING_BURSTS.clear();
        PENDING_WHIRLWINDS.clear();
        ACTIVE_WHIRLWINDS.clear();
        LAST_WHIRLWIND_TICK.clear();
        LAST_SYNCED_ID.clear();
        PLAYER_STATES.clear();
        LAST_LIFESTEAL_TICK.clear();
        ACTIVE_RUSHES.clear();
        RUSH_COOLDOWN_UNTIL.clear();
        RUSH_FALL_GRACE_UNTIL.clear();
    }
}
