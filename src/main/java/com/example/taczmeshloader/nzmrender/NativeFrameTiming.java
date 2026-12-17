package com.example.taczmeshloader.nzmrender;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;

/** Bounded CPU-clock frame intervals, including pacing; not GPU timer queries. */
@EventBusSubscriber(modid="taczmeshloader",value=Dist.CLIENT)
public final class NativeFrameTiming {
    private static final int MAX_SAMPLES=8192;
    private static long[] intervals, renderPhases;
    private static int intervalCount,renderCount,rejected,overflow;
    private static long previousStart,phaseStart;
    private static boolean active,gpu;
    private static Object level,player,stack,camera;
    private NativeFrameTiming() {}
    public static void begin(){
        com.example.taczmeshloader.nzmrender.material.NativeShadowRouteWitness.begin();
        NativeWorkTiming.begin();com.example.taczmeshloader.nzmrender.NativeFppFilterWitness.begin();
        NativeShadowFrame.beginObservationWindow();
        Minecraft mc=Minecraft.getInstance();
        level=mc.level;player=mc.player;stack=mc.player.getMainHandItem();camera=mc.options.getCameraType();
        gpu=true;
        if(intervals==null)intervals=new long[MAX_SAMPLES];
        if(renderPhases==null)renderPhases=new long[MAX_SAMPLES];
        intervalCount=renderCount=rejected=overflow=0;previousStart=phaseStart=0;active=true;
    }
    @SubscribeEvent
    public static void frameStart(RenderFrameEvent.Pre event){
        if(!active)return;
        long now=System.nanoTime();
        Minecraft mc=Minecraft.getInstance();
        if(mc.level!=level||mc.player!=player||mc.player==null||mc.player.getMainHandItem()!=stack
                ||mc.options.getCameraType()!=camera||mc.getOverlay()!=null||mc.screen!=null
                ||mc.isPaused()||!mc.isWindowActive()||gpu!=true){
            rejected++;previousStart=phaseStart=0;return;
        }
        if(previousStart!=0&&intervals!=null){if(intervalCount<intervals.length)intervals[intervalCount++]=now-previousStart;else overflow++;}
        previousStart=phaseStart=now;
    }
    @SubscribeEvent
    public static void frameEnd(RenderFrameEvent.Post event){
        if(!active||phaseStart==0)return;
        long now=System.nanoTime();
        if(renderPhases!=null&&renderCount<renderPhases.length)renderPhases[renderCount++]=now-phaseStart;else overflow++;
        phaseStart=0;
    }
    public static JsonObject finish(){
        active=false;JsonObject r=new JsonObject();
        r.add("workTiming",NativeWorkTiming.finish());
        r.addProperty("fppDeferredGeometry",Boolean.parseBoolean(System.getProperty("tml.fppDeferredGeometry", "true")));
        r.add("fppFilter",com.example.taczmeshloader.nzmrender.NativeFppFilterWitness.finish());
        r.add("shadowRoute",com.example.taczmeshloader.nzmrender.material.NativeShadowRouteWitness.finish());
        r.add("shadowOwnedFrame",NativeShadowFrame.finishObservationWindow());
        r.addProperty("originalCpuPosePreserved",!Boolean.parseBoolean(System.getProperty("tml.shadowOwnedBones", "true")));r.addProperty("camera",String.valueOf(camera));
        r.addProperty("rejected",rejected);r.addProperty("overflow",overflow);
        JsonArray a=new JsonArray(),b=new JsonArray();
        if(intervals!=null)for(int i=0;i<intervalCount;i++)a.add(intervals[i]);
        if(renderPhases!=null)for(int i=0;i<renderCount;i++)b.add(renderPhases[i]);
        r.add("frameIntervalsNanos",a);r.add("renderPhaseNanos",b);
        intervals=null;renderPhases=null;
        level=player=stack=camera=null;previousStart=phaseStart=0;return r;
    }
}
