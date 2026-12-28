package com.example.taczmeshloader.nzmrender.material;

import com.google.gson.*;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.renderer.ShaderInstance;
import java.nio.*;
import java.nio.file.*;
import java.util.*;
import org.lwjgl.system.MemoryUtil;
import static org.lwjgl.opengl.GL40.*;

/** Diagnostic only: one real-target readback per rig per owner generation, outside frame windows. */
public final class NativeShadowRouteWitness {
    private static final Set<String> witnessed=new HashSet<>();
    private static final Set<Integer> borrowed=new HashSet<>();
    private static final JsonArray samples=new JsonArray(),events=new JsonArray();
    private static final boolean ENABLED=!System.getProperty("tml.scorpion.probeDir", "").isEmpty();
    private static boolean timing;
    private static int readsDuringTiming;
    private NativeShadowRouteWitness(){}
    public static void begin(){timing=true;NativeShadowGpuRoute.begin();}
    public static JsonObject finish(){
        try{JsonObject r=NativeShadowGpuRoute.finish();r.addProperty("witnessReadsDuringTiming",readsDuringTiming);return r;}
        finally{timing=false;}
    }
    public static void draw(ShaderInstance shader,int count,String mode,int vao){
        String rig=NativeShadowGpuRoute.activeRig();
        if(rig==null)return;
        if(!ENABLED){NativeShadowGpuRoute.draw(shader,count,mode,vao);return;}
        if(timing||witnessed.contains(rig)){NativeShadowGpuRoute.draw(shader,count,mode,vao);return;}
        if(!rig.equals("left_weapon")&&!rig.equals("right_weapon"))throw new IllegalStateException("ROUTE_WITNESS_RIG");
        JsonObject r=new JsonObject();r.addProperty("rig",rig);r.addProperty("ownerGeneration",NativeShadowGpuRoute.finish().get("ownerGeneration").getAsInt());r.addProperty("program",shader.getId());r.addProperty("outsideTiming",!timing);
        try {
            int fbo=glGetInteger(GL_DRAW_FRAMEBUFFER_BINDING);int[] viewport=new int[4];glGetIntegerv(GL_VIEWPORT,viewport);
            if(fbo==0||glCheckFramebufferStatus(GL_DRAW_FRAMEBUFFER)!=GL_FRAMEBUFFER_COMPLETE||viewport[0]!=0||viewport[1]!=0||viewport[2]!=viewport[3]||viewport[2]<256||viewport[2]>8192)
                throw new IllegalStateException("ROUTE_WITNESS_TARGET");
            r.addProperty("framebuffer",fbo);var cache=NativeShadowCacheWitness.caches();JsonObject raw;
            try(ShadowRawGlScope scope=new ShadowRawGlScope()){
                raw=scope.snapshot();if(timing)readsDuringTiming++;
                byte[] before=image(fbo,viewport[2],viewport[3]);
                NativeShadowGpuRoute.draw(shader,count,mode,vao);
                byte[] after=image(fbo,viewport[2],viewport[3]);int pixels=viewport[2]*viewport[3],colors=0,depths=0;
                try(ShadowRawGlScope check=new ShadowRawGlScope()){
                    boolean unchanged=raw.equals(check.snapshot());r.addProperty("rawStatePreservedBeforeWitnessRestore",unchanged);
                    if(!unchanged)throw new IllegalStateException("ROUTE_WITNESS_RAW_STATE_LEAK");
                }
                for(int i=0;i<pixels;i++){
                    boolean c=false,z=false;
                    for(int k=0;k<4;k++){if(before[i*4+k]!=after[i*4+k])c=true;if(before[pixels*4+i*4+k]!=after[pixels*4+i*4+k])z=true;}
                    if(c)colors++;if(z)depths++;
                }
                r.addProperty("changedColorPixels",colors);r.addProperty("changedDepthPixels",depths);
            }
            JsonObject after;try(ShadowRawGlScope scope=new ShadowRawGlScope()){after=scope.snapshot();}
            boolean rawSame=raw.equals(after),cacheSame=cache.same(NativeShadowCacheWitness.caches());
            r.addProperty("rawStateRestored",rawSame);r.addProperty("javaCachesUnchanged",cacheSame);r.addProperty("cacheReferenceCount",cache.references.size());
            r.addProperty("borrowedProgramPreserved",glIsProgram(shader.getId()));
            if(!rawSame||!cacheSame||!glIsProgram(shader.getId()))throw new IllegalStateException("ROUTE_WITNESS_STATE");
            borrowed.add(shader.getId());witnessed.add(rig);r.addProperty("ok",true);
        }catch(Throwable failure){r.addProperty("ok",false);r.addProperty("errorClass",failure.getClass().getName());throw new IllegalStateException("ROUTE_WITNESS_DRAW_FAILED",failure);}
        finally{samples.add(r);write();}
    }
    private static NativeShadowGpuOwner currentOwner()throws ReflectiveOperationException{
        NativeShadowGpuOwner result=null;int fields=0;
        for(var f:NativeShadowGpuRoute.class.getDeclaredFields())if(f.getType()==NativeShadowGpuOwner.class){
            if(!java.lang.reflect.Modifier.isStatic(f.getModifiers()))throw new IllegalStateException("ROUTE_OWNER_NOT_STATIC");
            f.setAccessible(true);result=(NativeShadowGpuOwner)f.get(null);fields++;
        }
        if(fields!=1)throw new IllegalStateException("ROUTE_OWNER_LAYOUT");return result;
    }
    private static Set<NativeShadowGpuOwner.Entry> entries(NativeShadowGpuOwner owner)throws ReflectiveOperationException{
        Set<NativeShadowGpuOwner.Entry> result=Collections.newSetFromMap(new IdentityHashMap<>());int fields=0;
        for(var f:NativeShadowGpuOwner.class.getDeclaredFields())if(f.getType()==NativeShadowGpuOwner.Entry[].class){
            f.setAccessible(true);for(var e:(NativeShadowGpuOwner.Entry[])f.get(owner))if(e!=null)result.add(e);fields++;
        }
        if(fields!=1)throw new IllegalStateException("ROUTE_ENTRY_LAYOUT");return result;
    }
    public static void invalidate(String reason){
        if(!ENABLED){
            if("minecraft_close".equals(reason))NativeShadowGpuRoute.shutdown();
            else NativeShadowGpuRoute.invalidate(reason);
            return;
        }
        JsonObject event=new JsonObject();event.addProperty("reason",reason);event.addProperty("renderThread",RenderSystem.isOnRenderThread());
        event.addProperty("contextCurrent",org.lwjgl.glfw.GLFW.glfwGetCurrentContext()!=0L);
        try {
            NativeShadowGpuOwner previous=currentOwner();event.addProperty("hadOwner",previous!=null);
            event.addProperty("ownerGeneration",NativeShadowGpuRoute.finish().get("ownerGeneration").getAsInt());
            NativeShadowOwnerWitness witness=previous==null?null:NativeShadowOwnerWitness.capture(previous,entries(previous),borrowed.stream().mapToInt(Integer::intValue).toArray());
            JsonObject before;try(ShadowRawGlScope scope=new ShadowRawGlScope()){
                before=scope.snapshot();if("minecraft_close".equals(reason))NativeShadowGpuRoute.shutdown();else NativeShadowGpuRoute.invalidate(reason);
                try(ShadowRawGlScope check=new ShadowRawGlScope()){
                    boolean unchanged=before.equals(check.snapshot());event.addProperty("rawStatePreservedBeforeWitnessRestore",unchanged);
                    if(!unchanged)throw new IllegalStateException("ROUTE_WITNESS_RELEASE_RAW_LEAK");
                }
            }
            JsonObject after;try(ShadowRawGlScope scope=new ShadowRawGlScope()){after=scope.snapshot();}
            event.addProperty("rawStateRestored",before.equals(after));
            if(witness!=null){event.add("objects",witness.afterClose());previous.close();event.addProperty("repeatedClosePassed",true);}
            if(!before.equals(after)||currentOwner()!=null)throw new IllegalStateException("ROUTE_WITNESS_RELEASE");
            borrowed.clear();witnessed.clear();event.addProperty("ok",true);
        }catch(Throwable failure){event.addProperty("ok",false);event.addProperty("errorClass",failure.getClass().getName());throw new IllegalStateException("ROUTE_WITNESS_INVALIDATION_FAILED",failure);}
        finally{events.add(event);write();}
    }
    public static void shutdown(){
        // Failure is persisted, while the host must still destroy its window normally.
        try{invalidate("minecraft_close");}catch(Throwable failure){}
    }
    private static void write(){
        String value=System.getProperty("tml.scorpion.probeDir","");if(value.isEmpty())return;
        String allowedRoot=System.getProperty("tml.probe.dir","");if(allowedRoot.isEmpty())return;
        try{
            Path dir=Path.of(value).toRealPath();if(!dir.getParent().equals(Path.of(allowedRoot).toRealPath()))throw new IllegalStateException("ROUTE_WITNESS_DIRECTORY");
            JsonObject result=new JsonObject();result.add("samples",samples.deepCopy());result.add("events",events.deepCopy());result.addProperty("readsDuringTiming",readsDuringTiming);
            Path temp=dir.resolve("shadow-route-witness.json.tmp");Files.writeString(temp,result.toString(),java.nio.charset.StandardCharsets.UTF_8);
            Files.move(temp,dir.resolve("shadow-route-witness.json"),StandardCopyOption.REPLACE_EXISTING);
        }catch(java.io.IOException failure){throw new IllegalStateException("ROUTE_WITNESS_WRITE",failure);}
    }
    private static byte[] image(int fbo,int width,int height){
        int size=Math.multiplyExact(Math.multiplyExact(width,height),4);byte[] result=new byte[size*2];ByteBuffer bytes=MemoryUtil.memAlloc(size);
        try(ShadowRawGlScope scope=new ShadowRawGlScope()){
            glBindFramebuffer(GL_READ_FRAMEBUFFER,fbo);int read=glGetInteger(GL_READ_BUFFER);
            try{
                glBindBuffer(GL_PIXEL_PACK_BUFFER,0);glPixelStorei(GL_PACK_ALIGNMENT,1);glPixelStorei(GL_PACK_ROW_LENGTH,0);glPixelStorei(GL_PACK_SKIP_ROWS,0);glPixelStorei(GL_PACK_SKIP_PIXELS,0);glPixelStorei(GL_PACK_SWAP_BYTES,0);glPixelStorei(GL_PACK_LSB_FIRST,0);
                glReadBuffer(GL_COLOR_ATTACHMENT0);glReadPixels(0,0,width,height,GL_RGBA,GL_UNSIGNED_BYTE,bytes);bytes.get(result,0,size);bytes.clear();
                glReadPixels(0,0,width,height,GL_DEPTH_COMPONENT,GL_FLOAT,bytes);bytes.get(result,size,size);
            }finally{glReadBuffer(read);}
        }finally{MemoryUtil.memFree(bytes);}return result;
    }
}
