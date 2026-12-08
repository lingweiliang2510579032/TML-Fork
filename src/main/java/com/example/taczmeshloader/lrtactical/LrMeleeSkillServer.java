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
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.decoration.ArmorStand;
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

    private static final Map<UUID, List<PendingBurst>> PENDING_BURSTS = new ConcurrentHashMap<>();
    private static final Map<UUID, ResourceLocation> LAST_SYNCED_ID = new ConcurrentHashMap<>();
    private static final Map<UUID, Map<ResourceLocation, SkillState>> PLAYER_STATES = new ConcurrentHashMap<>();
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
        if (!(entity instanceof ServerPlayer sp) || sp.level().isClientSide || action != MeleeAction.LEFT) return;
        if (targets == null || targets.isEmpty()) return;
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
            onPostAttackHits(sp, sp.getMainHandItem(), action, hits, kills);
        }
    }

    public static void onPostAttackHits(ServerPlayer player, ItemStack stack, MeleeAction action, int hits, int kills) {
        if (player == null || !player.isAlive() || action != MeleeAction.LEFT) return;
        if (hits <= 0 && kills <= 0) return;
        if (stack.isEmpty() || !(stack.getItem() instanceof IMeleeWeapon melee)) return;

        ResourceLocation weaponId = melee.getId(stack);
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

        if ("void_rift".equalsIgnoreCase(spec.vfx.groundImpactStyle)) {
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

    @SubscribeEvent
    public static void onPlayerLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() != null) {
            UUID id = event.getEntity().getUUID();
            PENDING_BURSTS.remove(id);
            LAST_SYNCED_ID.remove(id);
            PLAYER_STATES.remove(id);
        }
    }

    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        PENDING_BURSTS.clear();
        LAST_SYNCED_ID.clear();
        PLAYER_STATES.clear();
    }
}
