package com.example.taczmeshloader.client;

import com.example.taczmeshloader.network.SecondaryFirePayload;
import com.tacz.guns.api.client.gameplay.IClientPlayerGunOperator;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.client.gameplay.LocalPlayerDataHolder;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.neoforge.network.PacketDistributor;

/** Right-click scope is copied into the existing delayed shooting task (MC 1.21.1 NeoForge). */
@OnlyIn(Dist.CLIENT)
public final class SecondaryFireClient {
    private static final ThreadLocal<Trigger> REQUEST = new ThreadLocal<>();
    private static final ThreadLocal<Trigger> ASYNC = new ThreadLocal<>();

    private record Trigger(int slot, ResourceLocation gunId) {}

    private SecondaryFireClient() {}

    public static void press(LocalPlayer player) {
        if (!(player.getMainHandItem().getItem() instanceof IGun gun)) return;
        Trigger previous = REQUEST.get();
        REQUEST.set(new Trigger(player.getInventory().selected, gun.getGunId(player.getMainHandItem())));
        try {
            var operator = IClientPlayerGunOperator.fromLocalPlayer(player);
            operator.aim(false);
            operator.shoot();
        } finally {
            if (previous == null) REQUEST.remove();
            else REQUEST.set(previous);
        }
    }

    public static Runnable capture(Runnable original) {
        Trigger captured = REQUEST.get();
        if (captured == null) return original;
        return () -> {
            Trigger previous = ASYNC.get();
            ASYNC.set(captured);
            try {
                original.run();
            } finally {
                if (previous == null) ASYNC.remove();
                else ASYNC.set(previous);
            }
        };
    }

    public static boolean dispatchIfSecondary(LocalPlayerDataHolder data) {
        Trigger trigger = ASYNC.get();
        if (trigger == null) {
            return false;
        }
        PacketDistributor.sendToServer(new SecondaryFirePayload(
                trigger.slot,
                trigger.gunId,
                data.clientShootTimestamp - data.clientBaseTimestamp));
        return true;
    }

    public static void send(CustomPacketPayload originalMessage, CustomPacketPayload[] extra, LocalPlayerDataHolder data) {
        if (!dispatchIfSecondary(data)) {
            PacketDistributor.sendToServer(originalMessage, extra);
        }
    }
}
