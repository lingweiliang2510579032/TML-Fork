package com.example.taczmeshloader.bow;

import com.example.taczmeshloader.config.TmlCommonConfig;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MobType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseFireBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import org.joml.Vector3f;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Server-side manager for charge-weapon elemental projectile impacts, delayed detonations,
 * persistent ground AOE zones, and per-entity elemental afflictions (true freeze-in-place with
 * frost crystal aura, blazing ignition, undead-compatible venom corrosion, sticky explosions,
 * and glowing electric pierce) using 100% Minecraft-native particles, sounds, and status effects.
 * Optional terrain damage is gated by {@link TmlCommonConfig}.
 */
public final class ChargeArrowZoneManager {

    private static final int MAX_ACTIVE_ZONES = 96;
    private static final int MAX_AFFLICTED_ENTITIES = 128;
    private static final int MAX_LODGED_ENTITIES = 64;
    private static final int MAX_LODGED_PER_ENTITY = 16;
    private static final double PARTICLE_VIEW_RANGE_SQ = 128.0 * 128.0;

    private static final DustParticleOptions VENOM_DUST =
            new DustParticleOptions(new Vector3f(0.30f, 0.96f, 0.16f), 1.35f);
    private static final DustParticleOptions ICE_DUST =
            new DustParticleOptions(new Vector3f(0.45f, 0.92f, 1.00f), 1.25f);
    private static final DustParticleOptions PIERCE_DUST =
            new DustParticleOptions(new Vector3f(0.45f, 0.94f, 1.00f), 1.05f);
    private static final DustParticleOptions EXPLOSION_WARN_DUST =
            new DustParticleOptions(new Vector3f(1.00f, 0.25f, 0.08f), 1.25f);
    private static final BlockParticleOption ICE_SHARD_PARTICLE =
            new BlockParticleOption(ParticleTypes.BLOCK, Blocks.PACKED_ICE.defaultBlockState());
    private static final BlockParticleOption BLUE_ICE_SHARD_PARTICLE =
            new BlockParticleOption(ParticleTypes.BLOCK, Blocks.BLUE_ICE.defaultBlockState());

    private record LodgedArrow(ResourceLocation ammoId, int recoverUsed, int maxRecoverCount) {}

    private static final List<ActiveZone> ZONES = new ArrayList<>();
    private static final Map<UUID, EntityAffliction> AFFLICTIONS = new LinkedHashMap<>();
    private static final Map<UUID, List<LodgedArrow>> LODGED_ARROWS = new LinkedHashMap<>();

    public static void spawnRecoverableDrop(ServerLevel level, Vec3 pos, @Nullable ResourceLocation ammoId,
                                            int count, int pickupDelay) {
        spawnRecoverableDrop(level, pos, ammoId, count, pickupDelay, 0, 0);
    }

    public static void spawnRecoverableDrop(ServerLevel level, Vec3 pos, @Nullable ResourceLocation ammoId,
                                            int count, int pickupDelay, int recoverUsed, int maxRecoverCount) {
        if (level == null || pos == null || ammoId == null || count <= 0) return;
        ItemStack stack = ChargeWeaponAmmoHelper.createAmmoStack(ammoId, count, recoverUsed, maxRecoverCount);
        if (stack.isEmpty()) return;
        ItemEntity drop = new ItemEntity(level, pos.x, pos.y, pos.z, stack);
        drop.setDeltaMovement(
                (level.random.nextDouble() - 0.5) * 0.08,
                0.14,
                (level.random.nextDouble() - 0.5) * 0.08);
        drop.setPickUpDelay(Math.max(0, pickupDelay));
        level.addFreshEntity(drop);
    }

    public static void recordOrDropFromEntity(ServerLevel level, LivingEntity target, @Nullable ResourceLocation ammoId) {
        recordOrDropFromEntity(level, target, ammoId, 0, 0);
    }

    public static void recordOrDropFromEntity(ServerLevel level, LivingEntity target, @Nullable ResourceLocation ammoId,
                                              int recoverUsed, int maxRecoverCount) {
        if (level == null || target == null || ammoId == null) return;
        if (!target.isAlive() || target.isDeadOrDying()) {
            spawnRecoverableDrop(level, target.position().add(0.0, 0.25, 0.0), ammoId, 1, 8,
                    recoverUsed, maxRecoverCount);
            return;
        }
        UUID id = target.getUUID();
        List<LodgedArrow> lodged = LODGED_ARROWS.get(id);
        if (lodged == null) {
            if (LODGED_ARROWS.size() >= MAX_LODGED_ENTITIES) {
                Iterator<UUID> it = LODGED_ARROWS.keySet().iterator();
                if (it.hasNext()) {
                    it.next();
                    it.remove();
                }
            }
            lodged = new ArrayList<>();
            LODGED_ARROWS.put(id, lodged);
        }
        if (lodged.size() < MAX_LODGED_PER_ENTITY) {
            lodged.add(new LodgedArrow(ammoId, recoverUsed, maxRecoverCount));
        }
    }

