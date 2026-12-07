package com.example.taczmeshloader.scorpion.client;

import com.example.taczmeshloader.nzmfx.NzmScorpionFx;
import com.example.taczmeshloader.scorpion.ScorpionState;
import net.minecraft.client.Minecraft;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import com.example.taczmeshloader.scorpion.NativeControlIdentity;
import com.example.taczmeshloader.scorpion.NativeProjectileOrigins;

/** Actual visible muzzle positions, independently cached for the two authoritative hands. */
public final class ScorpionTracerAnchors {
    private static final Vector3f[] POSITIONS = {new Vector3f(), new Vector3f()};
    private static final boolean[] VALID = new boolean[2];
    private static NativeControlIdentity identity;
    private static ScorpionState.Mode mode;
    private static long capturedAt;
    private static float pitch, yaw;
    public static void capture(NzmScorpionFx.AnchorProvider anchors, long now) {
        var current=ScorpionClientView.current();
        if(current==null){VALID[0]=VALID[1]=false;return;}
        identity=current.identity();mode=current.mode();capturedAt=now;
        var camera=Minecraft.getInstance().gameRenderer.getMainCamera();pitch=camera.getXRot();yaw=camera.getYRot();
        double worldFov=com.tacz.guns.client.event.CameraSetupEvent.WORLD_FOV_DYNAMICS.get();
        if(!(worldFov>0&&worldFov<180)){VALID[0]=VALID[1]=false;return;}
        float factor=(float)(Math.tan(Math.toRadians(45)*.5)/Math.tan(Math.toRadians(worldFov)*.5));
        for(var side:ScorpionState.Side.values()) {
            int i=side.ordinal();Matrix4f frame=new Matrix4f();
            VALID[i]=anchors.muzzleToView(side,frame);
            if(VALID[i]) {frame.getTranslation(POSITIONS[i]);POSITIONS[i].z*=factor;}
        }
    }
    public static boolean initialize(com.tacz.guns.entity.EntityKineticBullet bullet, long now) {
        var origin=NativeProjectileOrigins.get(bullet);
        int side=origin==null?-1:origin.side().ordinal();
        var current=ScorpionClientView.current();
        if(side<0||side>1||!VALID[side]||current==null||!origin.identity().equals(identity)||!current.identity().equals(identity)||origin.mode()!=mode||current.mode()!=mode||now-capturedAt>1000L||now<capturedAt)return false;
        bullet.setFirstPersonRenderOffset(new Vector3f(POSITIONS[side]));
        bullet.setCameraXRot(pitch);bullet.setCameraYRot(yaw);
        if(!System.getProperty("tml.scorpion.probeDir", "").isBlank()) {
            var row=new com.google.gson.JsonObject();row.addProperty("event","tracer");row.addProperty("at",now);
            row.addProperty("entity",bullet.getId());row.addProperty("side",side);row.addProperty("x",POSITIONS[side].x);
            row.addProperty("y",POSITIONS[side].y);row.addProperty("z",POSITIONS[side].z);row.addProperty("age",now-capturedAt);
            com.example.taczmeshloader.nzmrender.material.NativeFxDiagnostics.write(row);
        }
        return true;
    }
    private ScorpionTracerAnchors() {}
}
