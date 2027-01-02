package com.example.taczmeshloader.mixin;

import com.example.taczmeshloader.client.SecondaryFireClient;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.tacz.guns.client.gameplay.LocalPlayerDataHolder;
import com.tacz.guns.client.gameplay.LocalPlayerShoot;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

@Mixin(value = LocalPlayerShoot.class, remap = false)
public abstract class ShootSecondaryMixin {
    @Shadow @Final private LocalPlayerDataHolder data;

    @WrapOperation(
            method = {"doShoot", "shoot"},
            at = @At(
                    value = "INVOKE",
                    target = "Ljava/util/concurrent/ScheduledExecutorService;scheduleAtFixedRate(Ljava/lang/Runnable;JJLjava/util/concurrent/TimeUnit;)Ljava/util/concurrent/ScheduledFuture;"
            ),
            require = 0
    )
    private ScheduledFuture<?> tml$capture(ScheduledExecutorService executor, Runnable action,
                                           long delay, long period, TimeUnit unit,
                                           Operation<ScheduledFuture<?>> original) {
        return original.call(executor, SecondaryFireClient.capture(action), delay, period, unit);
    }

    @WrapOperation(
            method = {"lambda$doShoot$1", "lambda$doShoot$2", "lambda$doShoot$3", "lambda$doShoot$4", "doShoot", "shoot"},
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/neoforged/neoforge/network/PacketDistributor;sendToServer(Lnet/minecraft/network/protocol/common/custom/CustomPacketPayload;[Lnet/minecraft/network/protocol/common/custom/CustomPacketPayload;)V"
            ),
            require = 0
    )
    private void tml$send(CustomPacketPayload payload, CustomPacketPayload[] extra, Operation<Void> original) {
        if (!SecondaryFireClient.dispatchIfSecondary(data)) {
            original.call(payload, extra);
        }
    }
}
