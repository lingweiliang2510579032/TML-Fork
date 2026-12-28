package com.example.taczmeshloader.nzmrender;

import com.example.taczmeshloader.nzmrender.NativeSkeletalMesh.BonePose;
import com.example.taczmeshloader.nzmrender.material.NativeShadowGpuData;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Map;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Isolated explicit FK and sparse surface-socket candidate. Reflection occurs only at construction.
 * World/skin/normal matrices are privately owned; original mesh state is never written.
 * This helper has no pending pose and does not change any original mesh method.
 * Single-threaded, non-reentrant scope; pose failures propagate and caller must unwind.
 * Static source preservation is not a Java/JOML raw-bit equivalence proof.
 */
public final class NativeShadowPose {
    private final NativeSkeletalMesh source;
    private final Map<?,?> boneIndices;
    private final String[] names;
    private final int[] parents;
    private final Vector3f[] bindPositions;
    private final Quaternionf[] bindRotations;
    private final Vector3f[] bindScales;
    private final Matrix4f[] world, inverseBind, skin;
    private final Matrix3f[] normalSkin;
    private final Map<String, int[]> surfaceSockets;
    private final Map<Integer, Integer> surfaceVertexSlots;
    // Compact rows: only vertices referenced by the constructor's real sockets.
    private final float[][] positions, weights, initialPosed, posed;
    private final int[][] weightBones;
    private final boolean[] surfaceVertexValid;
    // Last fully completed FK, NOT the partially updated live FK after a failure.
    private final Matrix4f[] surfaceSkin;
    private boolean surfaceSkinCommitted;

    public NativeShadowPose(NativeSkeletalMesh mesh) {
        source=mesh;
        boneIndices=read(mesh,"boneIndices",Map.class);
        names=read(mesh,"names",String[].class);
        parents=read(mesh,"parents",int[].class);
        bindPositions=read(mesh,"bindPositions",Vector3f[].class);
        bindRotations=read(mesh,"bindRotations",Quaternionf[].class);
        bindScales=read(mesh,"bindScales",Vector3f[].class);
        world=copy(read(mesh,"world",Matrix4f[].class));
        inverseBind=read(mesh,"inverseBind",Matrix4f[].class);
        skin=copy(read(mesh,"skin",Matrix4f[].class));
        normalSkin=copy(read(mesh,"normalSkin",Matrix3f[].class));
        Map<?,?> sourceSockets=read(mesh,"surfaceSockets",Map.class);
        Map<String,int[]> sockets=new java.util.LinkedHashMap<>();
        Map<Integer,Integer> slots=new java.util.LinkedHashMap<>();
        for(var entry:sourceSockets.entrySet()) {
            String name=(String)entry.getKey();
            int[] rim=((int[])entry.getValue()).clone();
            sockets.put(name,rim);
            for(int vertex:rim) {
                if(!slots.containsKey(vertex))slots.put(vertex,slots.size());
            }
        }
        surfaceSockets=java.util.Collections.unmodifiableMap(sockets);
        surfaceVertexSlots=java.util.Collections.unmodifiableMap(slots);
        int count=slots.size();
        positions=new float[count][];
        weights=new float[count][];weightBones=new int[count][];
        initialPosed=new float[count][];
        posed=new float[count][3];
        surfaceVertexValid=new boolean[count];
        if(count!=0) {
            float[][] sourcePositions=read(mesh,"positions",float[][].class);
            float[][] sourceWeights=read(mesh,"weights",float[][].class);
            int[][] sourceWeightBones=read(mesh,"weightBones",int[][].class);
            float[][] sourcePosed=read(mesh,"posed",float[][].class);
            for(var entry:slots.entrySet()) {
                int vertex=entry.getKey(),i=entry.getValue();
                positions[i]=sourcePositions[vertex].clone();
                weights[i]=sourceWeights[vertex].clone();
                weightBones[i]=sourceWeightBones[vertex].clone();
                initialPosed[i]=sourcePosed[vertex].clone();
            }
        }
        surfaceSkin=count==0?new Matrix4f[0]:copy(skin);
        int n=names.length;
        if(parents.length!=n || bindPositions.length!=n || bindRotations.length!=n
                || bindScales.length!=n || world.length!=n || inverseBind.length!=n
                || skin.length!=n || normalSkin.length!=n)
            throw new IllegalStateException("SHADOW_POSE_FIELD_LENGTH");
    }

    private static Matrix4f[] copy(Matrix4f[] matrices) {
        Matrix4f[] result=new Matrix4f[matrices.length];
        for(int i=0;i<matrices.length;i++)result[i]=new Matrix4f(matrices[i]);
        return result;
    }

    private static Matrix3f[] copy(Matrix3f[] matrices) {
        Matrix3f[] result=new Matrix3f[matrices.length];
        for(int i=0;i<matrices.length;i++)result[i]=new Matrix3f(matrices[i]);
        return result;
    }

    public boolean hasBone(String name) { return boneIndices.containsKey(name); }

