package com.example.taczmeshloader.nzmfx;

import com.google.gson.*;
import java.util.*;
import static com.example.taczmeshloader.nzmfx.ScorpionAudioGraph.*;

/** Bounded, owner-local clock for this gun's constant/uniform rates and burst lists. No render-device state. */
final class ScorpionEmitterClock {
    record Birth(long at,float emitterSeconds,long seed) {}
    private final JsonObject required,spawn;
    private final long start,seed;
    private final double duration,delay;
    private final int loops;
    private final boolean firstDelayOnly;
    private double cursor,fraction;
    private long sequence;
    private boolean initial=true,cancelled;
    private long dropped,unsupported;
    ScorpionEmitterClock(JsonObject modules,long start,long seed,boolean stateOwned) {
        this.required=object(modules,"ParticleModuleRequired");this.spawn=object(modules,"ParticleModuleSpawn");
        this.start=start;this.seed=seed;cursor=start;
        // Omitted duration is the port's explicit one-second fallback; omitted loops repeat only under a live state lease.
        duration=Math.max(.001,number(required,"EmitterDuration",1))*1000;
        delay=Math.max(0,number(required,"EmitterDelay",0))*1000;
        int requested=(int)number(required,"EmitterLoops",stateOwned?0:1);
        loops=requested==0&&!stateOwned?1:Math.max(0,requested);
        if(requested==0&&!stateOwned)unsupported++;
        firstDelayOnly=required.has("bDelayFirstLoopOnly")&&required.get("bDelayFirstLoopOnly").getAsBoolean();
        for(String k:List.of("bEmitterDurationUseRange","bEmitterDelayUseRange","bDurationRecalcEachLoop"))
            if(required.has(k)&&required.get(k).getAsBoolean()){unsupported++;cancelled=true;}
        if(number(object(object(spawn,"Rate"),"Table"),"EntryCount",1)>1 ||
           number(object(object(spawn,"RateScale"),"Table"),"EntryCount",1)>1){unsupported++;cancelled=true;}
    }
    List<Birth> advance(long now) {
        List<Birth> births=new ArrayList<>();if(cancelled||now<cursor)return births;
        // A hidden view must not replay an unbounded history at its current attachment pose.
        if(now-cursor>15000){cursor=now-15000;fraction=0;initial=false;dropped++;}
        double period=duration+(firstDelayOnly?0:delay);
        long first=Math.max(0,(long)Math.floor((cursor-start-(firstDelayOnly?delay:0))/period));
        for(long loop=first;loops==0||loop<loops;loop++) {
            double begin=start+(firstDelayOnly?delay:0)+loop*period+(firstDelayOnly?0:delay),end=begin+duration;
            if(begin>now)break;
            Random random=new Random(seed^loop*0x9e3779b97f4a7c15L);
            double rate=Math.max(0,ScorpionDistribution.scalar(object(spawn,"Rate"),0,random.nextFloat(),0))
                *Math.max(0,ScorpionDistribution.scalar(object(spawn,"RateScale"),0,random.nextFloat(),1));
            List<Birth> part=new ArrayList<>();
            int index=0;
            for(JsonElement el:array(spawn,"BurstList")) {
                JsonObject b=el.getAsJsonObject();double at=begin+number(b,"Time",0)*1000;
                Random br=new Random(seed^loop*3571^(++index*7919L));
                if(at>end||at>now||at<cursor||(!initial&&at==cursor))continue;
                int count=(int)number(b,"Count",0),low=(int)number(b,"CountLow",-1);
                if(low>=0&&low<count)count=low+br.nextInt(count-low+1);
                count=(int)(count*Math.max(0,ScorpionDistribution.scalar(object(spawn,"BurstScale"),(float)((at-begin)/1000),br.nextFloat(),1)));
                for(int i=0;i<Math.min(4096,count);i++)part.add(new Birth(Math.round(at),(float)((at-begin)/1000),br.nextLong()));
                dropped+=Math.max(0,count-4096);
            }
            double from=Math.max(cursor,begin),to=Math.min(now,end);
            if(to>from&&rate>0) {
                double amount=fraction+(to-from)*rate/1000;
                long count=(long)Math.floor(amount+1e-9);
                for(long n=0;n<Math.min(4096,count);n++) {
                    double at=from+(n+1-fraction)*1000/rate;
                    part.add(new Birth(Math.round(at),(float)((at-begin)/1000),seed^(++sequence*0x632be59bd9b4e019L)));
                }
                fraction=Math.max(0,amount-count);dropped+=Math.max(0,count-4096);
            }
            part.sort(Comparator.comparingLong(Birth::at));births.addAll(part);
            if(end>now)break;
        }
        cursor=now;initial=false;return births;
    }
    void cancel(){cancelled=true;}
    boolean finished(long now){return cancelled||loops>0&&now>=start+delay+(loops-1)*(duration+(firstDelayOnly?0:delay))+duration;}
    long dropped(){return dropped;}long unsupported(){return unsupported;}
}
