package com.example.taczmeshloader.nzmfx;

import com.google.gson.*;
import com.example.taczmeshloader.scorpion.ScorpionClock;
import com.example.taczmeshloader.scorpion.ScorpionState;
import com.example.taczmeshloader.scorpion.client.ScorpionClientView;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;
import java.util.*;
import static com.example.taczmeshloader.nzmfx.ScorpionAudioGraph.*;

/** Installed by default, exclusively for this Scorpion. No global particle/sound state is changed. */
final class ScorpionNativeBackend implements NzmScorpionFx.SourceBackend {
    private record Event(String tag,ScorpionState.Side side,String skin,ScorpionState.Mode mode,long at,long id) {}
    private record Explicit(ScorpionState.Side side,String socket,String pkg,JsonObject transform,long at,long id,String scope) {}
    private final ScorpionNativeAudio audio;
    private final ScorpionNativeParticles particles;
    ScorpionNativeBackend(){audio=new ScorpionNativeAudio();particles=new ScorpionNativeParticles();}
    ScorpionNativeBackend(net.minecraft.world.entity.player.Player owner){audio=new ScorpionNativeAudio(owner);particles=new ScorpionNativeParticles(true);}
    private final ScorpionSourceTimeline timeline=new ScorpionSourceTimeline();
    private final ScorpionActorEvents actors=new ScorpionActorEvents();
    private final ScorpionDryFireEvents dryPresses=new ScorpionDryFireEvents();
    private final ScorpionWalkEasterClock walking=new ScorpionWalkEasterClock();
    private static String walkEvent(){return ExGunFxProfile.get().walkEvent();}
    private final List<Event> events=new ArrayList<>();
    private final List<Explicit> explicit=new ArrayList<>();
    private ScorpionClientView.View view;
    private boolean inspecting;
    private boolean walkAudioStarted;
    private long lastModeRevision=-1L;
    private String lastArmsClip="";
    private boolean isWeaponSkillActive() {
        return view!=null
                &&view.mode()==ScorpionState.Mode.SHOTGUN
                &&view.reloadKind()==ScorpionState.Target.NONE
                &&!inspecting;
    }
    @Override public void update(ScorpionClientView.View view,long now) {
        long rev=view.snapshot().modeChangedRevision();
        if(this.view!=null&&(this.view.mode()!=view.mode()||(lastModeRevision>=0&&lastModeRevision!=rev))) {
            cancelWalking();
            events.removeIf(e->e.side!=null||e.mode!=view.mode());
            explicit.removeIf(e->e.scope!=null&&e.scope.startsWith("switch_seq"));
            particles.stopModeSwitchEffects();
        }
        lastModeRevision=rev;
        this.view=view;audio.update(view,now);particles.data(audio.data());particles.equipment(view.skinId(),now);
        particles.syncTargetState(view!=null,isWeaponSkillActive());
    }
    @Override public void confirmedShot(NzmScorpionFx.Shot shot,ScorpionClientView.View view,long now) {
        cancelWalking();
        audio.shot(shot,view,now);
    }
    @Override public void emitShot(NzmScorpionFx.Shot shot,NzmScorpionFx.AnchorProvider anchors,long now) {
        particles.shot(shot,anchors,now);
    }
    @Override public void actorEvent(String tag,long start,long now){
        if(view==null||!actors.observe(tag,start,now))return;
        audio.actorEvent(tag,view.skinId(),start,now);
        events.add(new Event(tag,null,view.skinId(),view.mode(),start,start));
    }
    @Override public void dryFire(ScorpionClientView.View view,ScorpionState.Side side,long start,long now){
        boolean sideBlocked=view.binding().control().singleSideAutoReload()
                ?com.example.taczmeshloader.nzmrender.NativeSidePose.blocked(view.reloadKind(),side)
                :view.snapshot().reloading();
        if(dryPresses.press(side,view.snapshot().ammo(side),sideBlocked,start,now))
            audio.dryFire(view,side,start,now);
    }
    @Override public void walking(boolean eligible,long now) {
        walking(eligible,!eligible,now);
    }
    @Override public void walking(boolean eligible,boolean hardStop,long now) {
        int change=walking.sample(eligible&&view!=null&&ScorpionNativeAudio.walkEasterSkin(view.skinId()),now);
        if(change==ScorpionWalkEasterClock.STOP) {
            stopWalkingEffects(hardStop);
        } else if(change==ScorpionWalkEasterClock.NONE&&hardStop&&walkAudioStarted) {
            stopWalkingEffects(true);
        }
        if(change==ScorpionWalkEasterClock.START) {
            stopWalkingEffects(true);
            String walkEvent=walkEvent();
            if(!walkEvent.isEmpty()) {
                audio.actorEvent(walkEvent,view.skinId(),now,now);
                events.add(new Event(walkEvent,null,view.skinId(),view.mode(),now,now));
                walkAudioStarted=true;
            }
        }
    }
    @Override public void cancelWalking(){
        int change=walking.cancel();
        if(change==ScorpionWalkEasterClock.STOP||walkAudioStarted)stopWalkingEffects(true);
    }
    @Override public void inspecting(boolean active){
        if(this.inspecting!=active){
            this.inspecting=active;
            particles.syncTargetState(view!=null,isWeaponSkillActive());
        }
    }
    @Override public void endInspect(boolean interrupted){
        endInspect(interrupted,ScorpionClock.nowMillis());
    }
    @Override public void endInspect(boolean interrupted,long now){
        inspecting=false;
        explicit.removeIf(e->e.scope!=null&&e.scope.startsWith("inspect_seq"));
        particles.stopScopePrefix("inspect_seq");
        particles.syncTargetState(view!=null,isWeaponSkillActive());
        if(interrupted)audio.cancelInspectAudio();
        if(isWeaponSkillActive()) {
            String skillCycle=ExGunFxProfile.get().skillCycleEvent();
            if(!skillCycle.isEmpty()) {
                long at=now>0L?now:ScorpionClock.nowMillis();
                particles.stopStartedBy(skillCycle);
                events.add(new Event(skillCycle,null,view.skinId(),view.mode(),at,at));
            }
        }
    }
    @Override public void cancelInspect(){
        endInspect(true);
    }
    @Override public void sourceVariable(String tag,int value){particles.sourceVariable(tag,value);}
    @Override public int sourceVariableValue(String tag,int fallback){return particles.sourceVariableValue(tag,fallback);}
    private void stopWalkingEffects(boolean stopAudio){
        String walkEvent=walkEvent();
        if(walkEvent.isEmpty())return;
        events.removeIf(event->walkEvent.equals(event.tag));
        particles.stopStartedBy(walkEvent);
        if(stopAudio){
            audio.stop("actor:"+walkEvent);
            walkAudioStarted=false;
        }
    }
    @Override public void dryFireReleased(ScorpionState.Side side){dryPresses.release(side);}
    @Override public void animation(ScorpionState.Side side,String clip,float seconds,long start,long now) {
        if(view==null)return;
        if(side==null) {
            if(!clip.equals(lastArmsClip)) {
                if(lastArmsClip.contains("Inspection")&&!clip.contains("Inspection")) {
                    explicit.removeIf(e->e.scope!=null&&e.scope.startsWith("inspect_seq"));
                    particles.stopScopePrefix("inspect_seq");
                }
                if(lastArmsClip.contains("Switch")&&!clip.contains("Switch")) {
                    explicit.removeIf(e->e.scope!=null&&e.scope.startsWith("switch_seq"));
                    particles.stopScopePrefix("switch_seq");
                }
            }
            lastArmsClip=clip;
        }
        audio.animation(side,clip,seconds,start,now);
        String track=side==null?"arms":side.name();
        for(ScorpionSourceTimeline.Event event:timeline.advance(object(audio.data(),"animations"),track,clip,seconds,start,now,Double.NaN,true)) {
            JsonObject n=event.source();long at=event.at();String tag=str(n,"event_tag");
            if(n.has("source_variable"))particles.sourceVariable(str(n,"source_variable"),(int)number(n,"value",0));
            if(!tag.isEmpty())events.add(new Event(tag,side,view.skinId(),view.mode(),at,start));
            if(n.has("particle")) {
                JsonObject fx=object(n,"particle"),transform=new JsonObject();
                transform.add("Translation",object(fx,"LocationOffset"));
                if(fx.has("Scale3D"))transform.add("Scale3D",object(fx,"Scale3D"));
                JsonObject rot=object(fx,"RotationOffset");
                double halfDegToRad=Math.PI/360.0;
                double pRad=number(rot,"Pitch",0)*halfDegToRad;
                double yRad=number(rot,"Yaw",0)*halfDegToRad;
                double rRad=number(rot,"Roll",0)*halfDegToRad;
                double sp=Math.sin(pRad),cp=Math.cos(pRad);
                double sy=Math.sin(yRad),cy=Math.cos(yRad);
                double sr=Math.sin(rRad),cr=Math.cos(rRad);
                float qx=(float)(cr*sp*sy-sr*cp*cy);
                float qy=(float)(-cr*sp*cy-sr*cp*sy);
                float qz=(float)(cr*cp*sy-sr*sp*cy);
                float qw=(float)(cr*cp*cy+sr*sp*sy);
                JsonObject rotation=new JsonObject();rotation.addProperty("X",qx);rotation.addProperty("Y",qy);rotation.addProperty("Z",qz);rotation.addProperty("W",qw);transform.add("Rotation",rotation);
                String pkg=ExGunFxProfile.get().normalizePackagePath(str(object(fx,"PSTemplate"),"ObjectPath").split("\\.")[0]);
                String socket=str(fx,"SocketName");
                String hint=str(fx,"side_hint");
                String customScope=str(fx,"scope");
                if(customScope.isEmpty()) {
                    if(clip.contains("Switch"))customScope="switch_seq";
                    else if(clip.contains("Inspection"))customScope="inspect_seq";
                }
                ScorpionState.Side selected=side;
                if("LEFT".equals(hint)||socket.equals("b_LeftWeapon"))selected=ScorpionState.Side.LEFT;
                else if("RIGHT".equals(hint)||socket.equals("b_RightWeapon"))selected=ScorpionState.Side.RIGHT;
                else if("ARMS".equals(hint)||"CHAR".equals(hint)||socket.equals("b_Root")||socket.startsWith("char:"))selected=null;
                if(selected!=null||socket.equals("b_Root")||socket.startsWith("char:"))
                    explicit.add(new Explicit(selected,socket,pkg,transform,at,start,customScope));
            }
        }
    }
    @Override public void render(PoseStack pose,MultiBufferSource buffers,NzmScorpionFx.AnchorProvider anchors,long now) {
        for(Event e:events)particles.event(e.tag,e.side,e.skin,e.mode,e.at,e.id,anchors,now);events.clear();
        for(Explicit e:explicit)particles.spawn(e.side,e.socket,e.pkg,e.transform,e.at,e.id,e.scope,anchors,now);explicit.clear();
        particles.syncTargetState(view!=null,isWeaponSkillActive());
        particles.render(pose,buffers,anchors,now);
    }
    @Override public void clear(){walking.cancel();audio.clear();particles.clear();timeline.clear();actors.clear();dryPresses.clear();events.clear();explicit.clear();view=null;inspecting=false;walkAudioStarted=false;lastModeRevision=-1L;lastArmsClip="";}
    @Override public void reloadResources(){clear();audio.reloadResources();}
    NzmScorpionFx.NativeStatus status(){return new NzmScorpionFx.NativeStatus(audio.played(),audio.expired(),audio.late(),audio.missing(),audio.unsupported(),particles.drawn(),particles.missingMaterials(),particles.missingMeshes(),particles.unsupported());}
}
