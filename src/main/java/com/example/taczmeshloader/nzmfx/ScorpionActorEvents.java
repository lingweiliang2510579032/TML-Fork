package com.example.taczmeshloader.nzmfx;

import java.util.HashMap;
import java.util.Map;

/** One accepted action per source tag/start in this weapon context; shared by local/F5. */
final class ScorpionActorEvents {
    private final Map<String,Long> starts=new HashMap<>();
    boolean observe(String tag,long start,long now){
        if((!"Weapon.Event.BeginDrawOut".equals(tag) && !"Weapon.Event.BeginInspect".equals(tag))||start<0||start>now+100)return false;
        Long previous=starts.get(tag);
        if(previous!=null&&start<=previous)return false;
        starts.put(tag,start);return true;
    }
    void clear(){starts.clear();}
}
