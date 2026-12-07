package com.example.taczmeshloader.nzmfx;

import com.google.gson.*;
import static com.example.taczmeshloader.nzmfx.ScorpionAudioGraph.*;

/** Authored insertion sound follows the authoritative commit; this changes no ammunition. */
final class ScorpionReloadPlan {
    private ScorpionReloadPlan() {}
    static JsonObject retime(JsonObject plan,long commitOffsetMs,long lengthMs) {
        JsonObject result=plan.deepCopy();
        double duration=number(plan,"duration",0),seat=number(plan,"commit_time",0);
        double length=Math.max(1,lengthMs)/1000.0;
        double commit=Math.max(0,Math.min(lengthMs,commitOffsetMs))/1000.0;
        boolean single=plan.has("authored")&&plan.get("authored").getAsBoolean()&&seat>0&&seat<duration;
        for(JsonElement item:array(result,"notifies")) {
            JsonObject event=item.getAsJsonObject();double t=number(event,"time",0);
            double mapped=single?(t<=seat?t/seat*commit:commit+(t-seat)/(duration-seat)*(length-commit)):
                t/Math.max(.001,duration)*length;
            event.addProperty("time",mapped);
        }
        result.addProperty("duration",length);return result;
    }
}
