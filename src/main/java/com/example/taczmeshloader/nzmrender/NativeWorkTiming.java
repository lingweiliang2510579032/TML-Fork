package com.example.taczmeshloader.nzmrender;

import com.example.taczmeshloader.render.OculusStateGuard;
import com.google.gson.JsonObject;

/** Diagnostic only. Inclusive CPU wall times, never GPU times or per-frame logging. */
public final class NativeWorkTiming {
    private static final String[] PASSES={"outside","shadow","firstPerson","worldOrOther"};
    private static final String[] PHASES={"gunRender","meshPose","boneMatrices","vertexSkin","materialSubmit","cpuVertices","paletteSnapshot","gpuDraw","gpuPaletteUpload","latePresent","shadowRouteSubmit","shadowRouteDraw","shadowGpuDraw","shadowDynamicUpload","shadowGpuPrepare","shadowReplay"};
    private static final long[][] NANOS=new long[4][16], CALLS=new long[4][16];
    private static Thread owner;
    private static boolean active;
    private static int pass,overflow;
    private NativeWorkTiming() {}
    public static void begin() {
        active=false;
        for(long[] row:NANOS) java.util.Arrays.fill(row,0);
        for(long[] row:CALLS) java.util.Arrays.fill(row,0);
        pass=0;overflow=0;owner=Thread.currentThread();active=true;
    }
    public static long start(){return active&&Thread.currentThread()==owner?System.nanoTime():0;}
    public static int enter(boolean firstPerson) {
        if(!active||Thread.currentThread()!=owner)return -1;
        int previous=pass;
        pass=OculusStateGuard.isShadowPass()?1:firstPerson?2:3;
        return previous;
    }
    public static void leave(int previous){if(previous>=0)pass=previous;}
    public static void end(int section,long started) {
        if(started==0||!active||Thread.currentThread()!=owner)return;
        long elapsed=System.nanoTime()-started;
        if(CALLS[pass][section]>=32768){overflow++;return;}
        NANOS[pass][section]+=elapsed;CALLS[pass][section]++;
    }
    public static JsonObject finish() {
        active=false;JsonObject result=new JsonObject();
        result.addProperty("inclusiveCpuWallClock",true);result.addProperty("overflow",overflow);
        for(int p=0;p<PASSES.length;p++) {
            JsonObject phases=new JsonObject();
            for(int i=0;i<PHASES.length;i++) {
                JsonObject value=new JsonObject();value.addProperty("calls",CALLS[p][i]);
                value.addProperty("nanos",NANOS[p][i]);phases.add(PHASES[i],value);
            }
            result.add(PASSES[p],phases);
        }
        owner=null;return result;
    }
}
