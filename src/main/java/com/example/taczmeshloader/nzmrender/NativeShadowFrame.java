package com.example.taczmeshloader.nzmrender;

import com.example.taczmeshloader.nzmrender.NativeSkeletalMesh.BonePose;
import java.util.HashMap;
import java.util.Map;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Per-model, bounded shadow armatures. The original meshes are written only on explicit CPU fallback. */
public final class NativeShadowFrame implements AutoCloseable {
    private static final boolean ENABLED=Boolean.parseBoolean(System.getProperty("tml.shadowOwnedBones", "true"))
            && Boolean.parseBoolean(System.getProperty("tml.shadowGpuRoute", "true"));
    private static final int CAPACITY=32;
    private final Rig[] entries=new Rig[CAPACITY], current=new Rig[3];
    private static long observedBegins,observedPoses,observedFallbacks,beginStart,poseStart,fallbackStart;
    private int count;
    private boolean active;

    public NativeShadowFrame begin(NativeModeGeometry geometry, boolean eligible) {
        if(!ENABLED || !eligible || active || org.joml.Options.USE_MATH_FMA)return null;
        NativeSkeletalMesh arms=geometry.part("arms").mesh();
        NativeSkeletalMesh left=geometry.part("left_weapon").mesh();
        NativeSkeletalMesh right=geometry.part("right_weapon").mesh();
        // 原先硬编码 materialCount==2，导致典藏(collection, 3 槽)在光影阴影 pass 里每帧整模 CPU 蒙皮
        // （实测占渲染线程约 90%，阴影 pass CPU 5~7ms）。槽数是否被 GPU 路由接受由
        // NativeShadowGpuRoute 按 ex_fx_profile 的 appearances 精确校验，不接受时走 ensureCpuPose 回退。
        if(arms==left || arms==right || left==right || left.materialCount()<2 || left.materialCount()>3
                || left.materialCount()!=right.materialCount())return null;
        Rig a=find(arms),l=find(left),r=find(right);
        if(a==null || l==null || r==null || !a.bones.shadowBonesOnlySupported()
                || !l.bones.shadowBonesOnlySupported() || !r.bones.shadowBonesOnlySupported())return null;
        current[0]=a;current[1]=l;current[2]=r;
        for(Rig rig:current){rig.prepared=false;rig.cpuPrepared=false;}
        active=true;observedBegins++;return this;
    }

    private Rig find(NativeSkeletalMesh mesh) {
        for(int i=0;i<count;i++)if(entries[i].mesh==mesh)return entries[i];
        if(count==CAPACITY)return null;
        Rig entry=new Rig(mesh);entries[count++]=entry;return entry;
    }

    public Rig rig(String name) {
        if(!active)throw new IllegalStateException("SHADOW_FRAME_NOT_ACTIVE");
        return current[switch(name){case "arms"->0;case "left_weapon"->1;case "right_weapon"->2;
            default->throw new IllegalArgumentException("SHADOW_FRAME_UNKNOWN_RIG:"+name);}];
    }

    public void pose(String name,Map<String,BonePose> from,Map<String,BonePose> to,float settle) {
        rig(name).pose(from,to,settle);
    }

    @Override public void close() {
        if(!active)throw new IllegalStateException("SHADOW_FRAME_DOUBLE_CLOSE");
        active=false;
        for(int i=0;i<current.length;i++)current[i]=null;
    }

    public void clear() {
        if(active)throw new IllegalStateException("SHADOW_FRAME_CLEAR_ACTIVE");
        for(int i=0;i<count;i++)entries[i]=null;
        count=0;
    }

    public static final class Rig {
        private final NativeSkeletalMesh mesh;
        private final NativeShadowPose bones;
        private final FrozenTracks from=new FrozenTracks(),to=new FrozenTracks();
        private float settle;
        private boolean prepared,cpuPrepared;
        private Rig(NativeSkeletalMesh mesh){this.mesh=mesh;this.bones=new NativeShadowPose(mesh);}
        private void pose(Map<String,BonePose> source,Map<String,BonePose> idle,float weight) {
            if(prepared)throw new IllegalStateException("SHADOW_FRAME_RIG_ALREADY_POSED");
            // Freeze constrained input at this exact rig call, before another clip sample may reuse it.
            from.copy(source,bones);if(weight>0)to.copy(idle,bones);else to.current.clear();settle=weight;
            if(weight>0)bones.poseShadowBonesBlended(from.current,to.current,weight);
            else bones.poseShadowBones(from.current);
            prepared=true;observedPoses++;
        }
        public NativeShadowPose bones() {
            if(!prepared)throw new IllegalStateException("SHADOW_FRAME_RIG_NOT_POSED");
            return bones;
        }
        public void ensureCpuPose(NativeSkeletalMesh expected) {
            if(expected!=mesh)throw new IllegalArgumentException("SHADOW_FRAME_MESH_IDENTITY");
            if(!prepared)throw new IllegalStateException("SHADOW_FRAME_FALLBACK_BEFORE_POSE");
            if(cpuPrepared)return;
            if(settle>0)mesh.poseBlended(from.current,to.current,settle);
            else mesh.pose(from.current);
            cpuPrepared=true;observedFallbacks++;
        }
    }

    private static final class FrozenTracks {
        final Map<String,BonePose> current=new HashMap<>(),pool=new HashMap<>();
        void copy(Map<String,BonePose> source,NativeShadowPose bones) {
            current.clear();
            for(Map.Entry<String,BonePose> entry:source.entrySet()) {
                if(!bones.hasBone(entry.getKey()))continue;
                BonePose input=entry.getValue();
                if(input==null){current.put(entry.getKey(),null);continue;}
                BonePose owned=pool.get(entry.getKey());
                if(owned==null){owned=new BonePose(new Vector3f(),new Quaternionf(),new Vector3f());pool.put(entry.getKey(),owned);}
                owned.position().set(input.position());owned.rotation().set(input.rotation());owned.scale().set(input.scale());
                current.put(entry.getKey(),owned);
            }
        }
    }

    public static void beginObservationWindow() {
        beginStart=observedBegins;poseStart=observedPoses;fallbackStart=observedFallbacks;
    }
    public static com.google.gson.JsonObject finishObservationWindow() {
        com.google.gson.JsonObject result=new com.google.gson.JsonObject();
        result.addProperty("enabled",ENABLED);
        result.addProperty("frames",observedBegins-beginStart);
        result.addProperty("poses",observedPoses-poseStart);
        result.addProperty("cpuFallbacks",observedFallbacks-fallbackStart);
        result.addProperty("lifetimeFrames",observedBegins);
        result.addProperty("lifetimePoses",observedPoses);
        result.addProperty("lifetimeCpuFallbacks",observedFallbacks);
        return result;
    }

}
