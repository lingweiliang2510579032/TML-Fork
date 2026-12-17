package com.example.taczmeshloader.nzmrender.material;

import com.google.gson.JsonObject;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.HashMap;
import org.lwjgl.opengl.GL20;

/** Opt-in observations within the existing script-test session; no production disk output. */
public final class NativeFxDiagnostics {
    private static final String DIRECTORY=System.getProperty("tml.scorpion.probeDir","");
    private static final HashMap<String,Long> LAST=new HashMap<>();
    public static void material(String id,int kind,float expectedTime) {
        if(DIRECTORY.isBlank())return;
        long now=System.currentTimeMillis();
        if(now-LAST.getOrDefault(id,0L)<500)return;
        LAST.put(id,now);
        int program=GL20.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        int time=GL20.glGetUniformLocation(program,"NzmTime");
        int type=GL20.glGetUniformLocation(program,"NzmKind");
        JsonObject row=new JsonObject();row.addProperty("event","material");row.addProperty("at",now);
        row.addProperty("material",id);row.addProperty("expectedTime",expectedTime);row.addProperty("expectedKind",kind);
        row.addProperty("program",program);row.addProperty("actualTime",time<0?-1:GL20.glGetUniformf(program,time));
        row.addProperty("actualKind",type<0?-1:GL20.glGetUniformi(program,type));write(row);
    }
    public static void write(JsonObject row) {
        if(DIRECTORY.isBlank())return;
        try {Files.writeString(Path.of(DIRECTORY).resolve("native-fx.jsonl"),row+"\n",StandardOpenOption.CREATE,StandardOpenOption.APPEND);}
        catch(java.io.IOException ignored) { }
    }
    private NativeFxDiagnostics() {}
}
