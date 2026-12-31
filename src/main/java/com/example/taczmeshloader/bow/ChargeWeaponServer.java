package com.example.taczmeshloader.bow;

import com.example.taczmeshloader.mixin.bow.ChargeBulletAccessor;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.event.common.GunShootEvent;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.entity.EntityKineticBullet;
import com.tacz.guns.resource.index.CommonGunIndex;
import com.tacz.guns.resource.pojo.data.gun.BulletData;
import com.tacz.guns.resource.pojo.data.gun.GunData;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.LogicalSide;
import org.joml.Vector2d;

import java.util.Arrays;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Server-authoritative handler for charge-draw weapons: charge validation, vanilla-bow power curve
 * scaling range/speed/arc/damage, strict single-ammo switching ({@code B} key), instant auto-nock
 * from inventory/ammo-box, strict per-arrow consumption (1-shot or 3-arrow horizontal fan strictly
 * of the same arrow type), and TaCZ {@link EntityKineticBullet} spawning with {@link ChargeArrowData}.
 */
public final class ChargeWeaponServer {

    private static final class PlayerState {
        long chargeStartMs = -1L;
        long cooldownUntilMs = 0L;
        long switchCooldownUntilMs = 0L;
    }

    private static final Map<UUID, PlayerState> STATES = new ConcurrentHashMap<>();

    private ChargeWeaponServer() {}

    public static void handleAction(ServerPlayer player, ChargeWeaponNetwork.ActionC2SPacket pkt) {
        if (player == null || !player.isAlive() || player.isSpectator()) return;
        ItemStack stack = player.getMainHandItem();
        ChargeWeaponConfig cfg = ChargeWeaponConfig.of(stack);
        if (cfg == null) return;
        IGun gun = IGun.getIGunOrNull(stack);
        if (gun == null) return;

        PlayerState st = STATES.computeIfAbsent(player.getUUID(), k -> new PlayerState());
        long now = System.currentTimeMillis();

        switch (pkt.action) {
            case START_CHARGE -> handleStartCharge(player, stack, gun, cfg, st, now);
            case CANCEL_CHARGE -> st.chargeStartMs = -1L;
            case SWITCH_AMMO -> handleSwitchAmmo(player, stack, gun, cfg, st, now);
            case RELEASE_FIRE -> handleReleaseFire(player, stack, gun, cfg, st, pkt, now);
        }
    }

    private static void handleStartCharge(ServerPlayer player, ItemStack stack, IGun gun,
                                          ChargeWeaponConfig cfg, PlayerState st, long now) {
        if (now < st.cooldownUntilMs || now < st.switchCooldownUntilMs) return;
        ChargeWeaponConfig.AmmoSpec active = ensureAvailableAmmo(player, stack, gun, cfg);
        if (active == null) {
            st.chargeStartMs = -1L;
            gun.setCurrentAmmoCount(stack, 0);
            ChargeWeaponNetwork.sendToPlayer(player,
                    ChargeWeaponNetwork.FeedbackS2CPacket.ammoFeedback(
                            ChargeWeaponNetwork.FeedbackType.NO_AMMO, null, "", 0));
            return;
        }
        if (gun.getCurrentAmmoCount(stack) <= 0) {
            gun.setCurrentAmmoCount(stack, 1);
            syncInventory(player);
        }
        st.chargeStartMs = now;
    }

    private static void handleSwitchAmmo(ServerPlayer player, ItemStack stack, IGun gun,
                                         ChargeWeaponConfig cfg, PlayerState st, long now) {
        if (now < st.switchCooldownUntilMs) return;
        st.chargeStartMs = -1L;

        ChargeWeaponConfig.AmmoSpec current = cfg.resolveActiveAmmo(stack);
        ChargeWeaponConfig.AmmoSpec next = ChargeWeaponAmmoHelper.findNextAvailable(player, cfg, current.id);
        if (next == null) {
            gun.setCurrentAmmoCount(stack, 0);
            ChargeWeaponNetwork.sendToPlayer(player,
                    ChargeWeaponNetwork.FeedbackS2CPacket.ammoFeedback(
                            ChargeWeaponNetwork.FeedbackType.NO_AMMO, null, "", 0));
            return;
        }

        int nextCount = ChargeWeaponAmmoHelper.countAmmo(player, next.id);
        if (next.id.equals(current.id)) {
            cfg.writeActiveAmmo(stack, next.id);
            gun.setCurrentAmmoCount(stack, nextCount > 0 ? 1 : 0);
            syncInventory(player);
            ChargeWeaponNetwork.sendToPlayer(player,
                    ChargeWeaponNetwork.FeedbackS2CPacket.ammoFeedback(
                            ChargeWeaponNetwork.FeedbackType.ONLY_ONE_AMMO, next.id, next.nameKey, nextCount));
            return;
        }

        cfg.writeActiveAmmo(stack, next.id);
        gun.setCurrentAmmoCount(stack, nextCount > 0 ? 1 : 0);
        st.switchCooldownUntilMs = now + Math.round(cfg.switchCooldownSec * 1000f);
        syncInventory(player);

        if (cfg.soundSwitchAmmo != null && player.level() instanceof ServerLevel sl) {
            ChargeWeaponNetwork.broadcastWorldSound(sl, player.getEyePosition(), cfg.soundSwitchAmmo, 0.9f, 1.0f, 20f);
        }
        ChargeWeaponNetwork.sendToPlayer(player,
                ChargeWeaponNetwork.FeedbackS2CPacket.ammoFeedback(
                        ChargeWeaponNetwork.FeedbackType.AMMO_SWITCHED, next.id, next.nameKey, nextCount));
    }

