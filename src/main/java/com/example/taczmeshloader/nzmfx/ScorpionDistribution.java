package com.example.taczmeshloader.nzmfx;

import com.google.gson.*;
import org.joml.Vector3f;
import static com.example.taczmeshloader.nzmfx.ScorpionAudioGraph.*;

/** Evaluates the preserved raw constant/uniform/lookup-table subset without changing source units. */
final class ScorpionDistribution {
    static float scalar(JsonObject d,float time,float random,float fallback) {
        if(d.size()==0)return fallback;
        JsonObject table=object(d,"Table");JsonArray values=array(table,"Values");
        if(values.size()==0)return (float)(number(d,"MinValue",fallback)*(1-random)+number(d,"MaxValue",fallback)*random);
        return value(table,time,random,0,1,fallback);
    }
    static Vector3f vector(JsonObject d,float time,float random,Vector3f fallback) {
        if(d.size()==0)return new Vector3f(fallback);
        JsonObject table=object(d,"Table");
        // UE4 cooks LockedAxes values into Table.Values while leaving uncooked editor defaults in MinValueVec/MaxValueVec.
        if(array(table,"Values").size()<3&&d.has("MinValueVec")) {
            Vector3f lo=xyz(object(d,"MinValueVec"),fallback),hi=xyz(object(d,"MaxValueVec"),lo);
            return lo.lerp(hi,random);
        }
        return new Vector3f(value(table,time,random,0,3,fallback.x),value(table,time,random,1,3,fallback.y),value(table,time,random,2,3,fallback.z));
    }
    private static float value(JsonObject table,float time,float random,int component,int dimensions,float fallback) {
        JsonArray values=array(table,"Values");if(values.size()==0)return fallback;
        int count=Math.max(1,(int)number(table,"EntryCount",1)),stride=Math.max(dimensions,(int)number(table,"EntryStride",dimensions));
        double sample=Math.max(0,Math.min(count-1,(time-number(table,"TimeBias",0))*number(table,"TimeScale",0)));
        int a=(int)sample,b=Math.min(count-1,a+1);float mix=(float)(sample-a);
        float low=at(values,a*stride+component,fallback)*(1-mix)+at(values,b*stride+component,fallback)*mix;
        int op=(int)number(table,"Op",1);
        if(op==2||op==3) {
            float high=at(values,a*stride+dimensions+component,low)*(1-mix)+at(values,b*stride+dimensions+component,low)*mix;
            return low+(high-low)*(op==3?(random<.5f?0:1):random);
        }
        return low;
    }
    private static float at(JsonArray a,int i,float fallback){return i>=0&&i<a.size()?a.get(i).getAsFloat():fallback;}
    static Vector3f xyz(JsonObject p,Vector3f fallback){return new Vector3f((float)number(p,"X",fallback.x),(float)number(p,"Y",fallback.y),(float)number(p,"Z",fallback.z));}
}