    public Matrix4f boneWorld(String name) {
        Integer id = (Integer) boneIndices.get(name);
        Matrix4f result = id == null ? new Matrix4f() : new Matrix4f(world[id]);
        int[] rim = surfaceSockets.get(name);
        if (rim != null) {
            double x = 0, y = 0, z = 0;
            for (int vertex : rim) {
                x += surfaceVertex(vertex)[0]; y += surfaceVertex(vertex)[1]; z += surfaceVertex(vertex)[2];
            }
            result.setTranslation((float) (x / rim.length), (float) (y / rim.length), (float) (z / rim.length));
        }
        return result;
    }

    public java.nio.ByteBuffer paletteSnapshot(NativeSkeletalMesh expected, NativeShadowGpuData data) {
        if(expected!=source)throw new IllegalArgumentException("SHADOW_POSE_MESH_IDENTITY");
        return data.snapshotPalette(skin);
    }

    /** Each source vertex is evaluated at most once per pose/read epoch.
     * Before the first complete helper pose, preserve the source's actual posed rim.
     * After partial FK failure, use the prior committed FK, exactly the old posed epoch.
     */
    private float[] surfaceVertex(int vertex) {
        int i=surfaceVertexSlots.get(vertex);
        if(surfaceVertexValid[i])return posed[i];
        if(!surfaceSkinCommitted) {
            System.arraycopy(initialPosed[i],0,posed[i],0,3);
            surfaceVertexValid[i]=true;
            return posed[i];
        }
        Matrix4f[] skin=surfaceSkin;
        Vector3f transformed = new Vector3f();
        float[] p = positions[i], out = posed[i];
        out[0] = out[1] = out[2] = 0;
        for (int j = 0; j < weights[i].length; j++) {
            skin[weightBones[i][j]].transformPosition(p[0], p[1], p[2], transformed);
            float weight = weights[i][j];
            out[0] += transformed.x * weight; out[1] += transformed.y * weight; out[2] += transformed.z * weight;
        }
    
        surfaceVertexValid[i]=true;
        return posed[i];
    }

    private void commitSurfacePose() {
        if(surfaceSkin.length==0)return;
        for(int i=0;i<skin.length;i++) {
            surfaceSkin[i].set(skin[i]);
        }
        surfaceSkinCommitted=true;
    }

    private static <T> T read(NativeSkeletalMesh mesh, String name, Class<T> type) {
        try {
            Field field=NativeSkeletalMesh.class.getDeclaredField(name);
            if(field.getType()!=type || !Modifier.isPrivate(field.getModifiers())
                    || !Modifier.isFinal(field.getModifiers()) || !field.trySetAccessible())
                throw new IllegalStateException("SHADOW_POSE_FIELD_CONTRACT:"+name);
            return java.util.Objects.requireNonNull(type.cast(field.get(mesh)),name);
        } catch(ReflectiveOperationException failure) {
            throw new IllegalStateException("SHADOW_POSE_FIELD_ACCESS:"+name,failure);
        }
    }

    /** No full vertex skin is needed for the helper's bone/socket API.
     * This does NOT establish GPU readiness or authorize skipping CPU draw fallback.
     */
    public boolean shadowBonesOnlySupported() { return true; }

    public void poseShadowBones(Map<String, BonePose> tracks) {
        java.util.Arrays.fill(surfaceVertexValid,false);
        Quaternionf normalized = new Quaternionf();
        for (int i = 0; i < names.length; i++) {
            BonePose track = tracks.get(names[i]);
            Vector3f position = track == null ? bindPositions[i] : track.position();
            Quaternionf rotation = track == null ? bindRotations[i] : normalized.set(track.rotation()).normalize();
            Vector3f scale = track == null ? new Vector3f(bindScales[i]) : track.scale();
            world[i].translationRotateScale(position, rotation, scale);
            if (parents[i] >= 0) {
                world[i].set(world[parents[i]]).mul(new Matrix4f().translationRotateScale(position, rotation, scale));
            }
            skin[i].set(world[i]).mul(inverseBind[i]);
            normalSkin[i].set(skin[i]).invert().transpose();
        }
        commitSurfacePose();
    }

    public void poseShadowBonesBlended(Map<String, BonePose> from, Map<String, BonePose> to, float alpha) {
        java.util.Arrays.fill(surfaceVertexValid,false);
        if (!Float.isFinite(alpha)) throw new IllegalArgumentException("Non-finite NZM pose blend");
        if (alpha <= 0) { poseShadowBones(from); return; }
        if (alpha >= 1) { poseShadowBones(to); return; }
        Map<String, BonePose> blended = new java.util.HashMap<>();
        for (int i = 0; i < names.length; i++) {
            BonePose a = from.get(names[i]), b = to.get(names[i]);
            Vector3f position = new Vector3f(a == null ? bindPositions[i] : a.position())
                    .lerp(b == null ? bindPositions[i] : b.position(), alpha);
            Quaternionf rotation = new Quaternionf(a == null ? bindRotations[i] : a.rotation()).normalize()
                    .slerp(new Quaternionf(b == null ? bindRotations[i] : b.rotation()).normalize(), alpha).normalize();
            Vector3f scale = (a == null ? new Vector3f(bindScales[i]) : new Vector3f(a.scale()))
                    .lerp(b == null ? new Vector3f(bindScales[i]) : b.scale(), alpha);
            blended.put(names[i], new BonePose(position, rotation, scale));
        }
        poseShadowBones(blended);
    }
}
