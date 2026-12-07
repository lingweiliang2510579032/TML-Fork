package com.example.taczmeshloader.nzmrender.material;

import com.mojang.blaze3d.systems.RenderSystem;
import com.example.taczmeshloader.nzmrender.NativeGunModel;
import com.example.taczmeshloader.nzmrender.NativeLatePass;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;

@Mod.EventBusSubscriber(modid="taczmeshloader",value=Dist.CLIENT)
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
