package com.example.taczmeshloader.killfx;

import com.example.taczmeshloader.killicon.KillIconDefinition;
import com.example.taczmeshloader.killicon.KillIconModule;
import com.example.taczmeshloader.killicon.KillIconRegistry;
import com.example.taczmeshloader.killicon.TriggerKillIconS2CPacket;
import com.tacz.guns.api.event.common.EntityHurtByGunEvent;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.entity.EntityKineticBullet;
import me.xjqsh.lrtactical.api.item.IMeleeWeapon;
import me.xjqsh.lrtactical.api.item.IThrowable;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.AreaEffectCloud;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.common.Tags;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.server.ServerStartingEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.LogicalSide;
import net.minecraftforge.fml.ModList;

import javax.annotation.Nullable;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Server-authoritative KillFX evaluator and dispatcher.
 * Exposes pure deterministic {@link #evaluateTriggerDecision} and {@link CooldownAndDedupeTracker}
 * with zero Forge runtime dependencies for unit tests.
 */
public final class KillFxServerHandler {

    public static final KillFxServerHandler INSTANCE = new KillFxServerHandler();
    private static final int MAX_DEDUPE_ENTRIES = 512;
    private static final long DEDUPE_TTL_TICKS = 1200L;
    private static final long THROWN_ICON_TTL_TICKS = 300L;
    public static final int ICON_STREAK_WINDOW_TICKS = 120;
    private static final ResourceLocation EMPTY_ID = ResourceLocation.tryBuild("tacz", "empty");

    private final CooldownAndDedupeTracker tracker = new CooldownAndDedupeTracker();
    private final CooldownAndDedupeTracker iconTracker = new CooldownAndDedupeTracker();
    private final Map<UUID, ThrownIconStamp> recentThrownKillIcons = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<UUID, ThrownIconStamp> eldest) {
            return size() > MAX_DEDUPE_ENTRIES;
        }
    };
    private final Map<UUID, HeadshotStamp> recentGunHeadshots = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<UUID, HeadshotStamp> eldest) {
            return size() > MAX_DEDUPE_ENTRIES;
        }
    };

    private KillFxServerHandler() {}

    @SubscribeEvent
    public void onServerStarting(ServerStartingEvent event) {
        tracker.clear();
        iconTracker.clear();
        synchronized (recentGunHeadshots) {
            recentGunHeadshots.clear();
        }
        synchronized (recentThrownKillIcons) {
            recentThrownKillIcons.clear();
        }
        KillFxRegistry.reloadFromGunpacks();
        KillIconRegistry.reloadFromGunpacks();
    }

    @SubscribeEvent
    public void onServerStopped(ServerStoppedEvent event) {
        tracker.clear();
        iconTracker.clear();
        synchronized (recentGunHeadshots) {
            recentGunHeadshots.clear();
        }
        synchronized (recentThrownKillIcons) {
            recentThrownKillIcons.clear();
        }
        KillFxRegistry.clearServerDatapacks();
        KillIconRegistry.clearServerDatapacks();
    }

    @SubscribeEvent
    public void onEntityJoinLevel(EntityJoinLevelEvent event) {
        if (event == null || event.getLevel() == null || event.getLevel().isClientSide()) return;
        if (ModList.get() == null || !ModList.get().isLoaded("lrtactical")) return;
        Entity entity = event.getEntity();
        ThrowableCompat.captureThrownEntity(entity, event.getLevel().getGameTime(), recentThrownKillIcons);
    }

    @SubscribeEvent
    public void onHurtByGunPre(EntityHurtByGunEvent.Pre event) {
        if (event == null || event.getLogicalSide() != LogicalSide.SERVER) return;
        Entity hurt = event.getHurtEntity();
        LivingEntity attacker = event.getAttacker();
        if (hurt == null || attacker == null) return;
        long nowTick = attacker.level().getGameTime();
        synchronized (recentGunHeadshots) {
            recentGunHeadshots.put(hurt.getUUID(), new HeadshotStamp(attacker.getUUID(), event.isHeadShot(), nowTick));
        }
    }

    @SubscribeEvent
    public void onLivingDeath(LivingDeathEvent event) {
        LivingEntity victim = event.getEntity();
        if (victim == null || victim.level().isClientSide() || !(victim.level() instanceof ServerLevel level)) {
            return;
        }
        ServerPlayer killer = resolveKiller(event.getSource());
        if (killer == null || killer == victim) {
            return;
        }

        WeaponContext weapon = resolveWeaponContext(killer, event.getSource());
        boolean headshot = consumeRecentGunHeadshot(victim.getUUID(), killer.getUUID(), level.getGameTime(), event.getSource());
        tryDispatchKillFx(level, victim, killer, weapon);
        tryDispatchKillIcon(level, victim, killer, weapon, headshot);
    }

    private void tryDispatchKillFx(ServerLevel level, LivingEntity victim, ServerPlayer killer, WeaponContext weapon) {
        if (weapon.throwableOnly) {
            return;
        }
        if (weapon.weaponId == null) {
            boolean allowedByDisplay = weapon.displayId != null
                    && KillFxRegistry.supportsKillFxSlot(null, weapon.displayId);
            if (!allowedByDisplay && !KillFxRegistry.isTestOverrideAllowed(weapon.nbtOverrideEffectId)) {
                return;
            }
        } else if (!KillFxRegistry.supportsKillFxSlot(weapon.weaponId, weapon.displayId)) {
            return;
        }
        KillFxRegistry.ResolvedEffect resolved = KillFxRegistry.resolveForWeapon(
                weapon.weaponId, weapon.displayId, weapon.skinId, weapon.nbtOverrideEffectId);
        if (resolved == null) {
            return;
        }

        KillFxDefinition def = resolved.definition();
        boolean victimIsHostile = isHostileEntity(victim);
        int otherHostiles = computeOtherHostilesIfNeeded(def, level, victim, victimIsHostile);
        boolean singleplayer = level.getServer() == null || !level.getServer().isPublished();

        KillContext ctx = new KillContext(
                level.dimension().location().toString(),
                victim.getUUID(),
                victim instanceof Player,
                victim.canChangeDimensions(),
                victim.getType().is(Tags.EntityTypes.BOSSES),
                victim.getMaxHealth(),
                victim.hasCustomName(),
                victimIsHostile,
                otherHostiles,
                singleplayer,
                level.getGameTime(),
                killer.getUUID());

        TriggerDecision decision = evaluateTriggerDecision(
                def, ctx, tracker, TriggerPolicy.fromCommonConfig());
        if (decision.outcome() != TriggerOutcome.TRIGGERED) {
            return;
        }

        dispatchPackets(level, victim, killer, def.id, resolved.skinId(), def.trigger.broadcastRadius);
    }

    private void tryDispatchKillIcon(
            ServerLevel level,
            LivingEntity victim,
            ServerPlayer killer,
            WeaponContext weapon,
            boolean headshot) {
        if (weapon.nbtOverrideIconId == null || weapon.nbtOverrideIconId.isBlank()) {
            return;
        }
        if (weapon.weaponId == null) {
            boolean allowedByDisplay = weapon.displayId != null
                    && KillIconRegistry.supportsKillIconSlot(null, weapon.displayId);
            if (!allowedByDisplay && !KillIconRegistry.isTestOverrideAllowed(weapon.nbtOverrideIconId)) {
                return;
            }
        } else if (!KillIconRegistry.supportsKillIconSlot(weapon.weaponId, weapon.displayId)) {
            return;
        }

        ResourceLocation iconId = ResourceLocation.tryParse(weapon.nbtOverrideIconId.trim());
        KillIconDefinition def = KillIconRegistry.getDefinition(iconId);
        if (def == null) {
            return;
        }

        int streak = evaluateIconStreak(
                level.dimension().location().toString(),
                victim.getUUID(),
                killer.getUUID(),
                level.getGameTime(),
                iconTracker);
        if (streak <= 0) {
            return;
        }

        KillIconModule.sendToPlayer(killer, new TriggerKillIconS2CPacket(
                def.id,
                KillFxRegistry.normalizeSkinId(weapon.skinId),
                streak,
                headshot));
    }

    /**
     * Pure deterministic Kill Icon streak evaluator (victim dedupe + rolling 6s multi-kill streak,
     * never throttled by 3D finisher cooldown). Returns 0 if duplicate victim kill.
     */
    public static int evaluateIconStreak(
            String dimensionId,
            @Nullable UUID victimUuid,
            @Nullable UUID killerUuid,
            long gameTimeTicks,
            CooldownAndDedupeTracker tracker) {
        if (victimUuid == null || killerUuid == null || tracker == null) return 0;
        if (!tracker.markVictimFresh(dimensionId, victimUuid, gameTimeTicks)) {
            return 0;
        }
        return tracker.recordKillAndGetStreak(killerUuid, gameTimeTicks, ICON_STREAK_WINDOW_TICKS);
    }

    private boolean consumeRecentGunHeadshot(UUID victimUuid, UUID killerUuid, long nowTick, DamageSource source) {
        if (source == null || !(source.getDirectEntity() instanceof EntityKineticBullet)) {
            return false;
        }
        HeadshotStamp stamp;
        synchronized (recentGunHeadshots) {
            stamp = recentGunHeadshots.remove(victimUuid);
        }
        if (stamp == null || !stamp.headshot) return false;
        return killerUuid.equals(stamp.killerUuid) && nowTick >= stamp.tick - 1 && (nowTick - stamp.tick) <= 2L;
    }

    /**
     * Pure deterministic decision logic (deduplication -> streak -> rule check -> shared cooldown).
     * Never queues a suppressed cooldown event for deferred replay.
     */
    public static TriggerDecision evaluateTriggerDecision(
            @Nullable KillFxDefinition effect,
            @Nullable KillContext ctx,
            CooldownAndDedupeTracker tracker) {
        return evaluateTriggerDecision(effect, ctx, tracker, TriggerPolicy.defaults());
    }

    public static TriggerDecision evaluateTriggerDecision(
            @Nullable KillFxDefinition effect,
            @Nullable KillContext ctx,
            CooldownAndDedupeTracker tracker,
            @Nullable TriggerPolicy policy) {
        if (effect == null || ctx == null) {
            return new TriggerDecision(TriggerOutcome.REJECTED_NO_EFFECT, "", null);
        }
        TriggerPolicy resolvedPolicy = policy != null ? policy : TriggerPolicy.defaults();
        if (resolvedPolicy.effectiveKillsPerTrigger() <= 0) {
            return new TriggerDecision(TriggerOutcome.REJECTED_DISABLED, "", effect);
        }
        if (!tracker.markVictimFresh(ctx.dimensionId, ctx.victimUuid, ctx.gameTimeTicks)) {
            return new TriggerDecision(TriggerOutcome.REJECTED_DUPLICATE, "", effect);
        }

        KillFxDefinition.TriggerConfig cfg = effect.trigger;
        int currentStreak = tracker.recordKillAndGetStreak(
                ctx.killerUuid, ctx.gameTimeTicks, cfg.streakWindowTicks);

        String matchedRule = matchHighestPriorityRule(cfg, ctx, currentStreak);
        if (matchedRule.isEmpty()) {
            return new TriggerDecision(TriggerOutcome.REJECTED_RULE_NOT_MET, "", effect);
        }

        int killsPerTrigger = resolvedPolicy.effectiveKillsPerTrigger();
        int intervalKills = tracker.incrementKillInterval(ctx.killerUuid);
        boolean bossBypass = resolvedPolicy.alwaysTriggerOnBoss() && isBossKill(cfg, ctx);
        if (!bossBypass && intervalKills < killsPerTrigger) {
            return new TriggerDecision(TriggerOutcome.REJECTED_KILL_INTERVAL, matchedRule, effect);
        }

        int cooldownTicks = resolvedPolicy.resolveCooldownTicks(cfg.cooldownTicks);
        if (!tracker.tryConsumeCooldown(ctx.killerUuid, ctx.gameTimeTicks, cooldownTicks)) {
            return new TriggerDecision(TriggerOutcome.REJECTED_COOLDOWN, matchedRule, effect);
        }
        tracker.resetKillInterval(ctx.killerUuid);
        return new TriggerDecision(TriggerOutcome.TRIGGERED, matchedRule, effect);
    }

    private static String matchHighestPriorityRule(
            KillFxDefinition.TriggerConfig cfg,
            KillContext ctx,
            int currentStreak) {
        List<String> rules = cfg.rules;
        if (rules.isEmpty()) return "";

        if (rules.contains("boss") && isBossKill(cfg, ctx)) {
            return "boss";
        }
        if (rules.contains("elite") && isEliteKill(cfg, ctx)) {
            return "elite";
        }
        if (rules.contains("streak") && cfg.streakCount > 0 && currentStreak >= cfg.streakCount) {
            return "streak";
        }
        if (rules.contains("last_hostile_in_radius") && isLastHostileInRadius(cfg, ctx)) {
            return "last_hostile_in_radius";
        }
        if (rules.contains("any") || rules.contains("always")) {
            return "any";
        }
        return "";
    }

    private static boolean isBossKill(KillFxDefinition.TriggerConfig cfg, KillContext ctx) {
        return !ctx.victimIsPlayer
                && (ctx.victimIsBossTag || !ctx.victimCanChangeDimensions || ctx.victimMaxHealth >= cfg.bossMinHealth);
    }

    private static boolean isEliteKill(KillFxDefinition.TriggerConfig cfg, KillContext ctx) {
        return !ctx.victimIsPlayer
                && (ctx.victimMaxHealth >= cfg.eliteMinHealth || ctx.victimHasCustomName);
    }

    private static boolean isLastHostileInRadius(KillFxDefinition.TriggerConfig cfg, KillContext ctx) {
        if (cfg.lastHostileRadius <= 0.0) return false;
        if (cfg.singleplayerOnly && !ctx.singleplayerContext) return false;
        return ctx.victimIsHostile && ctx.otherAliveHostilesInRadius == 0;
    }

    private static int computeOtherHostilesIfNeeded(
            KillFxDefinition def,
            ServerLevel level,
            LivingEntity victim,
            boolean victimIsHostile) {
        if (!victimIsHostile || def.trigger.lastHostileRadius <= 0.0
                || !def.trigger.rules.contains("last_hostile_in_radius")) {
            return -1;
        }
        double radius = def.trigger.lastHostileRadius;
        double radiusSq = radius * radius;
        List<Mob> nearby = level.getEntitiesOfClass(
                Mob.class,
                victim.getBoundingBox().inflate(radius),
                mob -> mob != victim
                        && mob.isAlive()
                        && !mob.isRemoved()
                        && isHostileEntity(mob)
                        && mob.distanceToSqr(victim) <= radiusSq);
        return nearby.size();
    }

    private static boolean isHostileEntity(LivingEntity entity) {
        if (entity instanceof Enemy) return true;
        if (entity instanceof Mob mob) {
            return mob.getTarget() instanceof Player;
        }
        return false;
    }

    @Nullable
    private static ServerPlayer resolveKiller(DamageSource source) {
        if (source == null) return null;
        Entity directOwner = source.getEntity();
        if (directOwner instanceof ServerPlayer sp) {
            return sp;
        }
        Entity direct = source.getDirectEntity();
        if (direct instanceof Projectile proj && proj.getOwner() instanceof ServerPlayer sp) {
            return sp;
        }
        return null;
    }

    private WeaponContext resolveWeaponContext(ServerPlayer killer, DamageSource source) {
        Entity direct = source.getDirectEntity();
        if (direct instanceof EntityKineticBullet bullet) {
            ResourceLocation gunId = sanitizeWeaponId(bullet.getGunId());
            if (gunId == null) {
                return WeaponContext.EMPTY;
            }
            ResourceLocation bulletDispId = sanitizeWeaponId(bullet.getGunDisplayId());
            ItemStack main = killer.getMainHandItem();
            if (matchesGunId(main, gunId)) {
                return extractFromGunStack(main, gunId, bulletDispId);
            }
            ItemStack off = killer.getOffhandItem();
            if (matchesGunId(off, gunId)) {
                return extractFromGunStack(off, gunId, bulletDispId);
            }
            for (ItemStack invStack : killer.getInventory().items) {
                if (matchesGunId(invStack, gunId)) {
                    return extractFromGunStack(invStack, gunId, bulletDispId);
                }
            }
            return WeaponContext.EMPTY;
        }

        if (ModList.get() != null && ModList.get().isLoaded("lrtactical")) {
            WeaponContext thrownDirect = ThrowableCompat.extractFromDirect(direct);
            if (thrownDirect != null) {
                return thrownDirect;
            }
        }

        ItemStack main = killer.getMainHandItem();
        WeaponContext ctx = extractFromStack(main);
        if (ctx != null && ctx.throwableOnly) {
            return ctx;
        }
        if (isThrowableOrAreaDamage(source, direct) && (ctx == null || ctx.nbtOverrideIconId == null || ctx.nbtOverrideIconId.isBlank() || direct instanceof AreaEffectCloud)) {
            ThrownIconStamp stamp = lookupRecentThrownIcon(killer.getUUID(), killer.level().getGameTime());
            if (stamp != null) {
                return new WeaponContext(stamp.weaponId, stamp.displayId, "", null, stamp.iconId, true);
            }
        }
        return ctx != null ? ctx : WeaponContext.EMPTY;
    }

    private static boolean isThrowableOrAreaDamage(DamageSource source, @Nullable Entity direct) {
        if (direct instanceof AreaEffectCloud) return true;
        return source.is(DamageTypeTags.IS_EXPLOSION) || source.is(DamageTypeTags.IS_FIRE);
    }

    @Nullable
    private ThrownIconStamp lookupRecentThrownIcon(UUID killerUuid, long nowTick) {
        synchronized (recentThrownKillIcons) {
            ThrownIconStamp s = recentThrownKillIcons.get(killerUuid);
            if (s == null) return null;
            if (nowTick < s.tick || (nowTick - s.tick) > THROWN_ICON_TTL_TICKS) {
                recentThrownKillIcons.remove(killerUuid);
                return null;
            }
            return s;
        }
    }

    /** Test-accessible pure helper checking that throwable kill attribution stays KillIcon-only. */
    public static boolean isThrowableKillIconOnlyContext(boolean throwableOnly, @Nullable String iconId) {
        return throwableOnly && iconId != null && !iconId.isBlank();
    }

    private static boolean matchesGunId(@Nullable ItemStack stack, ResourceLocation targetGunId) {
        if (stack == null || stack.isEmpty()) return false;
        IGun gun = IGun.getIGunOrNull(stack);
        if (gun == null) return false;
        ResourceLocation stackGunId = sanitizeWeaponId(gun.getGunId(stack));
        return targetGunId.equals(stackGunId);
    }

    private static WeaponContext extractFromGunStack(
            ItemStack stack,
            ResourceLocation gunId,
            @Nullable ResourceLocation fallbackDispId) {
        IGun gun = IGun.getIGunOrNull(stack);
        if (gun == null) return WeaponContext.EMPTY;
        CompoundTag tag = stack.getTag();
        String nbtOverride = tag != null && tag.contains(KillFxRegistry.NBT_KILLFX_OVERRIDE)
                ? tag.getString(KillFxRegistry.NBT_KILLFX_OVERRIDE) : null;
        String nbtOverrideIcon = tag != null && tag.contains(KillIconRegistry.NBT_KILLICON_OVERRIDE)
                ? tag.getString(KillIconRegistry.NBT_KILLICON_OVERRIDE) : null;
        ResourceLocation dispId = sanitizeWeaponId(gun.getGunDisplayId(stack));
        if ((dispId == null || "tacz:default".equals(dispId.toString())) && fallbackDispId != null) {
            dispId = fallbackDispId;
        }
        String skinKey = KillFxRegistry.getSkinNbtKey(gunId, dispId);
        String skin = readStringTag(tag, skinKey);
        return new WeaponContext(gunId, dispId, skin, nbtOverride, nbtOverrideIcon, false);
    }

    @Nullable
    private static WeaponContext extractFromStack(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return null;
        CompoundTag tag = stack.getTag();
        String nbtOverride = tag != null && tag.contains(KillFxRegistry.NBT_KILLFX_OVERRIDE)
                ? tag.getString(KillFxRegistry.NBT_KILLFX_OVERRIDE) : null;
        String nbtOverrideIcon = tag != null && tag.contains(KillIconRegistry.NBT_KILLICON_OVERRIDE)
                ? tag.getString(KillIconRegistry.NBT_KILLICON_OVERRIDE) : null;

        IGun gun = IGun.getIGunOrNull(stack);
        if (gun != null) {
            ResourceLocation gunId = sanitizeWeaponId(gun.getGunId(stack));
            ResourceLocation dispId = sanitizeWeaponId(gun.getGunDisplayId(stack));
            String skinKey = KillFxRegistry.getSkinNbtKey(gunId, dispId);
            String skin = readStringTag(tag, skinKey);
            return new WeaponContext(gunId, dispId, skin, nbtOverride, nbtOverrideIcon, false);
        }

        if (ModList.get() != null && ModList.get().isLoaded("lrtactical")) {
            WeaponContext melee = MeleeCompat.extract(stack, nbtOverride, nbtOverrideIcon);
            if (melee != null) return melee;
            WeaponContext thr = ThrowableCompat.extractFromStack(stack, nbtOverrideIcon);
            if (thr != null) return thr;
        }

        if ((nbtOverride != null && !nbtOverride.isBlank()) || (nbtOverrideIcon != null && !nbtOverrideIcon.isBlank())) {
            String skin = readStringTag(tag, KillFxRegistry.DEFAULT_SKIN_NBT_KEY);
            return new WeaponContext(null, null, skin, nbtOverride, nbtOverrideIcon, false);
        }
        return null;
    }

    private static String readStringTag(@Nullable CompoundTag tag, String key) {
        if (tag == null || key == null || key.isEmpty() || !tag.contains(key)) return "";
        return tag.getString(key);
    }

    @Nullable
    private static ResourceLocation sanitizeWeaponId(@Nullable ResourceLocation id) {
        if (id == null || EMPTY_ID.equals(id) || id.getPath().isEmpty() || "empty".equals(id.getPath())) {
            return null;
        }
        return id;
    }

    private static void dispatchPackets(
            ServerLevel level,
            LivingEntity victim,
            ServerPlayer killer,
            ResourceLocation effectId,
            String skinId,
            double broadcastRadius) {
        double vx = victim.getX();
        double vy = victim.getY();
        double vz = victim.getZ();
        float bbH = victim.getBbHeight();
        float bbW = victim.getBbWidth();
        int victimId = victim.getId();
        float yaw = killer.getYRot();
        UUID killerUuid = killer.getUUID();

        KillFxModule.sendToPlayer(killer, new TriggerKillFxS2CPacket(
                vx, vy, vz, bbH, bbW, victimId, yaw, effectId, skinId, killerUuid, false));

        if (broadcastRadius > 0.0) {
            double rSq = broadcastRadius * broadcastRadius;
            for (ServerPlayer viewer : level.players()) {
                if (viewer != killer && viewer.distanceToSqr(victim) <= rSq) {
                    KillFxModule.sendToPlayer(viewer, new TriggerKillFxS2CPacket(
                            vx, vy, vz, bbH, bbW, victimId, yaw, effectId, skinId, killerUuid, false));
                }
            }
        }
    }

    private static final class MeleeCompat {
        @Nullable
        static WeaponContext extract(ItemStack stack, @Nullable String nbtOverride, @Nullable String nbtOverrideIcon) {
            IMeleeWeapon melee = IMeleeWeapon.of(stack);
            if (melee == null) return null;
            ResourceLocation weaponId = sanitizeMeleeId(melee.getId(stack));
            ResourceLocation dispId = sanitizeMeleeId(melee.getDisplayId(stack));
            String skinKey = KillFxRegistry.getSkinNbtKey(weaponId, dispId);
            String skin = readStringTag(stack.getTag(), skinKey);
            return new WeaponContext(weaponId, dispId, skin, nbtOverride, nbtOverrideIcon, false);
        }

        @Nullable
        private static ResourceLocation sanitizeMeleeId(@Nullable ResourceLocation id) {
            if (id == null || IMeleeWeapon.EMPTY.equals(id) || id.getPath().isEmpty()) {
                return null;
            }
            return id;
        }
    }

    private static final class ThrowableCompat {
        static void captureThrownEntity(
                @Nullable Entity entity,
                long nowTick,
                Map<UUID, ThrownIconStamp> recent) {
            if (!(entity instanceof me.xjqsh.lrtactical.entity.ThrowableItemEntity te)) return;
            if (!(te.getOwner() instanceof ServerPlayer sp)) return;
            ItemStack item = te.getItem();
            if (item == null || item.isEmpty()) return;
            CompoundTag tag = item.getTag();
            String iconId = tag != null && tag.contains(KillIconRegistry.NBT_KILLICON_OVERRIDE)
                    ? tag.getString(KillIconRegistry.NBT_KILLICON_OVERRIDE) : null;
            if (iconId == null || iconId.isBlank()) return;
            IThrowable thr = IThrowable.of(item);
            if (thr == null) return;
            ResourceLocation weaponId = sanitizeThrId(thr.getId(item));
            ResourceLocation dispId = sanitizeThrId(thr.getDisplayId(item));
            if (dispId == null) dispId = weaponId;
            synchronized (recent) {
                recent.put(sp.getUUID(), new ThrownIconStamp(weaponId, dispId, iconId, nowTick));
            }
        }

        @Nullable
        static WeaponContext extractFromDirect(@Nullable Entity direct) {
            if (!(direct instanceof me.xjqsh.lrtactical.entity.ThrowableItemEntity te)) return null;
            ItemStack item = te.getItem();
            if (item == null || item.isEmpty()) return null;
            CompoundTag tag = item.getTag();
            String iconId = tag != null && tag.contains(KillIconRegistry.NBT_KILLICON_OVERRIDE)
                    ? tag.getString(KillIconRegistry.NBT_KILLICON_OVERRIDE) : null;
            return extractFromStack(item, iconId);
        }

        @Nullable
        static WeaponContext extractFromStack(ItemStack stack, @Nullable String nbtOverrideIcon) {
            IThrowable thr = IThrowable.of(stack);
            if (thr == null) return null;
            ResourceLocation weaponId = sanitizeThrId(thr.getId(stack));
            ResourceLocation dispId = sanitizeThrId(thr.getDisplayId(stack));
            if (dispId == null) dispId = weaponId;
            return new WeaponContext(weaponId, dispId, "", null, nbtOverrideIcon, true);
        }

        @Nullable
        private static ResourceLocation sanitizeThrId(@Nullable ResourceLocation id) {
            if (id == null || IThrowable.EMPTY.equals(id) || id.getPath().isEmpty()) {
                return null;
            }
            return id;
        }
    }

    public record TriggerPolicy(int killsPerTrigger, boolean alwaysTriggerOnBoss, int cooldownTicksOverride) {
        public static TriggerPolicy defaults() {
            return new TriggerPolicy(1, false, -1);
        }

        public static TriggerPolicy fromCommonConfig() {
            return new TriggerPolicy(
                    com.example.taczmeshloader.config.TmlCommonConfig.killsPerTrigger(),
                    com.example.taczmeshloader.config.TmlCommonConfig.alwaysTriggerOnBoss(),
                    com.example.taczmeshloader.config.TmlCommonConfig.cooldownTicksOverride());
        }

        public int effectiveKillsPerTrigger() {
            return Math.max(0, killsPerTrigger);
        }

        public int resolveCooldownTicks(int definitionCooldownTicks) {
            int base = Math.max(0, definitionCooldownTicks);
            return cooldownTicksOverride >= 0 ? cooldownTicksOverride : base;
        }
    }

    public enum TriggerOutcome {
        TRIGGERED,
        REJECTED_NO_EFFECT,
        REJECTED_DISABLED,
        REJECTED_DUPLICATE,
        REJECTED_RULE_NOT_MET,
        REJECTED_KILL_INTERVAL,
        REJECTED_COOLDOWN
    }

    public record TriggerDecision(
            TriggerOutcome outcome,
            String matchedRule,
            @Nullable KillFxDefinition effect) {}

    public static final class KillContext {
        public final String dimensionId;
        public final UUID victimUuid;
        public final boolean victimIsPlayer;
        public final boolean victimCanChangeDimensions;
        public final boolean victimIsBossTag;
        public final float victimMaxHealth;
        public final boolean victimHasCustomName;
        public final boolean victimIsHostile;
        public final int otherAliveHostilesInRadius;
        public final boolean singleplayerContext;
        public final long gameTimeTicks;
        public final UUID killerUuid;

        public KillContext(
                String dimensionId,
                UUID victimUuid,
                boolean victimIsPlayer,
                boolean victimCanChangeDimensions,
                boolean victimIsBossTag,
                float victimMaxHealth,
                boolean victimHasCustomName,
                boolean victimIsHostile,
                int otherAliveHostilesInRadius,
                boolean singleplayerContext,
                long gameTimeTicks,
                UUID killerUuid) {
            this.dimensionId = dimensionId != null ? dimensionId : "";
            this.victimUuid = victimUuid;
            this.victimIsPlayer = victimIsPlayer;
            this.victimCanChangeDimensions = victimCanChangeDimensions;
            this.victimIsBossTag = victimIsBossTag;
            this.victimMaxHealth = victimMaxHealth;
            this.victimHasCustomName = victimHasCustomName;
            this.victimIsHostile = victimIsHostile;
            this.otherAliveHostilesInRadius = otherAliveHostilesInRadius;
            this.singleplayerContext = singleplayerContext;
            this.gameTimeTicks = gameTimeTicks;
            this.killerUuid = killerUuid;
        }
    }

    /**
     * Thread-safe bounded LRU kill deduplication cache, per-player kill streak counter,
     * and non-queuing shared per-player cooldown tracker.
     */
    public static final class CooldownAndDedupeTracker {
        private final Map<String, Long> seenVictims = new LinkedHashMap<>(64, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Long> eldest) {
                return size() > MAX_DEDUPE_ENTRIES;
            }
        };
        private final Map<UUID, Long> lastTriggerTicks = new HashMap<>();
        private final Map<UUID, StreakState> killStreaks = new HashMap<>();
        private final Map<UUID, Integer> killIntervalCounts = new HashMap<>();

        public synchronized void clear() {
            seenVictims.clear();
            lastTriggerTicks.clear();
            killStreaks.clear();
            killIntervalCounts.clear();
        }

        public synchronized int incrementKillInterval(@Nullable UUID killerUuid) {
            if (killerUuid == null) {
                return 1;
            }
            int next = killIntervalCounts.getOrDefault(killerUuid, 0) + 1;
            killIntervalCounts.put(killerUuid, next);
            return next;
        }

        public synchronized void resetKillInterval(@Nullable UUID killerUuid) {
            if (killerUuid != null) {
                killIntervalCounts.remove(killerUuid);
            }
        }

        /** Returns {@code true} if this victim kill has not been seen within the dedupe TTL window. */
        public synchronized boolean markVictimFresh(String dimensionId, UUID victimUuid, long nowTick) {
            if (victimUuid == null) return false;
            String key = (dimensionId != null ? dimensionId : "") + "|" + victimUuid;
            Long prev = seenVictims.get(key);
            if (prev != null && nowTick >= prev && (nowTick - prev) <= DEDUPE_TTL_TICKS) {
                return false;
            }
            seenVictims.put(key, nowTick);
            return true;
        }

        public synchronized int recordKillAndGetStreak(UUID killerUuid, long nowTick, int windowTicks) {
            if (killerUuid == null) return 0;
            StreakState prev = killStreaks.get(killerUuid);
            int nextCount;
            if (prev != null && nowTick >= prev.lastKillTick && (nowTick - prev.lastKillTick) <= Math.max(1, windowTicks)) {
                nextCount = prev.count + 1;
            } else {
                nextCount = 1;
            }
            killStreaks.put(killerUuid, new StreakState(nextCount, nowTick));
            return nextCount;
        }

        /** Returns {@code true} and consumes cooldown iff the player is NOT inside cooldown window. */
        public synchronized boolean tryConsumeCooldown(UUID killerUuid, long nowTick, int cooldownTicks) {
            if (killerUuid == null) return false;
            if (cooldownTicks <= 0) {
                lastTriggerTicks.put(killerUuid, nowTick);
                return true;
            }
            Long prev = lastTriggerTicks.get(killerUuid);
            if (prev != null && nowTick >= prev && (nowTick - prev) < cooldownTicks) {
                return false;
            }
            lastTriggerTicks.put(killerUuid, nowTick);
            return true;
        }

        private record StreakState(int count, long lastKillTick) {}
    }

    private record HeadshotStamp(UUID killerUuid, boolean headshot, long tick) {}

    private record ThrownIconStamp(
            @Nullable ResourceLocation weaponId,
            @Nullable ResourceLocation displayId,
            String iconId,
            long tick) {}

    private record WeaponContext(
            @Nullable ResourceLocation weaponId,
            @Nullable ResourceLocation displayId,
            String skinId,
            @Nullable String nbtOverrideEffectId,
            @Nullable String nbtOverrideIconId,
            boolean throwableOnly) {
        static final WeaponContext EMPTY = new WeaponContext(null, null, "", null, null, false);
    }
}