    @SubscribeEvent
    public static void onLivingDeath(LivingDeathEvent event) {
        LivingEntity entity = event.getEntity();
        if (entity == null || !(entity.level() instanceof ServerLevel sl)) return;
        List<LodgedArrow> lodged = LODGED_ARROWS.remove(entity.getUUID());
        if (lodged == null || lodged.isEmpty()) return;
        Map<LodgedArrow, Integer> counts = new LinkedHashMap<>();
        for (LodgedArrow arrow : lodged) {
            counts.merge(arrow, 1, Integer::sum);
        }
        Vec3 dropPos = entity.position().add(0.0, 0.25, 0.0);
        for (Map.Entry<LodgedArrow, Integer> e : counts.entrySet()) {
            LodgedArrow a = e.getKey();
            spawnRecoverableDrop(sl, dropPos, a.ammoId(), e.getValue(), 8, a.recoverUsed(), a.maxRecoverCount());
        }
    }

    private static final class ActiveZone {
        final ResourceKey<Level> dimension;
        Vec3 pos;
        @Nullable final UUID attachedEntityId;
        @Nullable final UUID ownerId;
        final ChargeWeaponConfig.EffectSpec spec;
        @Nullable final ResourceLocation impactSound;
        final float chargeRatio;
        int delayRemaining;
        int ticksRemaining;
        int tickAge;

        ActiveZone(ResourceKey<Level> dimension, Vec3 pos, @Nullable UUID attachedEntityId,
                   @Nullable UUID ownerId, ChargeWeaponConfig.EffectSpec spec,
                   @Nullable ResourceLocation impactSound, float chargeRatio, int delayRemaining, int ticksRemaining) {
            this.dimension = dimension;
            this.pos = pos;
            this.attachedEntityId = attachedEntityId;
            this.ownerId = ownerId;
            this.spec = spec;
            this.impactSound = impactSound;
            this.chargeRatio = chargeRatio;
            this.delayRemaining = delayRemaining;
            this.ticksRemaining = ticksRemaining;
        }
    }

    private static final class EntityAffliction {
        final ResourceKey<Level> dimension;
        final UUID entityId;
        @Nullable UUID ownerId;
        ChargeWeaponConfig.EffectType type;
        boolean hardFreeze;
        int rootTicksRemaining;
        int ticksRemaining;
        int tickAge;
        int targetFreezeTicks;
        float tickDamage;
        int tickInterval;

        EntityAffliction(ResourceKey<Level> dimension, UUID entityId, @Nullable UUID ownerId,
                         ChargeWeaponConfig.EffectType type, boolean hardFreeze, int rootTicks,
                         int totalTicks, int targetFreezeTicks, float tickDamage, int tickInterval) {
            this.dimension = dimension;
            this.entityId = entityId;
            this.ownerId = ownerId;
            this.type = type;
            this.hardFreeze = hardFreeze;
            this.rootTicksRemaining = rootTicks;
            this.ticksRemaining = totalTicks;
            this.targetFreezeTicks = targetFreezeTicks;
            this.tickDamage = tickDamage;
            this.tickInterval = Math.max(5, tickInterval);
        }
    }

    /**
     * Runs at HEAD of {@code EntityKineticBullet.onHitEntity} BEFORE TaCZ applies fatal damage so
     * incendiary arrows ignite mobs prior to death (dropping cooked meat just like vanilla Flame
     * bows) and cryo arrows prime freeze state immediately.
     */
    public static void preparePreHit(ServerLevel level, @Nullable Entity directTarget, ChargeArrowData arrowData) {
        if (level == null || directTarget == null || arrowData == null) return;
        ChargeWeaponConfig.EffectSpec spec = arrowData.serverEffectSpec;
        if (spec == null) return;
        if (spec.type == ChargeWeaponConfig.EffectType.BURN) {
            directTarget.setSecondsOnFire(Math.max(5, spec.fireSeconds));
        } else if (spec.type == ChargeWeaponConfig.EffectType.ICE && directTarget instanceof LivingEntity living) {
            living.setTicksFrozen(Math.max(living.getTicksFrozen(), Math.max(160, spec.freezeTicks)));
        }
    }