    private static void handleReleaseFire(ServerPlayer player, ItemStack stack, IGun gun,
                                          ChargeWeaponConfig cfg, PlayerState st,
                                          ChargeWeaponNetwork.ActionC2SPacket pkt, long now) {
        long startMs = st.chargeStartMs;
        st.chargeStartMs = -1L;
        if (now < st.cooldownUntilMs || now < st.switchCooldownUntilMs) return;

        ChargeWeaponConfig.SkinSpec skin = cfg.resolveSkin(stack);
        float chargeTimeMs = Math.max(50f, skin.chargeTimeSec * 1000f);
        float serverMaxRatio;
        if (startMs > 0L) {
            long elapsed = Math.max(0L, now - startMs) + 180L; // network lag tolerance
            serverMaxRatio = Math.min(1.0f, elapsed / chargeTimeMs);
        } else {
            // Allow quick shots even if START_CHARGE arrived in the same server tick
            serverMaxRatio = Math.min(0.45f, Math.max(cfg.minChargeRatio, pkt.chargeRatio));
        }
        float chargeRatio = Math.max(0f, Math.min(serverMaxRatio, pkt.chargeRatio));
        if (chargeRatio < cfg.minChargeRatio) return;

        // Post TaCZ GunShootEvent for mod compatibility (anti-grief / safe-zones / stats)
        if (MinecraftForge.EVENT_BUS.post(new GunShootEvent(player, stack, LogicalSide.SERVER))) {
            return;
        }

        // Resolve active ammo strictly (never mix ammo types within a single shot!)
        ChargeWeaponConfig.AmmoSpec ammo = ensureAvailableAmmo(player, stack, gun, cfg);
        if (ammo == null) {
            gun.setCurrentAmmoCount(stack, 0);
            ChargeWeaponNetwork.sendToPlayer(player,
                    ChargeWeaponNetwork.FeedbackS2CPacket.ammoFeedback(
                            ChargeWeaponNetwork.FeedbackType.NO_AMMO, null, "", 0));
            return;
        }

        int desiredArrows = skin.shotCount;
        int toConsume = skin.consumePerArrow ? desiredArrows : 1;
        ChargeWeaponAmmoHelper.ConsumedBatch batch =
                ChargeWeaponAmmoHelper.consumeAmmoDetailed(player, ammo.id, toConsume);
        int consumed = batch.consumed();
        if (consumed <= 0) {
            gun.setCurrentAmmoCount(stack, 0);
            ChargeWeaponNetwork.sendToPlayer(player,
                    ChargeWeaponNetwork.FeedbackS2CPacket.ammoFeedback(
                            ChargeWeaponNetwork.FeedbackType.NO_AMMO, null, "", 0));
            return;
        }
        int arrowsToFire = skin.consumePerArrow ? consumed : desiredArrows;

        ResourceLocation gunId = gun.getGunId(stack);
        ResourceLocation displayId = gun.getGunDisplayId(stack);
        CommonGunIndex gunIndex = TimelessAPI.getCommonGunIndex(gunId).orElse(null);
        if (gunIndex == null || !(player.level() instanceof ServerLevel serverLevel)) return;
        GunData gunData = gunIndex.getGunData();
        BulletData bulletData = gunData.getBulletData();
        if (bulletData == null) return;

        // Ensure TaCZ AttachmentCacheProperty is initialized so EntityKineticBullet constructor never NPEs
        IGunOperator op = IGunOperator.fromLivingEntity(player);
        if (op.getCacheProperty() == null) {
            op.initialData();
        }

        // Configured charge power curve governs velocity, range, arc flatness, and damage together
        float power = cfg.evaluateChargeCurve(chargeRatio);
        float baseDamage = cfg.lerp(cfg.damageMin, cfg.damageMax, power) * skin.damageScale * ammo.damageScale;
        float speed = cfg.lerp(cfg.speedMin, cfg.speedMax, power) * ammo.speedScale;
        float gravity = cfg.lerp(cfg.gravityMin, cfg.gravityMax, power) * ammo.gravityScale;
        float spreadRad = cfg.lerp(cfg.spreadMin, cfg.spreadMax, power) * (pkt.aiming ? 0.30f : 1.0f);

        float pitch = Float.isFinite(pkt.pitch) ? pkt.pitch : player.getXRot();
        float yaw = Float.isFinite(pkt.yaw) ? pkt.yaw : player.getYRot();

        // Assign per-shot recovery budget (preferring center arrow on 3-arrow volleys) and per-arrow durability wear
        ChargeArrowData.PickupMode[] pickupModes = new ChargeArrowData.PickupMode[arrowsToFire];
        int[] nextRecoverUseds = new int[arrowsToFire];
        Arrays.fill(pickupModes, ChargeArrowData.PickupMode.NONE);
        if (ammo.recoverable) {
            int[] priorityOrder = new int[arrowsToFire];
            if (arrowsToFire == 3) {
                priorityOrder[0] = 1;
                priorityOrder[1] = 0;
                priorityOrder[2] = 2;
            } else {
                for (int i = 0; i < arrowsToFire; i++) {
                    priorityOrder[i] = i;
                }
            }
            int recoverCap = Math.min(batch.infinite() ? arrowsToFire : consumed, ammo.maxRecoverPerShot);
            if (batch.infinite()) {
                for (int p = 0; p < Math.min(recoverCap, arrowsToFire); p++) {
                    pickupModes[priorityOrder[p]] = ChargeArrowData.PickupMode.CREATIVE_ONLY;
                }
            } else {
                int assigned = 0;
                for (int priorUsed : batch.usedCounts()) {
                    if (assigned >= recoverCap || assigned >= arrowsToFire) break;
                    if (ammo.maxRecoverCount > 0 && priorUsed >= ammo.maxRecoverCount) {
                        continue; // Durability exhausted: consumed on this shot
                    }
                    int idx = priorityOrder[assigned++];
                    pickupModes[idx] = ChargeArrowData.PickupMode.ALLOWED;
                    nextRecoverUseds[idx] = ammo.maxRecoverCount > 0 ? (priorUsed + 1) : 0;
                }
            }
        }

        for (int i = 0; i < arrowsToFire; i++) {
            float yawOffset = 0f;
            float pitchOffset = 0f;
            if (arrowsToFire > 1 && skin.spreadDeg > 0f) {
                float centered = i - (arrowsToFire - 1) * 0.5f;
                if (skin.horizontalFan) {
                    yawOffset = centered * skin.spreadDeg;
                } else {
                    double angle = (2.0 * Math.PI * i) / arrowsToFire;
                    yawOffset = (float) (Math.cos(angle) * skin.spreadDeg);
                    pitchOffset = (float) (Math.sin(angle) * skin.spreadDeg);
                }
            }
            spawnArrowBullet(serverLevel, player, stack, ammo, gunId, displayId, gunData, bulletData,
                    pitch + pitchOffset, yaw + yawOffset, speed, gravity, baseDamage, cfg.headshotMultiplier,
                    spreadRad, chargeRatio, pickupModes[i], nextRecoverUseds[i], ammo.maxRecoverCount);
        }

        // Instant auto-nock: if current arrow stock ran out, immediately switch to next available type
        st.cooldownUntilMs = now + Math.max(0L, Math.round(skin.cooldownSec * 1000f) - 40L);
        int remaining = ChargeWeaponAmmoHelper.countAmmo(player, ammo.id);
        if (remaining > 0) {
            gun.setCurrentAmmoCount(stack, 1);
            syncInventory(player);
        } else {
            ChargeWeaponConfig.AmmoSpec autoNext = ensureAvailableAmmo(player, stack, gun, cfg);
            if (autoNext == null) {
                gun.setCurrentAmmoCount(stack, 0);
                syncInventory(player);
            }
        }

        // Broadcast shot sound (skin override > ammo shoot sound)
        ResourceLocation shootSnd = skin.shootSoundOverride != null ? skin.shootSoundOverride : ammo.shootSound;
        if (shootSnd != null) {
            float pitchMod = 0.88f + 0.20f * chargeRatio;
            ChargeWeaponNetwork.broadcastWorldSound(serverLevel, player.getEyePosition(), shootSnd, 1.05f, pitchMod, 48f);
        }
        ChargeWeaponNetwork.sendToPlayer(player,
                ChargeWeaponNetwork.FeedbackS2CPacket.shotConfirmed(shootSnd, arrowsToFire));
    }

