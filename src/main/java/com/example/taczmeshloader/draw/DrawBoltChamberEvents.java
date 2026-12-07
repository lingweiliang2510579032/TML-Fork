package com.example.taczmeshloader.draw;

import com.example.taczmeshloader.network.SecondaryFirePolicy;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.api.item.gun.AbstractGunItem;
import com.tacz.guns.entity.shooter.ShooterDataHolder;
import com.tacz.guns.item.ModernKineticGunScriptAPI;
import com.tacz.guns.resource.index.CommonGunIndex;
import com.tacz.guns.resource.pojo.data.gun.Bolt;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.event.entity.living.LivingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.Optional;

/**
 * Data-driven draw-bolt chambering for {@code manual_action} guns whose {@code draw} animation
 * already cycles the bolt ({@code script_param.draw_bolt_feed_time >= 0}).
 *
 * <p>Prevents double bolt-cycling when switching away before a post-shot bolt finishes and
 * switching back: once the draw animation reaches its bolt-closing moment, a round is chambered
 * cleanly on the server and synced to the client before {@code draw_time} finishes, so TaCZ's
 * auto-bolt never triggers a redundant second bolt or kicks the player out of ADS.
 */
@Mod.EventBusSubscriber(modid = "taczmeshloader")
public final class DrawBoltChamberEvents {
    private static final MethodHandle GUN_TIME_NOW_MILLIS = resolveGunTimeNowMillis();

    private DrawBoltChamberEvents() {}

    private static MethodHandle resolveGunTimeNowMillis() {
        try {
            Class<?> cls = Class.forName("com.tacz.guns.util.time.GunTime");
            return MethodHandles.publicLookup().findStatic(cls, "nowMillis", MethodType.methodType(long.class));
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static long gunNowMillis() {
        if (GUN_TIME_NOW_MILLIS != null) {
            try {
                return (long) GUN_TIME_NOW_MILLIS.invokeExact();
            } catch (Throwable ignored) {
            }
        }
        return System.currentTimeMillis();
    }

    @SubscribeEvent
    public static void onLivingTick(LivingEvent.LivingTickEvent event) {
        LivingEntity entity = event.getEntity();
        if (entity == null || entity.level().isClientSide() || !entity.isAlive()) {
            return;
        }
        ItemStack mainHand = entity.getMainHandItem();
        if (mainHand.isEmpty() || !(mainHand.getItem() instanceof IGun gun) || gun.hasBulletInBarrel(mainHand)) {
            return;
        }
        IGunOperator operator = IGunOperator.fromLivingEntity(entity);
        if (operator == null) {
            return;
        }
        ShooterDataHolder data = operator.getDataHolder();
        if (data == null || data.currentGunItem == null) {
            return;
        }
        // Strictly scoped to the post-draw window before any shot has been fired on this draw.
        if (data.drawTimestamp <= 0L || data.shootTimestamp != -1L) {
            return;
        }
        if (data.isBolting || data.reloadStateType.isReloading()) {
            return;
        }
        ItemStack stack = data.currentGunItem.get();
        if (stack != mainHand) {
            return;
        }
        double feedSeconds = SecondaryFirePolicy.drawBoltFeedTime(stack);
        if (feedSeconds < 0.0) {
            return;
        }
        long elapsedMs = gunNowMillis() - data.drawTimestamp;
        if (elapsedMs < (long) (feedSeconds * 1000.0)) {
            return;
        }
        Optional<CommonGunIndex> indexOpt = TimelessAPI.getCommonGunIndex(gun.getGunId(stack));
        if (indexOpt.isEmpty() || indexOpt.get().getGunData().getBolt() != Bolt.MANUAL_ACTION) {
            return;
        }
        boolean chambered = false;
        if (gun.useInventoryAmmo(stack)) {
            if (!operator.needCheckAmmo()) {
                gun.setBulletInBarrel(stack, true);
                chambered = true;
            } else if (stack.getItem() instanceof AbstractGunItem agi && agi.hasInventoryAmmo(entity, stack, true)) {
                ModernKineticGunScriptAPI api = new ModernKineticGunScriptAPI();
                api.setItemStack(stack);
                api.setShooter(entity);
                api.setDataHolder(data);
                if (api.consumeAmmoFromPlayer(1) == 1) {
                    gun.setBulletInBarrel(stack, true);
                    chambered = true;
                }
            }
        } else {
            int mag = gun.getCurrentAmmoCount(stack);
            if (mag > 0) {
                gun.setCurrentAmmoCount(stack, mag - 1);
                gun.setBulletInBarrel(stack, true);
                chambered = true;
            }
        }
        if (chambered && entity instanceof ServerPlayer sp) {
            sp.getInventory().setChanged();
            sp.inventoryMenu.broadcastChanges();
        }
    }
}