    public static void triggerImpact(ServerLevel level, Vec3 hitPos, @Nullable Entity directTarget,
                                     @Nullable Entity owner, ChargeArrowData arrowData) {
        if (level == null || hitPos == null || arrowData == null) return;
        ChargeWeaponConfig.EffectSpec spec = arrowData.serverEffectSpec;
        if (spec == null) return;
        UUID ownerId = owner != null ? owner.getUUID() : arrowData.shooterUuid;
        float chargeScale = 0.65f + 0.35f * arrowData.chargeRatio;

        switch (spec.type) {
            case NORMAL -> {
                sendLongParticles(level, ParticleTypes.CRIT, hitPos.x, hitPos.y, hitPos.z, 8, 0.18, 0.18, 0.18, 0.18);
            }
            case PENETRATE -> {
                sendLongParticles(level, ParticleTypes.ELECTRIC_SPARK, hitPos.x, hitPos.y, hitPos.z, 18, 0.28, 0.28, 0.28, 0.26);
                sendLongParticles(level, ParticleTypes.CRIT, hitPos.x, hitPos.y, hitPos.z, 12, 0.20, 0.20, 0.20, 0.25);
                sendLongParticles(level, PIERCE_DUST, hitPos.x, hitPos.y, hitPos.z, 10, 0.25, 0.25, 0.25, 0.04);
                level.playSound(null, hitPos.x, hitPos.y, hitPos.z, SoundEvents.TRIDENT_HIT, SoundSource.PLAYERS, 0.80f, 1.35f);
                if (directTarget instanceof LivingEntity living && living.isAlive()) {
                    living.addEffect(new MobEffectInstance(MobEffects.GLOWING, 60, 0, false, false));
                    if (arrowData.pierceHits > 0 && spec.bonusPierceDamage > 0f) {
                        float bonus = arrowData.damageOverride * spec.bonusPierceDamage * Math.min(3, arrowData.pierceHits);
                        if (bonus > 0.5f) {
                            living.invulnerableTime = 0;
                            living.hurt(makeDamageSource(level, owner, false), bonus);
                        }
                    }
                }
            }
            case EXPLOSION -> {
                if (spec.delayTicks <= 0) {
                    detonateExplosion(level, hitPos, owner, spec, arrowData.impactSound, chargeScale);
                } else {
                    UUID attachId = directTarget != null && directTarget.isAlive() ? directTarget.getUUID() : null;
                    sendLongParticles(level, EXPLOSION_WARN_DUST, hitPos.x, hitPos.y, hitPos.z, 12, 0.18, 0.18, 0.18, 0.04);
                    sendLongParticles(level, ParticleTypes.FLAME, hitPos.x, hitPos.y, hitPos.z, 8, 0.15, 0.15, 0.15, 0.06);
                    if (arrowData.impactSound == null) {
                        level.playSound(null, hitPos.x, hitPos.y, hitPos.z, SoundEvents.TNT_PRIMED, SoundSource.PLAYERS, 0.95f, 1.35f);
                    } else {
                        level.playSound(null, hitPos.x, hitPos.y, hitPos.z, SoundEvents.ARROW_HIT, SoundSource.PLAYERS, 0.65f, 1.30f);
                    }
                    enqueueZone(new ActiveZone(level.dimension(), hitPos, attachId, ownerId, spec,
                            arrowData.impactSound, chargeScale, spec.delayTicks, 0));
                }
            }
            case BURN -> {
                sendLongParticles(level, ParticleTypes.LAVA, hitPos.x, hitPos.y + 0.2, hitPos.z, 22, 0.65, 0.35, 0.65, 0.12);
                sendLongParticles(level, ParticleTypes.FLAME, hitPos.x, hitPos.y + 0.25, hitPos.z, 38, 0.90, 0.40, 0.90, 0.09);
                sendLongParticles(level, ParticleTypes.CAMPFIRE_COSY_SMOKE, hitPos.x, hitPos.y + 0.35, hitPos.z, 10, 0.50, 0.25, 0.50, 0.03);
                playImpactSound(level, hitPos, arrowData.impactSound, SoundEvents.FIRECHARGE_USE, 1.15f, 0.95f, 48f);
                if (TmlCommonConfig.burnIgniteBlocks()) {
                    igniteBlocksInRadius(level, hitPos, Math.min(3.5f, spec.radius));
                }
                applyBurnImpact(level, hitPos, directTarget, owner, ownerId, spec, chargeScale, true);
                enqueueZone(new ActiveZone(level.dimension(), hitPos, null, ownerId, spec,
                        arrowData.impactSound, chargeScale, 0, Math.max(20, spec.durationTicks)));
            }
            case ICE -> {
                sendLongParticles(level, ParticleTypes.SNOWFLAKE, hitPos.x, hitPos.y + 0.3, hitPos.z, 46, 1.15, 0.55, 1.15, 0.14);
                sendLongParticles(level, ParticleTypes.ITEM_SNOWBALL, hitPos.x, hitPos.y + 0.3, hitPos.z, 24, 0.95, 0.45, 0.95, 0.16);
                sendLongParticles(level, ICE_SHARD_PARTICLE, hitPos.x, hitPos.y + 0.35, hitPos.z, 32, 0.90, 0.50, 0.90, 0.20);
                sendLongParticles(level, BLUE_ICE_SHARD_PARTICLE, hitPos.x, hitPos.y + 0.35, hitPos.z, 20, 0.75, 0.45, 0.75, 0.18);
                sendLongParticles(level, ICE_DUST, hitPos.x, hitPos.y + 0.35, hitPos.z, 22, 1.05, 0.45, 1.05, 0.05);
                playImpactSound(level, hitPos, arrowData.impactSound, SoundEvents.GLASS_BREAK, 1.25f, 1.12f, 48f);
                applyIceImpact(level, hitPos, directTarget, owner, ownerId, spec, chargeScale, true);
                enqueueZone(new ActiveZone(level.dimension(), hitPos, null, ownerId, spec,
                        arrowData.impactSound, chargeScale, 0, Math.max(20, spec.durationTicks)));
            }
            case VENOM -> {
                sendLongParticles(level, ParticleTypes.SNEEZE, hitPos.x, hitPos.y + 0.3, hitPos.z, 32, 0.95, 0.45, 0.95, 0.09);
                sendLongParticles(level, ParticleTypes.ITEM_SLIME, hitPos.x, hitPos.y + 0.3, hitPos.z, 24, 0.85, 0.45, 0.85, 0.16);
                sendLongParticles(level, VENOM_DUST, hitPos.x, hitPos.y + 0.35, hitPos.z, 34, 1.10, 0.45, 1.10, 0.04);
                playImpactSound(level, hitPos, arrowData.impactSound, SoundEvents.SPLASH_POTION_BREAK, 1.15f, 0.85f, 48f);
                applyVenomImpact(level, hitPos, directTarget, owner, ownerId, spec, chargeScale, true);
                enqueueZone(new ActiveZone(level.dimension(), hitPos, null, ownerId, spec,
                        arrowData.impactSound, chargeScale, 0, Math.max(20, spec.durationTicks)));
            }
        }
    }

