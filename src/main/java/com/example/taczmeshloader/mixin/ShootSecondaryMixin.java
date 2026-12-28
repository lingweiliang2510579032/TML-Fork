package com.example.taczmeshloader.mixin;

import com.example.taczmeshloader.client.SecondaryFireClient;
import com.tacz.guns.client.gameplay.LocalPlayerDataHolder;
import com.tacz.guns.client.gameplay.LocalPlayerShoot;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

@Mixin(value = LocalPlayerShoot.class, remap = false)
public abstract class ShootSecondaryMixin {
    @Shadow @Final private LocalPlayerDataHolder data;

    @Redirect(
            method = "doShoot",
            at = @At(
                    value = "INVOKE",
                    target = "Ljava/util/concurrent/ScheduledExecutorService;scheduleAtFixedRate(Ljava/lang/Runnable;JJLjava/util/concurrent/TimeUnit;)Ljava/util/concurrent/ScheduledFuture;"
            ),
            require = 1
    )
    private ScheduledFuture<?> tml$capture(ScheduledExecutorService executor, Runnable action, long delay, long period, TimeUnit unit) {
        return executor.scheduleAtFixedRate(SecondaryFireClient.capture(action), delay, period, unit);
    }

    @Redirect(
            method = "lambda$doShoot$3",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/neoforged/neoforge/network/PacketDistributor;sendToServer(Lnet/minecraft/network/protocol/common/custom/CustomPacketPayload;[Lnet/minecraft/network/protocol/common/custom/CustomPacketPayload;)V"
            ),
            require = 1
    )
    private void tml$send(CustomPacketPayload payload, CustomPacketPayload[] extra) {
        SecondaryFireClient.send(payload, extra, data);
    }
}
