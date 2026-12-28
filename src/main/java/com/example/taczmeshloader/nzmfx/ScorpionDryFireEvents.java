package com.example.taczmeshloader.nzmfx;

import com.example.taczmeshloader.scorpion.ScorpionState;
import com.google.gson.JsonObject;
import java.util.Arrays;
import static com.example.taczmeshloader.nzmfx.ScorpionAudioGraph.*;

/** Actual press identities only. Each owner/backend has its own independent left/right latch. */
final class ScorpionDryFireEvents {
    private final boolean[] held=new boolean[2];
    private final long[] starts={Long.MIN_VALUE,Long.MIN_VALUE};
    boolean press(ScorpionState.Side side,int ammo,boolean reloading,long start,long now){
        if(side==null||start<0||start>now+100)return false;
        int i=side.ordinal();
        if(held[i]||start<=starts[i])return false;
        held[i]=true;starts[i]=start;
        return ammo==0&&!reloading;
    }
    void release(ScorpionState.Side side){if(side!=null)held[side.ordinal()]=false;}
    void clear(){Arrays.fill(held,false);Arrays.fill(starts,Long.MIN_VALUE);}
    static String event(JsonObject data,String skinKey){
        return str(object(data,"dry_fire_events"),skinKey);
    }
}