    private static void enqueueZone(ActiveZone zone) {
        if (ZONES.size() >= MAX_ACTIVE_ZONES) {
            ZONES.remove(0);
        }
        ZONES.add(zone);
    }

    private static void applyOrRefreshAffliction(ServerLevel level, LivingEntity target, @Nullable UUID ownerId,
                                                 ChargeWeaponConfig.EffectType type, boolean hardFreeze,
                                                 int rootTicks, int totalTicks, int targetFreezeTicks,
                                                 float tickDamage, int tickInterval) {
        if (target == null || !target.isAlive()) return;
        UUID id = target.getUUID();
        EntityAffliction existing = AFFLICTIONS.get(id);
        if (existing != null && existing.type == type) {
            existing.ownerId = ownerId != null ? ownerId : existing.ownerId;
            existing.hardFreeze = existing.hardFreeze || hardFreeze;
            existing.rootTicksRemaining = Math.max(existing.rootTicksRemaining, rootTicks);
            existing.ticksRemaining = Math.max(existing.ticksRemaining, totalTicks);
            existing.targetFreezeTicks = Math.max(existing.targetFreezeTicks, targetFreezeTicks);
            existing.tickDamage = Math.max(existing.tickDamage, tickDamage);
            return;
        }
        if (AFFLICTIONS.size() >= MAX_AFFLICTED_ENTITIES) {
            Iterator<UUID> it = AFFLICTIONS.keySet().iterator();
            if (it.hasNext()) {
                it.next();
                it.remove();
            }
        }
        AFFLICTIONS.put(id, new EntityAffliction(
                level.dimension(), id, ownerId, type, hardFreeze, rootTicks,
                totalTicks, targetFreezeTicks, tickDamage, tickInterval));
    }

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        if (ZONES.isEmpty() && AFFLICTIONS.isEmpty()) return;
        MinecraftServer server = event.getServer();
        if (server == null) return;

        // 1. Tick delayed explosions & ground elemental pools
        Iterator<ActiveZone> zoneIt = ZONES.iterator();
        while (zoneIt.hasNext()) {
            ActiveZone z = zoneIt.next();
            ServerLevel level = server.getLevel(z.dimension);
            if (level == null) {
                zoneIt.remove();
                continue;
            }
            Entity owner = z.ownerId == null ? null : level.getEntity(z.ownerId);

            if (z.delayRemaining > 0) {
                if (z.attachedEntityId != null) {
                    Entity attached = level.getEntity(z.attachedEntityId);
                    if (attached != null && attached.isAlive()) {
                        z.pos = attached.position().add(0, attached.getBbHeight() * 0.55, 0);
                    }
                }
                if ((z.delayRemaining & 1) == 0) {
                    sendLongParticles(level, EXPLOSION_WARN_DUST, z.pos.x, z.pos.y + 0.15, z.pos.z, 6, 0.20, 0.20, 0.20, 0.02);
                    sendLongParticles(level, ParticleTypes.FLAME, z.pos.x, z.pos.y + 0.15, z.pos.z, 3, 0.12, 0.12, 0.12, 0.04);
                }
                z.delayRemaining--;
                if (z.delayRemaining <= 0) {
                    detonateExplosion(level, z.pos, owner, z.spec, z.impactSound, z.chargeRatio);
                    zoneIt.remove();
                }
                continue;
            }

            if (z.ticksRemaining <= 0) {
                zoneIt.remove();
                continue;
            }

            z.tickAge++;
            z.ticksRemaining--;
            tickPersistentZone(level, z, owner);
        }