    private static void spawnArrowBullet(ServerLevel level, ServerPlayer player, ItemStack gunStack,
                                         ChargeWeaponConfig.AmmoSpec ammo, ResourceLocation gunId,
                                         ResourceLocation displayId, GunData gunData, BulletData bulletData,
                                         float pitch, float yaw, float speed, float gravity, float damage,
                                         float headshotMult, float spread, float chargeRatio,
                                         ChargeArrowData.PickupMode pickupMode,
                                         int nextRecoverUsed, int maxRecoverCount) {
        EntityKineticBullet bullet = new EntityKineticBullet(
                level, player, gunStack, ammo.id, gunId, displayId, ammo.enableTracer, gunData, bulletData);

        if ((Object) bullet instanceof ChargeBulletAccessor acc) {
            acc.tml$setSpeed(speed);
            acc.tml$setGravity(gravity);
            acc.tml$setPierce(ammo.pierce);
            acc.tml$setArmorIgnore(ammo.armorIgnore);
            acc.tml$setHeadShot(headshotMult);
            acc.tml$setKnockback(0.25f + 0.55f * chargeRatio);
            acc.tml$setExplosion(false);
            acc.tml$setIgniteEntity(false);
            acc.tml$setIgniteBlock(false);
            acc.tml$setIsTracerAmmo(ammo.enableTracer);
            acc.tml$setLife(Math.max(100, Math.round(5.0f * 20f)));
        }

        ChargeArrowData data = new ChargeArrowData(
                ammo.effect.type, chargeRatio, ammo.trailParticle, ammo.impactSound, ammo.tracerColor);
        data.serverEffectSpec = ammo.effect;
        data.shooterUuid = player.getUUID();
        data.damageOverride = damage;
        data.pickupMode = pickupMode;
        data.ammoId = ammo.id;
        data.nextRecoverUsed = nextRecoverUsed;
        data.maxRecoverCount = maxRecoverCount;
        data.recoverLifetimeTicks = ammo.recoverLifetimeTicks;
        data.recoverFromEntities = ammo.recoverFromEntities;
        data.enableTracer = ammo.enableTracer;
        if ((Object) bullet instanceof ChargeArrowAccess arrowAccess) {
            arrowAccess.tml$setChargeArrowData(data);
        }

        double jitterX = (level.random.nextDouble() - 0.5) * spread * 0.16;
        double jitterY = (level.random.nextDouble() - 0.5) * spread * 0.16;
        bullet.setPos(player.getX(), player.getEyeY() - 0.10, player.getZ());
        bullet.setCameraXRot(pitch);
        bullet.setCameraYRot(yaw);
        bullet.shootFromRotation(player, pitch, yaw, 0.0f, speed, new Vector2d(jitterX, jitterY));
        level.addFreshEntity(bullet);
    }

