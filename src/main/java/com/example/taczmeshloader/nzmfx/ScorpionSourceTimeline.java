package com.example.taczmeshloader.nzmfx;

import com.google.gson.*;
import java.util.*;
import static com.example.taczmeshloader.nzmfx.ScorpionAudioGraph.*;

/** Source-notify crossings, including host-retimed clips; independent of rendering/audio devices. */
final class ScorpionSourceTimeline {
    record Event(JsonObject source,long at) {}
    private record Cursor(String clip,long start,float seconds,long now) {}
    private final Map<String,Cursor> cursors=new HashMap<>();
    List<Event> advance(JsonObject animations,String track,String clip,float seconds,long start,long now,double fixedMsPerSecond,boolean suppressOldBinding) {
        Cursor previous=cursors.get(track);
        boolean fresh=previous==null||!previous.clip.equals(clip)||previous.start!=start;
        // The playback bridge gives every real loop/restart a new segment start.
        // A repeated/backwards sample of this same segment must not lower its notify cursor.
        if(!fresh&&seconds<=previous.seconds)return List.of();
        float before=fresh?-0.00001f:previous.seconds;
        if(fresh&&suppressOldBinding&&seconds>0.35f&&now-start>500)before=seconds;
        List<Event> result=new ArrayList<>();
        for(JsonElement el:array(object(animations,clip),"notifies")) {
            JsonObject n=el.getAsJsonObject();double time=number(n,"time",0);
            if(time<=before||time>seconds)continue;
            long at;
            if(Double.isFinite(fixedMsPerSecond))at=start+Math.round(time*fixedMsPerSecond);
            else {
                double from=fresh?0:previous.seconds;long fromMs=fresh?start:previous.now;
                at=time==0?start:fromMs+Math.round((now-fromMs)*(time-from)/Math.max(.000001,seconds-from));
            }
            result.add(new Event(n,at));
        }
        cursors.put(track,new Cursor(clip,start,seconds,now));return result;
    }
    boolean has(String track){return cursors.containsKey(track);}
    void remove(String track){cursors.remove(track);}
    void clear(){cursors.clear();}
}
