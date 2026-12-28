package com.example.taczmeshloader.lrtactical;

import me.xjqsh.lrtactical.api.item.IMeleeWeapon;
import me.xjqsh.lrtactical.capability.CombatProperties;
import me.xjqsh.lrtactical.capability.CombatPropertiesProvider;
import me.xjqsh.lrtactical.item.index.MeleeWeaponIndex;
import me.xjqsh.lrtactical.resource.CommonAssetsManager;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Server-authoritative handler for data-driven LRTactical melee mode switching.
 * Only classloaded when LRTactical is installed.
 */
public final class LrMeleeModeSwitchServer {

    private static final Map<UUID, Long> LAST_SWITCH_TICK = new ConcurrentHashMap<>();

    private LrMeleeModeSwitchServer() {}

    public static void handleSwitchRequest(ServerPlayer player) {
        if (player == null || !player.isAlive() || player.isSpectator()) return;
        ItemStack stack = player.getMainHandItem();
        if (stack.isEmpty() || !(stack.getItem() instanceof IMeleeWeapon melee)) return;

        ResourceLocation currentId = melee.getId(stack);
        MeleeModeRegistry.ModeSwitchSpec spec = MeleeModeRegistry.get(currentId);
        if (spec == null || spec.nextId == null || spec.nextId.equals(currentId)) return;

        MeleeWeaponIndex<?> targetIdx = CommonAssetsManager.get().getMeleeIndex(spec.nextId);
        if (targetIdx == null) return;

        long nowTick = player.level().getGameTime();
        Long lastTick = LAST_SWITCH_TICK.get(player.getUUID());
        if (lastTick != null && nowTick >= lastTick && (nowTick - lastTick) < spec.cooldownTicks) {
            return;
        }

        CombatProperties combat = player.getCapability(CombatPropertiesProvider.CAPABILITY).resolve().orElse(null);
        if (combat != null && (combat.isDrawing() || combat.getCoolDownTick() > 2)) {
            return;
        }

        int oldMax = stack.getMaxDamage();
        int oldDmg = stack.getDamageValue();
        int newMax = targetIdx.getMaxDurability();

        melee.setId(stack, spec.nextId);
        if (oldMax > 0 && newMax > 0 && oldMax != newMax && oldDmg > 0) {
            int scaled = Math.min(newMax - 1, Math.round((float) oldDmg * newMax / (float) oldMax));
            stack.setDamageValue(Math.max(0, scaled));
        }

        LAST_SWITCH_TICK.put(player.getUUID(), nowTick);
        player.inventoryMenu.broadcastChanges();
        MeleeModeSwitchNetwork.sendSwitchConfirm(player, spec.nextId);

        if (!spec.hintKey.isEmpty()) {
            player.displayClientMessage(Component.translatable(spec.hintKey), true);
        }
    }
}
