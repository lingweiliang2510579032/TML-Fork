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
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.LogicalSide;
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
 * Server-side Kill Icon trigger handler tracking gun headshots, victim deduplication,
 * and 6-second multi-kill streaks.
 */
public final class KillIconServerHandler {

    public static final int ICON_STREAK_WINDOW_TICKS = 120; // 6 seconds
    private static final int HEADSHOT_TTL_TICKS = 40;
    private static final int MAX_HEADSHOT_ENTRIES = 256;

    public static final KillIconServerHandler INSTANCE = new KillIconServerHandler();

    private final StreakTracker tracker = new StreakTracker();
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
        KillIconRegistry.reloadFromGunpacks();
    }

    @SubscribeEvent
    public void onServerStopped(ServerStoppedEvent event) {
        tracker.clear();
        synchronized (recentGunHeadshots) {
            recentGunHeadshots.clear();
        }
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

        ServerPlayer killer = resolveKiller(event.getSource());
        if (killer == null) return;

        ItemStack weapon = resolveEquippedKillIconWeapon(killer);
        if (weapon.isEmpty()) return;

        ResourceLocation weaponId = SkinWeapon.id(weapon);
        ResourceLocation iconId = KillIconLogic.readWeaponKillIconId(weapon);
        if (weaponId == null || iconId == null) return;

        if (!KillIconRegistry.supportsKillIconSlot(weaponId, WeaponIdHelper.displayId(weapon))) return;
        KillIconDefinition def = KillIconRegistry.getDefinition(iconId);
        if (def == null) return;
        if (!KillIconLogic.isCompatible(def, weaponId, null, Collections.emptySet())) return;

        long nowTick = level.getGameTime();
        int streak = evaluateIconStreak(tracker, victim.getUUID(), killer.getUUID(), nowTick);
        if (streak <= 0) return;

        boolean headshot = consumeRecentGunHeadshot(victim.getUUID(), killer.getUUID(), nowTick);
        String skinId = readSkinId(weapon);
        PacketDistributor.sendToPlayer(killer, new TriggerKillIconPayload(iconId, skinId, streak, headshot));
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
        return null;
    }

    private static ItemStack resolveEquippedKillIconWeapon(ServerPlayer player) {
        ItemStack main = player.getMainHandItem();
        if (!main.isEmpty() && SkinWeapon.id(main) != null && KillIconLogic.readWeaponKillIconId(main) != null) {
            return main;
        }
        ItemStack off = player.getOffhandItem();
        if (!off.isEmpty() && SkinWeapon.id(off) != null && KillIconLogic.readWeaponKillIconId(off) != null) {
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