    /**
     * Ensures the gun's active ammo has stock. If the active arrow type is exhausted, cleanly
     * switches to the next available type in inventory (never mixing within a single shot).
     */
    private static ChargeWeaponConfig.AmmoSpec ensureAvailableAmmo(ServerPlayer player, ItemStack stack,
                                                                   IGun gun, ChargeWeaponConfig cfg) {
        ChargeWeaponConfig.AmmoSpec current = cfg.resolveActiveAmmo(stack);
        if (ChargeWeaponAmmoHelper.countAmmo(player, current.id) > 0) {
            if (stack.getTag() == null || !stack.getTag().contains(cfg.ammoNbtKey)) {
                cfg.writeActiveAmmo(stack, current.id);
            }
            return current;
        }
        ChargeWeaponConfig.AmmoSpec fallback = ChargeWeaponAmmoHelper.findFirstAvailable(player, cfg);
        if (fallback == null) return null;
        cfg.writeActiveAmmo(stack, fallback.id);
        int cnt = ChargeWeaponAmmoHelper.countAmmo(player, fallback.id);
        gun.setCurrentAmmoCount(stack, cnt > 0 ? 1 : 0);
        syncInventory(player);
        ChargeWeaponNetwork.sendToPlayer(player,
                ChargeWeaponNetwork.FeedbackS2CPacket.ammoFeedback(
                        ChargeWeaponNetwork.FeedbackType.AMMO_AUTO_SWITCHED, fallback.id, fallback.nameKey, cnt));
        return fallback;
    }

    private static void syncInventory(ServerPlayer player) {
        player.getInventory().setChanged();
        player.containerMenu.broadcastChanges();
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() != null) {
            STATES.remove(event.getEntity().getUUID());
        }
    }

    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        STATES.clear();
    }
}
