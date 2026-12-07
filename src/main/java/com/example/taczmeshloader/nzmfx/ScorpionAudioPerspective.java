package com.example.taczmeshloader.nzmfx;
import com.google.gson.*;
import static com.example.taczmeshloader.nzmfx.ScorpionAudioGraph.*;

/** Exact GP flag=2 -> flag=4 or explicitly shared flag=0; never a suffix fallback to first-person. */
public final class ScorpionAudioPerspective {
    private ScorpionAudioPerspective(){}
    public static String thirdPerson(JsonObject data,String firstPerson){
        JsonElement mapped=object(data,"third_person_events").get(firstPerson);
        if(mapped==null||mapped.isJsonNull()||!mapped.isJsonPrimitive())return null;
        String target=mapped.getAsString();return object(data,"events").has(target)?target:null;
    }
}
