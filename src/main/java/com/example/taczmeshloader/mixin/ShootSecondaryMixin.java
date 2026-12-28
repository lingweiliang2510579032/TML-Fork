package com.example.taczmeshloader.mixin;

import com.example.taczmeshloader.client.SecondaryFireClient;
import com.tacz.guns.client.gameplay.LocalPlayerDataHolder;
import com.tacz.guns.client.gameplay.LocalPlayerShoot;
import net.minecraftforge.network.simple.SimpleChannel;
import java.util.concurrent.*;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;

@Mixin(value=LocalPlayerShoot.class,remap=false)
public abstract class ShootSecondaryMixin {
    @Shadow @Final private LocalPlayerDataHolder data;
    @Redirect(method="doShoot",at=@At(value="INVOKE",target="Ljava/util/concurrent/ScheduledExecutorService;scheduleAtFixedRate(Ljava/lang/Runnable;JJLjava/util/concurrent/TimeUnit;)Ljava/util/concurrent/ScheduledFuture;"),require=1)
    private ScheduledFuture<?> tml$capture(ScheduledExecutorService executor,Runnable action,long delay,long period,TimeUnit unit) {
        return executor.scheduleAtFixedRate(SecondaryFireClient.capture(action),delay,period,unit);
    }
    @Redirect(method="lambda$doShoot$2",at=@At(value="INVOKE",target="Lnet/minecraftforge/network/simple/SimpleChannel;sendToServer(Ljava/lang/Object;)V"),require=0)
    private void tml$sendLegacy(SimpleChannel channel,Object message) {
        SecondaryFireClient.send(channel,message,data);
    }
    @Redirect(method="lambda$doShoot$3",at=@At(value="INVOKE",target="Lnet/minecraftforge/network/simple/SimpleChannel;sendToServer(Ljava/lang/Object;)V"),require=0)
    private void tml$send(SimpleChannel channel,Object message) {
        SecondaryFireClient.send(channel,message,data);
    }
}
