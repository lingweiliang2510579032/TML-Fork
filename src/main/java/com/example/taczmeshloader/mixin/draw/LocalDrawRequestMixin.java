package com.example.taczmeshloader.mixin.draw;

import com.example.taczmeshloader.draw.client.DrawProfileClient;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.tacz.guns.client.gameplay.LocalPlayerDataHolder;
import com.tacz.guns.client.gameplay.LocalPlayerDraw;
import net.minecraftforge.network.simple.SimpleChannel;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = LocalPlayerDraw.class, remap = false)
public abstract class LocalDrawRequestMixin {
    @Shadow @Final private LocalPlayerDataHolder data;

    @WrapOperation(
            method = "draw",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraftforge/network/simple/SimpleChannel;sendToServer(Ljava/lang/Object;)V"
            ),
            require = 0
    )
    private void tml$request(SimpleChannel channel, Object message, Operation<Void> original) {
        if (!DrawProfileClient.request(data.clientDrawTimestamp)) {
            original.call(channel, message);
        }
    }
}
