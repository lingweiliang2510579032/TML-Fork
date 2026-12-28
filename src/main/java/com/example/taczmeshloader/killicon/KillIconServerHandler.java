package com.example.taczmeshloader.killicon;

import com.example.taczmeshloader.item.SkinCardItem;
import com.example.taczmeshloader.item.SkinWeapon;
import com.example.taczmeshloader.util.TmlItemData;
import com.example.taczmeshloader.util.WeaponIdHelper;
import com.tacz.guns.api.event.common.EntityHurtByGunEvent;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.AreaEffectCloud;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.LogicalSide;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.server.ServerStartingEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import javax.annotation.Nullable;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Server-side Kill Icon trigger handler tracking gun headshots, thrown LRTactical Kill Icons,
 * victim deduplication, and 6-second multi-kill streaks.
 */
public final class KillIconServerHandler {

    public static final int ICON_STREAK_WINDOW_TICKS = 120; // 6 seconds
    private static final int HEADSHOT_TTL_TICKS = 40;
    private static final long THROWN_ICON_TTL_TICKS = 300L;
    private static final int MAX_HEADSHOT_ENTRIES = 256;
    private static final int MAX_THROWN_ENTRIES = 128;

    public static final KillIconServerHandler INSTANCE = new KillIconServerHandler();

