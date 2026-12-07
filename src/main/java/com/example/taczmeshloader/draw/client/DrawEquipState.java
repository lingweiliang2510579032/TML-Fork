package com.example.taczmeshloader.draw.client;
/** Main-thread state. Nonces never reset on world transitions. No gun-id keyed first-draw state. */
public final class DrawEquipState {
 public record Selection(long nonce,int slot,int entityId,String stackId,String gunId,String animation,double durationSeconds,String soundMode,boolean accepted){}
 private String expectedStackId="";public String expectedStackId(){return expectedStackId;}public long nonce(){return serial;}public void bindStack(String id){if(!requested||!expectedStackId.isEmpty()||id.isBlank())throw new IllegalStateException("Invalid stack identity bind");expectedStackId=id;}
 private long serial;private Object world,owner;private int slot;private String gun;private Selection selected;private boolean requested,started,permit,inputPermit;private long startMillis;
 public long request(Object w,Object p,int s,String id){clear();world=w;owner=p;slot=s;gun=id;requested=true;return ++serial;}
 public void clear(){expectedStackId="";world=owner=null;gun=null;selected=null;requested=started=permit=inputPermit=false;}
 public boolean current(Object w,Object p,int s,String id){return requested&&world==w&&owner==p&&slot==s&&gun.equals(id);}
 public boolean accept(Selection x,Object w,Object p,int s,String id){if(!current(w,p,s,id)||x.nonce()!=serial||x.slot()!=s||selected!=null)return false;if(!x.accepted()){clear();return false;}if(!x.gunId().equals(id)||!x.stackId().equals(expectedStackId)||x.stackId().isBlank()||x.animation().isBlank()||!Double.isFinite(x.durationSeconds())||x.durationSeconds()<=0||!"animation".equals(x.soundMode())){clear();return false;}selected=x;return true;}
 public boolean ready(String stackId){return selected!=null&&selected.stackId().equals(stackId)&&!started;}
 public boolean enter(String stackId,long now){if(!permit||!ready(stackId))return false;permit=false;started=true;inputPermit=true;startMillis=now;return true;}
 public void grant(){if(selected!=null&&!started)permit=true;}
 public boolean input(){if(!started||!inputPermit)return false;inputPermit=false;return true;}
 public boolean started(){return started;}public boolean pending(){return requested&&!started;}public Selection selection(){return selected;}
 public long remaining(long now){return !requested?0:!started?1:Math.max(0,(long)(selected.durationSeconds()*1000)-(now-startMillis)-5);}
}
