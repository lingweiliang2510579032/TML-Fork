package com.example.taczmeshloader.nzmfx;

import com.example.taczmeshloader.scorpion.NativeProjectileOrigin;
import com.example.taczmeshloader.scorpion.ScorpionState;
import com.example.taczmeshloader.scorpion.client.ScorpionClientView;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.entity.player.Player;
import org.joml.Matrix4f;
import java.util.*;

/** Tracking state is isolated from the local hand and from every other owner. Client thread only. */
final class ScorpionRemoteFx {
    private static final Map<UUID,Context> contexts=new HashMap<>();
    private static ClientLevel world;
    private static final class Context {
        final Player owner;
        final ScorpionFxSerials serials=new ScorpionFxSerials();
        final ScorpionNativeBackend backend;
        ScorpionClientView.View view;
        NzmScorpionFx.Shot left,right;
        long overwritten,missingAnchors;
        Context(Player owner){this.owner=owner;backend=new ScorpionNativeBackend(owner);}
        void clear(){backend.clear();serials.reset();view=null;left=right=null;}
        void update(ScorpionClientView.View next,long now){
            if(view!=null&&(!view.instanceId().equals(next.instanceId())||!view.equipToken().equals(next.equipToken())
                ||view.slot()!=next.slot()||next.leftFireSerial()<view.leftFireSerial()||next.rightFireSerial()<view.rightFireSerial()))clear();
            if(view!=null&&!Objects.equals(view.skinId(),next.skinId())){backend.clear();left=right=null;}
            int changed=serials.observe(next.instanceId(),next.equipToken(),next.slot(),next.leftFireSerial(),next.rightFireSerial());
            view=next;backend.update(next,now);
            if((changed&ScorpionFxSerials.LEFT)!=0){if(left!=null)overwritten++;left=new NzmScorpionFx.Shot(ScorpionState.Side.LEFT,next.leftFireSerial(),next.leftFireStartedAtMs(),next.mode(),next.skinId());backend.confirmedShot(left,next,now);}
            if((changed&ScorpionFxSerials.RIGHT)!=0){if(right!=null)overwritten++;right=new NzmScorpionFx.Shot(ScorpionState.Side.RIGHT,next.rightFireSerial(),next.rightFireStartedAtMs(),next.mode(),next.skinId());backend.confirmedShot(right,next,now);}
        }
    }
    private static void refresh(){var next=Minecraft.getInstance().level;if(next!=world){clear();world=next;}}
    static void update(Player owner,ScorpionClientView.View view,long now){
        refresh();var mc=Minecraft.getInstance();if(owner==null||owner==mc.player)return;
        if(view==null||ScorpionClientView.forEntity(owner,owner.getMainHandItem())!=view){remove(owner.getUUID());return;}
        Context c=contexts.get(owner.getUUID());
        if(c==null||c.owner!=owner){remove(owner.getUUID());c=new Context(owner);contexts.put(owner.getUUID(),c);}
        c.update(view,now);
    }
    static void tick(long now){
        refresh();var mc=Minecraft.getInstance();if(world==null||mc.player==null){clear();return;}
        for(Player player:world.players())if(player!=mc.player)update(player,ScorpionClientView.forEntity(player,player.getMainHandItem()),now);
        contexts.values().removeIf(c->{if(c.owner.level()==world&&world.getEntity(c.owner.getId())==c.owner&&ScorpionClientView.forEntity(c.owner,c.owner.getMainHandItem())!=null)return false;c.clear();return true;});
    }
    private static Context current(Player owner,long now){
        if(owner==null)return null;update(owner,ScorpionClientView.forEntity(owner,owner.getMainHandItem()),now);return contexts.get(owner.getUUID());
    }
    static void animation(Player owner,ScorpionState.Side side,String clip,float seconds,long start,long now){
        Context c=current(owner,now);if(c!=null&&clip!=null&&Float.isFinite(seconds))c.backend.animation(side,clip,seconds,start,now);
    }
    static void actorEvent(Player owner,String tag,long start,long now){
        Context c=current(owner,now);if(c!=null)c.backend.actorEvent(tag,start,now);
    }
    static void render(Player owner,PoseStack pose,MultiBufferSource buffers,NzmScorpionFx.AnchorProvider anchors,long now){
        Context c=current(owner,now);if(c==null)return;
        Matrix4f scratch=new Matrix4f();
        if(c.left!=null){if(anchors.muzzleToView(ScorpionState.Side.LEFT,scratch)){c.backend.emitShot(c.left,anchors,now);c.left=null;}else c.missingAnchors++;}
        if(c.right!=null){if(anchors.muzzleToView(ScorpionState.Side.RIGHT,scratch)){c.backend.emitShot(c.right,anchors,now);c.right=null;}else c.missingAnchors++;}
        c.backend.render(pose,buffers,anchors,now);
    }
    static int count(){return contexts.size();}
    static Optional<float[]> resolveTracerColor(NativeProjectileOrigin origin) {
        if (origin == null) return Optional.empty();
        for (Context c : contexts.values()) {
            if (c.view != null && Objects.equals(c.view.instanceId(), origin.identity().instance())
                    && Objects.equals(c.view.equipToken(), origin.identity().token())) {
                ExGunFxProfile profile = ExGunFxProfile.get();
                String varName = profile.dualTracerStateVariable();
                int stateVal = varName.isEmpty() ? 0 : c.backend.sourceVariableValue(varName, 0);
                return profile.resolveDualTracerColor(c.view.skinId(), stateVal, origin.side());
            }
        }
        return Optional.empty();
    }
    static NzmScorpionFx.NativeStatus status(UUID owner){Context c=contexts.get(owner);return c==null?null:c.backend.status();}
    static NzmScorpionFx.Status serialStatus(UUID owner){Context c=contexts.get(owner);return c==null?null:new NzmScorpionFx.Status(true,c.serials.coalescedShots(),c.overwritten,0,c.missingAnchors);}
    private static void remove(UUID owner){Context c=contexts.remove(owner);if(c!=null)c.clear();}
    static void clear(){contexts.values().forEach(Context::clear);contexts.clear();}
}