        // 2. Tick per-entity clinging elemental afflictions (frozen solid, blazing, venom corrosion)
        Iterator<Map.Entry<UUID, EntityAffliction>> affIt = AFFLICTIONS.entrySet().iterator();
        while (affIt.hasNext()) {
            EntityAffliction af = affIt.next().getValue();
            ServerLevel level = server.getLevel(af.dimension);
            if (level == null) {
                affIt.remove();
                continue;
            }
            Entity ent = level.getEntity(af.entityId);
            if (!(ent instanceof LivingEntity target) || !target.isAlive() || af.ticksRemaining <= 0) {
                if (ent instanceof LivingEntity living && living.isAlive()
                        && af.type == ChargeWeaponConfig.EffectType.ICE && af.hardFreeze) {
                    // Shatter burst as freeze wears off
                    sendLongParticles(level, ICE_SHARD_PARTICLE,
                            living.getX(), living.getY() + living.getBbHeight() * 0.5, living.getZ(),
                            14, living.getBbWidth() * 0.45, living.getBbHeight() * 0.35, living.getBbWidth() * 0.45, 0.14);
                    level.playSound(null, living.getX(), living.getY(), living.getZ(),
                            SoundEvents.GLASS_BREAK, SoundSource.PLAYERS, 0.60f, 1.45f);
                }
                affIt.remove();
                continue;
            }

            af.tickAge++;
            af.ticksRemaining--;
            Entity owner = af.ownerId == null ? null : level.getEntity(af.ownerId);
            tickEntityAffliction(level, target, owner, af);
        }
    }

    private static void tickEntityAffliction(ServerLevel level, LivingEntity target,
                                             @Nullable Entity owner, EntityAffliction af) {
        double cx = target.getX();
        double cy = target.getY() + target.getBbHeight() * 0.5;
        double cz = target.getZ();
        double spreadXZ = Math.max(0.28, target.getBbWidth() * 0.52);
        double spreadY = Math.max(0.32, target.getBbHeight() * 0.42);

        switch (af.type) {
            case ICE -> {
                // Keep vanilla freeze ticks pinned so shivering animation stays active (fights -2/tick decay)
                if (target.getTicksFrozen() < af.targetFreezeTicks) {
                    target.setTicksFrozen(af.targetFreezeTicks);
                }
                // True freeze-in-place for non-boss entities during hard freeze window
                if (af.hardFreeze && af.rootTicksRemaining > 0) {
                    af.rootTicksRemaining--;
                    if (isFreezableNonBoss(target)) {
                        Vec3 vel = target.getDeltaMovement();
                        target.setDeltaMovement(0.0, Math.min(vel.y, 0.0), 0.0);
                        target.hurtMarked = true;
                    }
                }
                if ((af.tickAge % 2) == 0) {
                    sendLongParticles(level, ParticleTypes.SNOWFLAKE, cx, cy, cz, 4, spreadXZ, spreadY, spreadXZ, 0.02);
                    sendLongParticles(level, ICE_DUST, cx, cy, cz, 3, spreadXZ, spreadY, spreadXZ, 0.01);
                }
                if ((af.tickAge % 6) == 0) {
                    sendLongParticles(level, BLUE_ICE_SHARD_PARTICLE, cx, cy, cz, 4, spreadXZ, spreadY, spreadXZ, 0.04);
                }
                if (af.tickDamage > 0f && (af.tickAge % Math.max(16, af.tickInterval)) == 0) {
                    target.hurt(makeFreezeSource(level, owner), af.tickDamage);
                    level.playSound(null, cx, cy, cz, SoundEvents.PLAYER_HURT_FREEZE, SoundSource.PLAYERS, 0.55f, 1.15f);
                }
            }
            case BURN -> {
                if (target.isInWaterRainOrBubble()) {
                    // Water extinguishes the blaze cleanly
                    af.ticksRemaining = 0;
                    sendLongParticles(level, ParticleTypes.SMOKE, cx, cy, cz, 8, spreadXZ, spreadY, spreadXZ, 0.04);
                    return;
                }
                if (target.getRemainingFireTicks() < 30) {
                    target.setSecondsOnFire(2);
                }
                if ((af.tickAge % 2) == 0) {
                    sendLongParticles(level, ParticleTypes.FLAME, cx, cy, cz, 4, spreadXZ, spreadY, spreadXZ, 0.03);
                }
                if ((af.tickAge % 5) == 0) {
                    sendLongParticles(level, ParticleTypes.LAVA, cx, cy, cz, 2, spreadXZ * 0.7, spreadY * 0.7, spreadXZ * 0.7, 0.04);
                    sendLongParticles(level, ParticleTypes.SMOKE, cx, cy + spreadY * 0.6, cz, 2, spreadXZ * 0.5, 0.15, spreadXZ * 0.5, 0.02);
                }
                if (af.tickDamage > 0f && !target.fireImmune() && (af.tickAge % Math.max(14, af.tickInterval)) == 0) {
                    target.hurt(makeFireSource(level, owner), af.tickDamage);
                }
            }
            case VENOM -> {
                if ((af.tickAge % 2) == 0) {
                    sendLongParticles(level, VENOM_DUST, cx, cy, cz, 4, spreadXZ, spreadY, spreadXZ, 0.02);
                }
                if ((af.tickAge % 5) == 0) {
                    sendLongParticles(level, ParticleTypes.SNEEZE, cx, cy, cz, 2, spreadXZ, spreadY, spreadXZ, 0.03);
                    sendLongParticles(level, ParticleTypes.ITEM_SLIME, cx, cy, cz, 2, spreadXZ * 0.8, spreadY * 0.6, spreadXZ * 0.8, 0.06);
                }
                if (af.tickDamage > 0f && (af.tickAge % Math.max(15, af.tickInterval)) == 0) {
                    target.hurt(makeDamageSource(level, owner, true), af.tickDamage);
                }
            }
            default -> {}
        }
    }

    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        ZONES.clear();
        AFFLICTIONS.clear();
        LODGED_ARROWS.clear();
    }

    private static void detonateExplosion(ServerLevel level, Vec3 pos, @Nullable Entity owner,
                                          ChargeWeaponConfig.EffectSpec spec, @Nullable ResourceLocation impactSound,
                                          float chargeScale) {
        boolean destroyBlocks = TmlCommonConfig.explosionDestroyBlocks();
        float radius = Math.max(1.0f, spec.radius);
        sendLongParticles(level, ParticleTypes.EXPLOSION_EMITTER, pos.x, pos.y + 0.25, pos.z, 1, 0, 0, 0, 0);
        sendLongParticles(level, ParticleTypes.EXPLOSION, pos.x, pos.y + 0.3, pos.z, 6, radius * 0.35, 0.4, radius * 0.35, 0.05);
        sendLongParticles(level, ParticleTypes.FLAME, pos.x, pos.y + 0.3, pos.z, 26, radius * 0.3, 0.35, radius * 0.3, 0.16);
        sendLongParticles(level, ParticleTypes.LARGE_SMOKE, pos.x, pos.y + 0.4, pos.z, 16, radius * 0.35, 0.4, radius * 0.35, 0.06);
        playImpactSound(level, pos, impactSound, SoundEvents.GENERIC_EXPLODE, 1.35f, 0.95f, 64f);

        if (destroyBlocks) {
            level.explode(owner, pos.x, pos.y, pos.z, Math.min(4.0f, radius * 0.7f),
                    false, Level.ExplosionInteraction.TNT);
        }

        AABB box = new AABB(pos.x - radius, pos.y - radius, pos.z - radius,
                pos.x + radius, pos.y + radius, pos.z + radius);
        List<LivingEntity> targets = level.getEntitiesOfClass(LivingEntity.class, box, Entity::isAlive);
        DamageSource src = makeExplosionSource(level, owner);
        for (LivingEntity target : targets) {
            double dist = entityBodyCenter(target).distanceTo(pos);
            if (dist > radius) continue;
            double falloff = 1.0 - (dist / radius) * 0.65;
            float dmg = (float) (spec.aoeDamage * chargeScale * falloff);
            if (owner != null && target == owner) {
                dmg = Math.min(dmg * 0.35f, 6.0f);
            }
            if (dmg > 0.5f) {
                target.invulnerableTime = 0;
                target.hurt(src, dmg);
            }
            if (spec.knockback > 0f) {
                Vec3 dir = entityBodyCenter(target).subtract(pos);
                double len = dir.length();
                Vec3 push = len > 1e-4 ? dir.scale(1.0 / len) : new Vec3(0, 1, 0);
                double kb = spec.knockback * falloff;
                target.push(push.x * kb, Math.max(0.22, push.y * kb + 0.25), push.z * kb);
                target.hurtMarked = true;
            }
        }
    }

    private static void tickPersistentZone(ServerLevel level, ActiveZone z, @Nullable Entity owner) {
        float r = z.spec.radius;
        boolean doParticles = (z.tickAge % 2) == 0;
        boolean doDamage = (z.tickAge % z.spec.tickInterval) == 0;

        switch (z.spec.type) {
            case BURN -> {
                if (doParticles) {
                    int n = 7;
                    for (int i = 0; i < n; i++) {
                        double ang = level.random.nextDouble() * Math.PI * 2.0;
                        double rad = Math.sqrt(level.random.nextDouble()) * r;
                        double px = z.pos.x + Math.cos(ang) * rad;
                        double pz = z.pos.z + Math.sin(ang) * rad;
                        double py = z.pos.y + 0.1 + level.random.nextDouble() * 0.45;
                        sendLongParticles(level, ParticleTypes.FLAME, px, py, pz, 1, 0.08, 0.10, 0.08, 0.025);
                    }
                    if ((z.tickAge % 6) == 0) {
                        sendLongParticles(level, ParticleTypes.CAMPFIRE_COSY_SMOKE, z.pos.x, z.pos.y + 0.4, z.pos.z,
                                2, r * 0.4, 0.2, r * 0.4, 0.015);
                    }
                }
                if (doDamage) {
                    applyBurnImpact(level, z.pos, null, owner, z.ownerId, z.spec, z.chargeRatio, false);
                }
            }
            case ICE -> {
                if (doParticles) {
                    int n = 9;
                    for (int i = 0; i < n; i++) {
                        double ang = level.random.nextDouble() * Math.PI * 2.0;
                        double rad = Math.sqrt(level.random.nextDouble()) * r;
                        double px = z.pos.x + Math.cos(ang) * rad;
                        double pz = z.pos.z + Math.sin(ang) * rad;
                        double py = z.pos.y + 0.15 + level.random.nextDouble() * 1.1;
                        sendLongParticles(level, ParticleTypes.SNOWFLAKE, px, py, pz, 1, 0.1, 0.05, 0.1, 0.015);
                    }
                    if ((z.tickAge % 4) == 0) {
                        sendLongParticles(level, ICE_DUST, z.pos.x, z.pos.y + 0.25, z.pos.z,
                                5, r * 0.48, 0.18, r * 0.48, 0.02);
                    }
                }
                if (doDamage) {
                    applyIceImpact(level, z.pos, null, owner, z.ownerId, z.spec, z.chargeRatio, false);
                }
            }
            case VENOM -> {
                if (doParticles) {
                    int n = 8;
                    for (int i = 0; i < n; i++) {
                        double ang = level.random.nextDouble() * Math.PI * 2.0;
                        double rad = Math.sqrt(level.random.nextDouble()) * r;
                        double px = z.pos.x + Math.cos(ang) * rad;
                        double pz = z.pos.z + Math.sin(ang) * rad;
                        double py = z.pos.y + 0.15 + level.random.nextDouble() * 0.85;
                        sendLongParticles(level, VENOM_DUST, px, py, pz, 1, 0.12, 0.12, 0.12, 0.02);
                    }
                    if ((z.tickAge % 4) == 0) {
                        sendLongParticles(level, ParticleTypes.SNEEZE, z.pos.x, z.pos.y + 0.35, z.pos.z,
                                4, r * 0.45, 0.25, r * 0.45, 0.015);
                    }
                }
                if (doDamage) {
                    applyVenomImpact(level, z.pos, null, owner, z.ownerId, z.spec, z.chargeRatio, false);
                }
            }
            default -> {}
        }
    }

    private static void applyBurnImpact(ServerLevel level, Vec3 pos, @Nullable Entity directTarget,
                                        @Nullable Entity owner, @Nullable UUID ownerId,
                                        ChargeWeaponConfig.EffectSpec spec, float chargeScale, boolean initialImpact) {
        float r = spec.radius;
        AABB box = new AABB(pos.x - r, pos.y - 2.0, pos.z - r, pos.x + r, pos.y + 3.0, pos.z + r);
        DamageSource src = makeFireSource(level, owner);
        List<LivingEntity> candidates = new ArrayList<>(level.getEntitiesOfClass(LivingEntity.class, box, Entity::isAlive));
        if (directTarget instanceof LivingEntity directLiving && directLiving.isAlive() && !candidates.contains(directLiving)) {
            candidates.add(directLiving);
        }
        int fireSec = Math.max(4, spec.fireSeconds);
        for (LivingEntity target : candidates) {
            if (owner != null && target == owner) continue;
            boolean isDirect = (target == directTarget);
            if (!isDirect && horizontalDistSq(target, pos) > r * r) continue;
            target.setSecondsOnFire(fireSec);
            applyOrRefreshAffliction(level, target, ownerId, ChargeWeaponConfig.EffectType.BURN,
                    false, 0, fireSec * 20, 0, Math.max(1.5f, spec.tickDamage * 0.65f * chargeScale), 20);
            if (spec.tickDamage > 0f && !target.fireImmune()) {
                if (initialImpact) {
                    target.invulnerableTime = 0;
                }
                target.hurt(src, spec.tickDamage * chargeScale);
            }
        }
    }

    private static void applyIceImpact(ServerLevel level, Vec3 pos, @Nullable Entity directTarget,
                                       @Nullable Entity owner, @Nullable UUID ownerId,
                                       ChargeWeaponConfig.EffectSpec spec, float chargeScale, boolean initialImpact) {
        float r = spec.radius;
        AABB box = new AABB(pos.x - r, pos.y - 2.2, pos.z - r, pos.x + r, pos.y + 3.2, pos.z + r);
        DamageSource src = makeFreezeSource(level, owner);
        List<LivingEntity> candidates = new ArrayList<>(level.getEntitiesOfClass(LivingEntity.class, box, Entity::isAlive));
        if (directTarget instanceof LivingEntity directLiving && directLiving.isAlive() && !candidates.contains(directLiving)) {
            candidates.add(directLiving);
        }
        for (LivingEntity target : candidates) {
            if (owner != null && target == owner) continue;
            boolean isDirect = (target == directTarget);
            double dist = entityBodyCenter(target).distanceTo(pos);
            if (!isDirect && dist > r && horizontalDistSq(target, pos) > r * r) continue;
            boolean inCore = isDirect || dist <= spec.freezeRadius;

            int slowAmp = inCore ? (isFreezableNonBoss(target) ? 6 : Math.min(4, spec.slowAmplifier)) : spec.slowAmplifier;
            int slowDur = inCore ? 70 : 50;
            target.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, slowDur, slowAmp, false, true));
            if (inCore) {
                target.addEffect(new MobEffectInstance(MobEffects.DIG_SLOWDOWN, slowDur, 2, false, true));
            }
            int freezeVal = Math.max(180, inCore ? spec.freezeTicks : Math.max(160, spec.freezeTicks - 40));
            target.setTicksFrozen(Math.max(target.getTicksFrozen(), freezeVal));
            applyOrRefreshAffliction(level, target, ownerId, ChargeWeaponConfig.EffectType.ICE,
                    inCore, inCore ? 50 : 0, inCore ? 70 : 45, freezeVal,
                    Math.max(1.5f, spec.tickDamage * chargeScale), 20);

            float dmg = initialImpact ? spec.burstDamage * chargeScale : spec.tickDamage * chargeScale;
            if (dmg > 0f) {
                if (initialImpact) {
                    target.invulnerableTime = 0;
                }
                target.hurt(src, dmg);
            }
            if (initialImpact && inCore) {
                Vec3 center = entityBodyCenter(target);
                sendLongParticles(level, BLUE_ICE_SHARD_PARTICLE, center.x, center.y, center.z,
                        18, target.getBbWidth() * 0.55, target.getBbHeight() * 0.45, target.getBbWidth() * 0.55, 0.14);
                sendLongParticles(level, ParticleTypes.SNOWFLAKE, center.x, center.y, center.z,
                        20, target.getBbWidth() * 0.65, target.getBbHeight() * 0.50, target.getBbWidth() * 0.65, 0.08);
            }
        }
    }

    private static void applyVenomImpact(ServerLevel level, Vec3 pos, @Nullable Entity directTarget,
                                         @Nullable Entity owner, @Nullable UUID ownerId,
                                         ChargeWeaponConfig.EffectSpec spec, float chargeScale, boolean initialImpact) {
        float r = spec.radius;
        AABB box = new AABB(pos.x - r, pos.y - 2.0, pos.z - r, pos.x + r, pos.y + 3.0, pos.z + r);
        DamageSource src = makeDamageSource(level, owner, true);
        List<LivingEntity> candidates = new ArrayList<>(level.getEntitiesOfClass(LivingEntity.class, box, Entity::isAlive));
        if (directTarget instanceof LivingEntity directLiving && directLiving.isAlive() && !candidates.contains(directLiving)) {
            candidates.add(directLiving);
        }
        int dur = Math.max(60, spec.poisonTicks);
        for (LivingEntity target : candidates) {
            if (owner != null && target == owner) continue;
            boolean isDirect = (target == directTarget);
            if (!isDirect && horizontalDistSq(target, pos) > r * r) continue;

            if (target.getMobType() == MobType.UNDEAD) {
                // Undead mobs are immune to vanilla Poison; apply Wither corrosion + Weakness instead
                target.addEffect(new MobEffectInstance(MobEffects.WITHER, Math.min(80, dur), 0, false, true));
            } else {
                target.addEffect(new MobEffectInstance(MobEffects.POISON, dur,
                        Math.max(1, spec.poisonAmplifier), false, true));
            }
            target.addEffect(new MobEffectInstance(MobEffects.WEAKNESS, dur, 0, false, true));
            applyOrRefreshAffliction(level, target, ownerId, ChargeWeaponConfig.EffectType.VENOM,
                    false, 0, dur, 0, Math.max(1.5f, spec.tickDamage * 0.70f * chargeScale), 20);
            if (spec.tickDamage > 0f) {
                if (initialImpact) {
                    target.invulnerableTime = 0;
                }
                target.hurt(src, spec.tickDamage * chargeScale);
            }
        }
    }

    private static boolean isFreezableNonBoss(LivingEntity target) {
        return target.canChangeDimensions() && target.getMaxHealth() < 150.0f;
    }

    private static Vec3 entityBodyCenter(LivingEntity entity) {
        return new Vec3(entity.getX(), entity.getY() + entity.getBbHeight() * 0.5, entity.getZ());
    }

    private static double horizontalDistSq(LivingEntity entity, Vec3 pos) {
        double dx = entity.getX() - pos.x;
        double dz = entity.getZ() - pos.z;
        return dx * dx + dz * dz;
    }

    private static void sendLongParticles(ServerLevel level, ParticleOptions particle,
                                          double x, double y, double z, int count,
                                          double dx, double dy, double dz, double speed) {
        for (ServerPlayer sp : level.players()) {
            if (sp.distanceToSqr(x, y, z) <= PARTICLE_VIEW_RANGE_SQ) {
                level.sendParticles(sp, particle, true, x, y, z, count, dx, dy, dz, speed);
            }
        }
    }

    private static void igniteBlocksInRadius(ServerLevel level, Vec3 pos, float radius) {
        int r = Math.max(1, Math.min(3, Math.round(radius * 0.7f)));
        BlockPos center = BlockPos.containing(pos);
        for (int dx = -r; dx <= r; dx++) {
            for (int dz = -r; dz <= r; dz++) {
                if (dx * dx + dz * dz > r * r + 1) continue;
                for (int dy = -1; dy <= 2; dy++) {
                    BlockPos p = center.offset(dx, dy, dz);
                    if (level.isEmptyBlock(p) && BaseFireBlock.canBePlacedAt(level, p, net.minecraft.core.Direction.UP)) {
                        if (level.random.nextFloat() < 0.55f) {
                            level.setBlockAndUpdate(p, BaseFireBlock.getState(level, p));
                        }
                        break;
                    }
                }
            }
        }
    }

    private static void playImpactSound(ServerLevel level, Vec3 pos, @Nullable ResourceLocation gunpackSound,
                                        SoundEvent vanillaCue, float volume, float vanillaPitch, float range) {
        if (gunpackSound != null) {
            ChargeWeaponNetwork.broadcastWorldSound(level, pos, gunpackSound, volume, 1.0f, range);
        } else {
            level.playSound(null, pos.x, pos.y, pos.z, vanillaCue, SoundSource.PLAYERS, volume, vanillaPitch);
        }
    }

    private static DamageSource makeExplosionSource(ServerLevel level, @Nullable Entity owner) {
        return level.damageSources().explosion(owner, owner);
    }

    private static DamageSource makeFireSource(ServerLevel level, @Nullable Entity owner) {
        return owner != null ? level.damageSources().indirectMagic(owner, owner) : level.damageSources().onFire();
    }

    private static DamageSource makeFreezeSource(ServerLevel level, @Nullable Entity owner) {
        return level.damageSources().freeze();
    }

    private static DamageSource makeDamageSource(ServerLevel level, @Nullable Entity owner, boolean magic) {
        if (magic) {
            return owner != null ? level.damageSources().indirectMagic(owner, owner) : level.damageSources().magic();
        }
        return owner instanceof LivingEntity living
                ? level.damageSources().mobAttack(living)
                : level.damageSources().generic();
    }
}