    private final StreakTracker tracker = new StreakTracker();
    private final Map<UUID, ThrownIconStamp> recentThrownKillIcons = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<UUID, ThrownIconStamp> eldest) {
            return size() > MAX_THROWN_ENTRIES;
        }
    };
    private final Map<UUID, HeadshotStamp> recentGunHeadshots = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<UUID, HeadshotStamp> eldest) {
            return size() > MAX_HEADSHOT_ENTRIES;
        }
    };

    private KillIconServerHandler() {}

    @SubscribeEvent
    public void onServerStarting(ServerStartingEvent event) {
        tracker.clear();
        synchronized (recentGunHeadshots) {
            recentGunHeadshots.clear();
        }
        synchronized (recentThrownKillIcons) {
            recentThrownKillIcons.clear();
        }
        KillIconRegistry.reloadFromGunpacks();
    }

    @SubscribeEvent
    public void onServerStopped(ServerStoppedEvent event) {
        tracker.clear();
        synchronized (recentGunHeadshots) {
            recentGunHeadshots.clear();
        }
        synchronized (recentThrownKillIcons) {
            recentThrownKillIcons.clear();
        }
    }

    @SubscribeEvent
    public void onEntityJoinLevel(EntityJoinLevelEvent event) {
        if (event == null || event.getLevel() == null || event.getLevel().isClientSide()) return;
        if (ModList.get() == null || !ModList.get().isLoaded("lrtactical")) return;
        ThrowableCompat.captureThrownEntity(event.getEntity(), event.getLevel().getGameTime(), recentThrownKillIcons);
    }

    @SubscribeEvent
    public void onEntityHurtByGun(EntityHurtByGunEvent.Post event) {
        if (event.getLogicalSide() != LogicalSide.SERVER) return;
        if (!(event.getHurtEntity() instanceof LivingEntity hurt)) return;
        LivingEntity attacker = event.getAttacker();
        if (!(attacker instanceof ServerPlayer)) return;
        long nowTick = hurt.level().getGameTime();
        synchronized (recentGunHeadshots) {
            recentGunHeadshots.put(hurt.getUUID(), new HeadshotStamp(attacker.getUUID(), event.isHeadShot(), nowTick));
        }
    }

    @SubscribeEvent
    public void onLivingDeath(LivingDeathEvent event) {
        LivingEntity victim = event.getEntity();
        if (victim == null || !(victim.level() instanceof ServerLevel level)) return;

        DamageSource source = event.getSource();
        ServerPlayer killer = resolveKiller(source);
        if (killer == null || killer == victim) return;

        long nowTick = level.getGameTime();
        KillIconAttribution attr = resolveKillIconAttribution(killer, source, nowTick);
        if (attr == null || attr.weaponId == null || attr.iconId == null) return;

        if (!KillIconRegistry.supportsKillIconSlot(attr.weaponId, attr.displayId)) return;
        KillIconDefinition def = KillIconRegistry.getDefinition(attr.iconId);
        if (def == null) return;
        if (!KillIconLogic.isCompatible(def, attr.weaponId, null, Collections.emptySet())) return;

        int streak = evaluateIconStreak(tracker, victim.getUUID(), killer.getUUID(), nowTick);
        if (streak <= 0) return;

        boolean headshot = consumeRecentGunHeadshot(victim.getUUID(), killer.getUUID(), nowTick);
        PacketDistributor.sendToPlayer(killer, new TriggerKillIconPayload(attr.iconId, attr.skinId, streak, headshot));
    }

    @Nullable
    private KillIconAttribution resolveKillIconAttribution(
            ServerPlayer killer,
            @Nullable DamageSource source,
            long nowTick
    ) {
        Entity direct = source != null ? source.getDirectEntity() : null;
        if (ModList.get() != null && ModList.get().isLoaded("lrtactical")) {
            KillIconAttribution thrownDirect = ThrowableCompat.extractFromDirect(direct);
            if (thrownDirect != null) {
                return thrownDirect;
            }
        }

        ItemStack held = resolveEquippedKillIconWeapon(killer);
        boolean throwableDamage = isThrowableDamageSource(source, direct);
        if (!held.isEmpty() && !(direct instanceof AreaEffectCloud)) {
            ResourceLocation heldId = SkinWeapon.killIconWeaponId(held);
            ResourceLocation heldIcon = KillIconLogic.readWeaponKillIconId(held);
            if (heldId != null && heldIcon != null) {
                boolean heldThrowable = SkinWeapon.isThrowable(held);
                if (!heldThrowable || throwableDamage) {
                    return new KillIconAttribution(
                            heldId,
                            WeaponIdHelper.displayId(held),
                            heldIcon,
                            heldThrowable ? "" : readSkinId(held)
                    );
                }
            }
        }

        if (throwableDamage) {
            ThrownIconStamp stamp = lookupRecentThrownIcon(killer.getUUID(), nowTick);
            if (stamp != null) {
                return new KillIconAttribution(stamp.weaponId, stamp.displayId, stamp.iconId, "");
            }
        }
        return null;
    }

    private static boolean isThrowableDamageSource(@Nullable DamageSource source, @Nullable Entity direct) {
        if (direct instanceof AreaEffectCloud || direct instanceof Projectile) return true;
        if (source == null) return false;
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

    public static int evaluateIconStreak(
            StreakTracker tracker,
            UUID victimUuid,
            UUID killerUuid,
            long gameTimeTicks
    ) {
        if (tracker == null || victimUuid == null || killerUuid == null) return 0;
        if (!tracker.markVictimProcessed(victimUuid, gameTimeTicks)) {
            return 0;
        }
        return tracker.recordKillAndGetStreak(killerUuid, gameTimeTicks, ICON_STREAK_WINDOW_TICKS);
    }

    private boolean consumeRecentGunHeadshot(UUID victimUuid, UUID killerUuid, long nowTick) {
        HeadshotStamp stamp;
        synchronized (recentGunHeadshots) {
            stamp = recentGunHeadshots.remove(victimUuid);
        }
        if (stamp == null || !stamp.headshot) return false;
        if (!killerUuid.equals(stamp.killerUuid)) return false;
        long age = nowTick - stamp.tick;
        return age >= 0 && age <= HEADSHOT_TTL_TICKS;
    }

    @Nullable
    private static ServerPlayer resolveKiller(@Nullable DamageSource source) {
        if (source == null) return null;
        Entity attacker = source.getEntity();
        if (attacker instanceof ServerPlayer sp) return sp;
        Entity direct = source.getDirectEntity();
        if (direct instanceof ServerPlayer sp) return sp;
        if (direct instanceof Projectile proj && proj.getOwner() instanceof ServerPlayer sp) return sp;
        return null;
    }

    private static ItemStack resolveEquippedKillIconWeapon(ServerPlayer player) {
        ItemStack main = player.getMainHandItem();
        if (!main.isEmpty() && SkinWeapon.killIconWeaponId(main) != null && KillIconLogic.readWeaponKillIconId(main) != null) {
            return main;
        }
        ItemStack off = player.getOffhandItem();
        if (!off.isEmpty() && SkinWeapon.killIconWeaponId(off) != null && KillIconLogic.readWeaponKillIconId(off) != null) {
            return off;
        }
        return ItemStack.EMPTY;
    }

    private static String readSkinId(ItemStack weapon) {
        CompoundTag tag = TmlItemData.getTag(weapon);
        if (tag == null || !tag.contains(SkinCardItem.SKIN_NBT_KEY)) return "";
        return tag.getString(SkinCardItem.SKIN_NBT_KEY);
    }

    private record HeadshotStamp(UUID killerUuid, boolean headshot, long tick) {}

    private record ThrownIconStamp(
            @Nullable ResourceLocation weaponId,
            @Nullable ResourceLocation displayId,
            ResourceLocation iconId,
            long tick
    ) {}

    private record KillIconAttribution(
            @Nullable ResourceLocation weaponId,
            @Nullable ResourceLocation displayId,
            @Nullable ResourceLocation iconId,
            String skinId
    ) {}

    private static final class ThrowableCompat {
        static void captureThrownEntity(
                @Nullable Entity entity,
                long nowTick,
                Map<UUID, ThrownIconStamp> recent
        ) {
            if (!(entity instanceof me.xjqsh.lrtactical.entity.ThrowableItemEntity te)) return;
            if (!(te.getOwner() instanceof ServerPlayer sp)) return;
            ItemStack item = te.getItem();
            if (item == null || item.isEmpty()) return;
            ResourceLocation iconId = KillIconLogic.readWeaponKillIconId(item);
            if (iconId == null) return;
            ResourceLocation weaponId = SkinWeapon.throwableId(item);
            if (weaponId == null) return;
            ResourceLocation dispId = WeaponIdHelper.displayId(item);
            if (dispId == null) dispId = weaponId;
            synchronized (recent) {
                recent.put(sp.getUUID(), new ThrownIconStamp(weaponId, dispId, iconId, nowTick));
            }
        }

        @Nullable
        static KillIconAttribution extractFromDirect(@Nullable Entity direct) {
            if (!(direct instanceof me.xjqsh.lrtactical.entity.ThrowableItemEntity te)) return null;
            ItemStack item = te.getItem();
            if (item == null || item.isEmpty()) return null;
            ResourceLocation iconId = KillIconLogic.readWeaponKillIconId(item);
            if (iconId == null) return null;
            ResourceLocation weaponId = SkinWeapon.throwableId(item);
            if (weaponId == null) return null;
            ResourceLocation dispId = WeaponIdHelper.displayId(item);
            if (dispId == null) dispId = weaponId;
            return new KillIconAttribution(weaponId, dispId, iconId, "");
        }
    }

    public static final class StreakTracker {
        private static final int MAX_RECENT_VICTIMS = 512;
        private static final long VICTIM_DEDUPE_TICKS = 40L;

        private final Map<UUID, Long> recentVictims = new LinkedHashMap<>(64, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<UUID, Long> eldest) {
                return size() > MAX_RECENT_VICTIMS;
            }
        };
        private final Map<UUID, StreakState> killStreaks = new HashMap<>();

        public synchronized void clear() {
            recentVictims.clear();
            killStreaks.clear();
        }

        public synchronized boolean markVictimProcessed(UUID victimUuid, long nowTick) {
            Long prev = recentVictims.get(victimUuid);
            if (prev != null && nowTick >= prev && (nowTick - prev) <= VICTIM_DEDUPE_TICKS) {
                return false;
            }
            recentVictims.put(victimUuid, nowTick);
            return true;
        }

        public synchronized int recordKillAndGetStreak(UUID killerUuid, long nowTick, int windowTicks) {
            StreakState prev = killStreaks.get(killerUuid);
            int nextCount;
            if (prev != null && nowTick >= prev.lastKillTick && (nowTick - prev.lastKillTick) <= windowTicks) {
                nextCount = prev.count + 1;
            } else {
                nextCount = 1;
            }
            killStreaks.put(killerUuid, new StreakState(nextCount, nowTick));
            return nextCount;
        }

        private record StreakState(int count, long lastKillTick) {}
    }
}
