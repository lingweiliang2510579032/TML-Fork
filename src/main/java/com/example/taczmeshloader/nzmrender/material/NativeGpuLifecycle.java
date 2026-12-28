package com.example.taczmeshloader.nzmrender.material;

import com.mojang.blaze3d.systems.RenderSystem;
import com.example.taczmeshloader.nzmrender.NativeGunModel;
import com.example.taczmeshloader.nzmrender.NativeLatePass;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;

@EventBusSubscriber(modid="taczmeshloader",value=Dist.CLIENT)
public final class NativeGpuLifecycle {
    private NativeGpuLifecycle(){}
    private static void reset(){
        NativeGpuMesh.invalidateAll();
        NativeGunModel.requeueAllLoadedGpuPrewarm();
    }
    @SubscribeEvent public static void disconnect(ClientPlayerNetworkEvent.LoggingOut event) {
        if(RenderSystem.isOnRenderThread())reset();else RenderSystem.recordRenderCall(NativeGpuLifecycle::reset);
    }
}
