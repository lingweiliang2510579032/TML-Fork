package com.example.taczmeshloader.nzmrender;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.systems.RenderSystem;
import org.lwjgl.opengl.*;

/** Bounded diagnostic evidence; state snapshots run only outside timed windows. */
public final class NativeFppFilterWitness {
    private static final boolean ENABLED=!System.getProperty("tml.scorpion.probeDir", "").isEmpty();
    private static boolean active;
    private static long captures,draws,depthClampDraws,created,closed,releasedLiveObjects,stateChecks,stateFailures;
    private static long sampledCaptures,sampledDraws,sampledClamps;
    private static String firstFailure;
    private static final JsonArray programs=new JsonArray();
    private NativeFppFilterWitness() {}
    public static void begin() {if(!ENABLED)return;active=true;sampledCaptures=sampledDraws=sampledClamps=0;}
    public static void captured() {if(!ENABLED)return;captures++;if(active)sampledCaptures++;}
    public static void created() {if(!ENABLED)return;created++;}
    public static void closed() {if(!ENABLED)return;closed++;}
    public static void released(int texture,int buffer) {if(!ENABLED)return;
        if(texture!=0&&GL11.glIsTexture(texture))releasedLiveObjects++;
        if(buffer!=0&&GL15.glIsBuffer(buffer))releasedLiveObjects++;
    }
    public static void drawing() {if(!ENABLED)return;
        draws++;if(active)sampledDraws++;
        if(GL11.glIsEnabled(GL32.GL_DEPTH_CLAMP)) {depthClampDraws++;if(active)sampledClamps++;}
        if(!active&&programs.size()<8) {
            JsonObject row=new JsonObject();
            row.addProperty("shader",RenderSystem.getShader()==null?null:RenderSystem.getShader().getName());
            row.addProperty("activeUnit",GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE)-GL13.GL_TEXTURE0);
            programs.add(row);
        }
    }
    public static int[] stateBefore() {
        if(!ENABLED||active)return null;
        return state();
    }
    private static int[] state() {
        int[] values=new int[24];
        int activeUnit=GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        values[0]=activeUnit;values[1]=GL11.glGetInteger(GL31.GL_TEXTURE_BUFFER);
        values[2]=GL11.glIsEnabled(GL32.GL_DEPTH_CLAMP)?1:0;
        int offset=3;
        try {
            for(int unit=11;unit<16;unit++) {
                GL13.glActiveTexture(GL13.GL_TEXTURE0+unit);
                values[offset++]=GL11.glGetInteger(GL31.GL_TEXTURE_BINDING_BUFFER);
                values[offset++]=GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
                values[offset++]=GL30.glGetIntegeri(GL33.GL_SAMPLER_BINDING,unit);
                // The engine's logical 2D array covers 0..11; TBO units 12..15 have no logical slot.
                values[offset++]=unit==11?RenderSystem.getShaderTexture(unit):0;
            }
        } finally {GL13.glActiveTexture(activeUnit);}
        values[23]=GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        return values;
    }
    public static void stateAfter(int[] expected,String phase) {
        if(expected==null)return;
        stateChecks++;
        int[] actual=state();
        for(int i=0;i<expected.length;i++)if(expected[i]!=actual[i]) {
            stateFailures++;
            if(firstFailure==null)firstFailure=phase+" index="+i+" expected="+expected[i]+" actual="+actual[i];
            break;
        }
    }
    public static JsonObject finish() {
        active=false;
        return snapshot();
    }
    public static void writeSnapshot() {
        String directory=System.getProperty("tml.scorpion.probeDir");
        if(directory==null)return;
        try {
            java.nio.file.Files.writeString(java.nio.file.Path.of(directory,"fpp-filter-witness.json"),
                new com.google.gson.GsonBuilder().setPrettyPrinting().create().toJson(snapshot()),
                java.nio.charset.StandardCharsets.UTF_8);
        } catch(java.io.IOException failure) {
            com.mojang.logging.LogUtils.getLogger().warn("FPP witness snapshot write failed",failure);
        }
    }
    private static JsonObject snapshot() {
        JsonObject out=new JsonObject();
        out.addProperty("enabled",Boolean.parseBoolean(System.getProperty("tml.fppFilteredRoute", "true")));
        out.addProperty("captures",captures);out.addProperty("draws",draws);/*123:FPP_COMMAND_LIFECYCLE:Snapshot:BEGIN*/
        out.add("commandLifecycle",NativeFppCommandLifecycle123.snapshot());
/*123:FPP_COMMAND_LIFECYCLE:Snapshot:END*/
        out.addProperty("depthClampDraws",depthClampDraws);
        out.addProperty("created",created);out.addProperty("closed",closed);
        out.addProperty("releasedLiveObjects",releasedLiveObjects);
        out.addProperty("stateChecksOutsideTiming",stateChecks);out.addProperty("stateFailures",stateFailures);
        out.addProperty("firstFailure",firstFailure);
        out.addProperty("windowCaptures",sampledCaptures);out.addProperty("windowDraws",sampledDraws);
        out.addProperty("windowDepthClampDraws",sampledClamps);out.add("programSamples",programs.deepCopy());
        return out;
    }
}
