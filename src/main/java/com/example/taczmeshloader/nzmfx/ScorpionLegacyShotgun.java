package com.example.taczmeshloader.nzmfx;

import com.google.gson.*;
import java.util.Random;
import static com.example.taczmeshloader.nzmfx.ScorpionAudioGraph.*;

/** Interprets an explicitly selected and identity-checked source cue binding. */
public final class ScorpionLegacyShotgun {
    private final Random random;
    private final ScorpionAudioGraph.Sink sink;
    private long missing;
    public ScorpionLegacyShotgun(Random random,ScorpionAudioGraph.Sink sink){this.random=random;this.sink=sink;}
    public boolean post(JsonObject legacy,long when,String scope){
        return post(legacy,when,scope,false);
    }
    public boolean post(JsonObject legacy,long when,String scope,boolean thirdPerson){
        if(!NativeAudioRouting.cueIdentity(legacy,thirdPerson)){missing++;return false;}
        JsonObject selected=object(legacy,thirdPerson?"third_person_graph":"local_graph");
        return node(selected,(int)number(selected,"root_ref",0),when,scope,1,1,0);
    }
    private boolean node(JsonObject data,int ref,long when,String scope,double gain,double pitch,int depth){
        if(depth>16){missing++;return false;}
        JsonObject n=object(object(data,"nodes"),Integer.toString(ref));
        String kind=str(n,"class");JsonObject p=object(n,"properties");
        if(kind.equals("SoundCue"))return node(data,(int)number(p,"FirstNode",0),when,scope,
            gain*number(p,"VolumeMultiplier",1),pitch*number(p,"PitchMultiplier",1),depth+1);
        if(kind.equals("SoundNodeWave")){
            JsonObject media=object(object(data,"media"),Integer.toString(ref));
            if(str(media,"resource").isEmpty()){missing++;return false;}
            sink.play(str(media,"resource"),gain,pitch,when,number(media,"duration_seconds",0),scope);return true;
        }
        JsonArray children=array(p,"ChildNodes");
        if(kind.equals("SoundNodeModulator")){
            double p0=number(p,"PitchMin",1),p1=number(p,"PitchMax",1),v0=number(p,"VolumeMin",1),v1=number(p,"VolumeMax",1);
            pitch*=p0+(p1-p0)*random.nextDouble();gain*=v0+(v1-v0)*random.nextDouble();
        } else if(kind.equals("SoundNodeRandom")){
            JsonArray weights=array(p,"Weights");double total=0;
            for(int i=0;i<children.size();i++)total+=i<weights.size()?Math.max(0,weights.get(i).getAsDouble()):1;
            if(total<=0){missing++;return false;}
            double selected=random.nextDouble()*total;
            for(int i=0;i<children.size();i++){
                selected-=i<weights.size()?Math.max(0,weights.get(i).getAsDouble()):1;
                if(selected<0)return node(data,children.get(i).getAsInt(),when,scope,gain,pitch,depth+1);
            }
            missing++;return false;
        } else if(!kind.equals("SoundNodeAttenuation")){missing++;return false;}
        // The transport applies Minecraft attenuation remotely; this is not UE3's attenuation/LPF graph.
        boolean posted=false;
        for(JsonElement child:children)posted=node(data,child.getAsInt(),when,scope,gain,pitch,depth+1)||posted;
        return posted;
    }
    public long missing(){return missing;}
}
