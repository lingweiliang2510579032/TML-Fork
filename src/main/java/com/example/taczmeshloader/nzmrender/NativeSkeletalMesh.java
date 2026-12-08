package com.example.taczmeshloader.nzmrender;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.example.taczmeshloader.nzmrender.material.NativeShadowGpuData;
import com.example.taczmeshloader.nzmrender.material.DrawState;
import com.example.taczmeshloader.nzmrender.material.NativeMaterial;
import com.example.taczmeshloader.nzmrender.material.NativeMaterials;
import com.example.taczmeshloader.nzmrender.material.SourceBounds;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import org.joml.Matrix4f;
import org.joml.Matrix3f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/** Local skeleton FK and full-weight skinning for the lossless NZM intermediate. */
@OnlyIn(Dist.CLIENT)
public final class NativeSkeletalMesh {
    public record BonePose(Vector3f position, Quaternionf rotation, Vector3f scale) {
        public BonePose(Vector3f position, Quaternionf rotation) {
            this(position, rotation, new Vector3f(1));
        }
    }
    public record Surface(ResourceLocation albedo, ResourceLocation emission, boolean translucent, float alpha) {}

    private final String[] names;
    private final int[] parents;
    private final Vector3f[] bindPositions;
    private final Quaternionf[] bindRotations;
    private final Vector3f[] bindScales;
    private final Matrix4f[] world;
    private final Matrix4f[] inverseBind;
    private final Matrix4f[] skin;
    private final Matrix3f[] normalSkin;
    private final float[][] positions;
    private final float[][] normals;
    private final float[][] uv;
    private final SourceBounds sourceBounds;
    private final NativeMaterial.SourceBatch sourceBatch;
    private final int[] materialVertexOrder;
    private final float[][] posed;
    private final float[][] posedNormals;/*122:FPP_DEFERRED:State:BEGIN*/
    private Matrix4f[] pendingSkin;
    private Matrix3f[] pendingNormalSkin;
    private boolean skinningDeferred;
/*122:FPP_DEFERRED:State:END*/
    private final int[][] weightBones;
    private final float[][] weights;
    private final long gpuInfluenceCount;
    private final int[][] trianglesByMaterial;
    private final int[][] gpuTrianglesByMaterial;
    private final float[][] gpuSourceRest;
    private final int[][] gpuSourceColors;
    private final java.util.Map<Integer,com.example.taczmeshloader.nzmrender.material.NativeGpuMesh> gpuMeshes=new HashMap<>();
    private final java.util.Map<Integer,com.example.taczmeshloader.nzmrender.material.NativeGpuMesh> fppFilteredMeshes=new HashMap<>();

    private final Map<String, Integer> boneIndices = new HashMap<>();
    private final Map<String, int[]> surfaceSockets = new HashMap<>();
    private List<String> cachedBoneNames;

    // Preallocated scratch buffers/vectors for Zero-GC pose evaluation & GPU palette snapshots
    private final Quaternionf poseNormScratchA = new Quaternionf();
    private final Quaternionf poseNormScratchB = new Quaternionf();
    private final Vector3f posePosScratch = new Vector3f();
    private final Vector3f poseScaleScratch = new Vector3f();
    private final Matrix4f poseChildScratch = new Matrix4f();
    private final Vector3f vertexSkinScratch = new Vector3f();
    private final float[] boneWorldOutScratch = new float[3];
    private ByteBuffer gpuPaletteRaw;
    private FloatBuffer gpuPaletteFloat;
    private FloatBuffer gpuPaletteReadOnly;
    private final float[] snapshotMatrixScratch = new float[16];
    private final float[] snapshotNormalScratch = new float[9];
    private boolean[] slotDoneScratch;
    private int warmCursor;

    public static NativeSkeletalMesh read(InputStream compressed) throws IOException {
        try (var buffered = new BufferedInputStream(compressed, 65536);
             var reader = new InputStreamReader(new GZIPInputStream(buffered), StandardCharsets.UTF_8)) {
            return new NativeSkeletalMesh(JsonParser.parseReader(reader).getAsJsonObject());
        } catch (RuntimeException ex) {
            throw new IOException("Invalid NZM skeletal mesh", ex);
        }
    }

    private NativeSkeletalMesh(JsonObject data) {
        if (!"yuye-nzm-skinned-mesh".equals(data.get("format").getAsString())
                || data.get("version").getAsInt() != 1) {
            throw new IllegalArgumentException("Unsupported NZM mesh format");
        }
        positions = vectors(data.getAsJsonArray("positions"), 3);
        normals = vectors(data.getAsJsonArray("normals"), 3);
        uv = vectors(data.getAsJsonArray("uvs"), 2);
        if (positions.length != uv.length || positions.length != normals.length) {
            throw new IllegalArgumentException("NZM UV/normal count mismatch");
        }
        // Projection materials read unposed UE centimetres. Mesh positions remain ActorX.
        float[][] sourceRest = new float[positions.length][3];
        int[][] sourceColors = new int[positions.length][4];
        JsonArray colors = data.getAsJsonArray("sourceVertexColorBytes");
        if (colors == null || colors.size() != positions.length) {
            throw new IllegalArgumentException("NZM source color count mismatch");
        }
        for (int i = 0; i < positions.length; i++) {
            sourceRest[i] = new float[]{positions[i][0], -positions[i][1], positions[i][2]};
            JsonArray rgba = colors.get(i).getAsJsonArray();
            if (rgba.size() != 4) throw new IllegalArgumentException("NZM source RGBA dimensions");
            for (int c = 0; c < 4; c++) {
                float value = rgba.get(c).getAsFloat();
                if (!Float.isFinite(value) || value < 0 || value > 255 || value != (int) value) {
                    throw new IllegalArgumentException("NZM source RGBA must be unsigned bytes");
                }
                sourceColors[i][c] = (int) value;
            }
        }
        gpuSourceRest=sourceRest;gpuSourceColors=sourceColors;
        sourceBounds = SourceBounds.of(sourceRest);
        NativeMaterial.SourceVertex[] sourceVertices = new NativeMaterial.SourceVertex[positions.length];
        for (int i = 0; i < positions.length; i++) {
            sourceVertices[i] = new NativeMaterial.SourceVertex(sourceBounds, uv[i], sourceRest[i], sourceColors[i]);
        }
        sourceBatch = new NativeMaterial.SourceBatch(sourceBounds, sourceVertices);
        posed = new float[positions.length][3];
        posedNormals = new float[positions.length][3];
        JsonArray bones = data.getAsJsonArray("bones");
        int count = bones.size();
        names = new String[count]; parents = new int[count];
        bindPositions = new Vector3f[count]; bindRotations = new Quaternionf[count];
        bindScales = new Vector3f[count];
        world = new Matrix4f[count]; inverseBind = new Matrix4f[count]; skin = new Matrix4f[count];
        normalSkin = new Matrix3f[count];
        for (int i = 0; i < count; i++) {
            JsonObject bone = bones.get(i).getAsJsonObject();
            names[i] = bone.get("name").getAsString();
            if (boneIndices.put(names[i], i) != null) throw new IllegalArgumentException("Duplicate NZM bone");
            parents[i] = bone.get("parent").getAsInt();
            if ((i == 0 && parents[i] != -1) || (i > 0 && (parents[i] < 0 || parents[i] >= i))) {
                throw new IllegalArgumentException("NZM bones are not parent-first");
            }
            float[] p = vector(bone.getAsJsonArray("bindPosition"), 3);
            float[] q = vector(bone.getAsJsonArray("bindRotation"), 4);
            float[] s = bone.has("bindScale") ? vector(bone.getAsJsonArray("bindScale"), 3) : new float[]{1, 1, 1};
            if (s[0] == 0 || s[1] == 0 || s[2] == 0) throw new IllegalArgumentException("Zero NZM bind scale");
            bindPositions[i] = new Vector3f(p[0], p[1], p[2]);
            bindRotations[i] = new Quaternionf(q[0], q[1], q[2], q[3]);
            bindScales[i] = new Vector3f(s[0], s[1], s[2]);
            if (bindRotations[i].lengthSquared() < 1e-8f) throw new IllegalArgumentException("Zero NZM quaternion");
            bindRotations[i].normalize();
            world[i] = local(bindPositions[i], bindRotations[i], bindScales[i]);
            if (parents[i] >= 0) world[i] = new Matrix4f(world[parents[i]]).mul(world[i]);
            inverseBind[i] = invertBind(world[i]);
            skin[i] = new Matrix4f();
            normalSkin[i] = new Matrix3f();
        }
        JsonArray sourceWeights = data.getAsJsonArray("weights");
        if (sourceWeights.size() != positions.length) throw new IllegalArgumentException("NZM weight count mismatch");
        weightBones = new int[positions.length][];
        weights = new float[positions.length][];
        long influenceCount = 0;
        for (int i = 0; i < positions.length; i++) {
            JsonArray list = sourceWeights.get(i).getAsJsonArray();
            influenceCount += list.size();
            weightBones[i] = new int[list.size()]; weights[i] = new float[list.size()];
            float total = 0;
            for (int j = 0; j < list.size(); j++) {
                JsonArray entry = list.get(j).getAsJsonArray();
                int bone = entry.get(0).getAsInt();
                float weight = entry.get(1).getAsFloat();
                if (bone < 0 || bone >= count || !Float.isFinite(weight) || weight < 0) {
                    throw new IllegalArgumentException("Invalid NZM skin weight");
                }
                weightBones[i][j] = bone; weights[i][j] = weight; total += weight;
            }
            if (Math.abs(total - 1) > 1e-4f) throw new IllegalArgumentException("NZM skin weights do not sum to one");
        }
        gpuInfluenceCount = influenceCount;
        int materialCount = data.getAsJsonArray("materials").size();
        JsonArray index = data.getAsJsonArray("indices");
        JsonArray material = data.getAsJsonArray("triangleMaterials");
        if (index.size() != material.size() * 3) throw new IllegalArgumentException("Invalid NZM triangles");
        int[] sizes = new int[materialCount];
        for (JsonElement element : material) {
            int id = element.getAsInt();
            if (id < 0 || id >= materialCount) throw new IllegalArgumentException("Invalid NZM material slot");
            sizes[id] += 3;
        }
        trianglesByMaterial = new int[materialCount][];
        for (int i = 0; i < materialCount; i++) trianglesByMaterial[i] = new int[sizes[i]];
        int maxMaterialVertices=0;
        for (int size : sizes) maxMaterialVertices=Math.max(maxMaterialVertices,Math.multiplyExact(size / 3,4));
        materialVertexOrder=new int[maxMaterialVertices];
        int[] offsets = new int[materialCount];
        for (int i = 0; i < material.size(); i++) {
            int id = material.get(i).getAsInt();
            for (int j = 0; j < 3; j++) {
                int vertex = index.get(i * 3 + j).getAsInt();
                if (vertex < 0 || vertex >= positions.length) throw new IllegalArgumentException("Invalid NZM vertex index");
                trianglesByMaterial[id][offsets[id]++] = vertex;
            }
        }
        gpuTrianglesByMaterial = new int[materialCount][];
        for (int slot = 0; slot < materialCount; slot++) {
            gpuTrianglesByMaterial[slot] = NativePermanentTriangleFilter.filter(
                    positions, weightBones, weights, trianglesByMaterial[slot]);
        }
        // Adapted barrels may end away from the original socket bone. Bind the
        // translation to the actual skinned rim and retain the source orientation.
        if (data.has("surfaceSockets")) {
            boolean[] visible = new boolean[positions.length];
            for (int[] triangles : trianglesByMaterial) for (int vertex : triangles) visible[vertex] = true;
            for (var entry : data.getAsJsonObject("surfaceSockets").entrySet()) {
                Integer bone = boneIndices.get(entry.getKey());
                if (bone == null) throw new IllegalArgumentException("Unknown NZM surface socket: " + entry.getKey());
                JsonArray vertices = entry.getValue().getAsJsonArray();
                if (vertices.size() < 3) throw new IllegalArgumentException("NZM surface socket needs a rim");
                int[] rim = new int[vertices.size()];
                java.util.Set<Integer> unique = new java.util.HashSet<>();
                for (int i = 0; i < rim.length; i++) {
                    double value = vertices.get(i).getAsDouble();
                    int vertex = vertices.get(i).getAsInt();
                    if (value != vertex || vertex < 0 || vertex >= positions.length
                            || !visible[vertex] || !unique.add(vertex)) {
                        throw new IllegalArgumentException("Invalid NZM surface socket vertex");
                    }
                    rim[i] = vertex;
                }
                surfaceSockets.put(entry.getKey(), rim);
            }
        }
        pose(Map.of());
    }

    private static Matrix4f local(Vector3f position, Quaternionf rotation, Vector3f scale) {
        // Preserve the original bind initialization (including JOML properties) for unit scale.
        if (scale.x == 1 && scale.y == 1 && scale.z == 1) {
            return new Matrix4f().translationRotate(position, rotation);
        }
        return new Matrix4f().translationRotateScale(position, rotation, scale);
    }

    private static Matrix4f invertBind(Matrix4f bind) {
        float[] elements = new float[16];
        bind.get(elements);
        for (float value : elements) {
            if (!Float.isFinite(value)) throw new IllegalArgumentException("Non-finite NZM bind matrix");
        }
        float determinant = bind.determinant();
        if (!Float.isFinite(determinant) || determinant == 0) {
            throw new IllegalArgumentException("Non-invertible NZM bind matrix");
        }
        Matrix4f result = new Matrix4f(bind).invert();
        result.get(elements);
        for (float value : elements) {
            if (!Float.isFinite(value)) throw new IllegalArgumentException("Non-finite NZM inverse bind matrix");
        }
        return result;
    }

    /** An owned complete local pose, including bind defaults for tracks absent from a clip. */
    Map<String, BonePose> completePose(Map<String, BonePose> tracks) {
        Map<String, BonePose> result = new HashMap<>();
        for (int i = 0; i < names.length; i++) {
            BonePose value = tracks.get(names[i]);
            result.put(names[i], new BonePose(
                    new Vector3f(value == null ? bindPositions[i] : value.position()),
                    new Quaternionf(value == null ? bindRotations[i] : value.rotation()).normalize(),
                    new Vector3f(value == null ? bindScales[i] : value.scale())));
        }
        return result;
    }

    /** Blend decoded local poses without modifying either clip's reusable sample buffer. */
    public void poseBlended(Map<String, BonePose> from, Map<String, BonePose> to, float alpha) {
        if (!Float.isFinite(alpha)) throw new IllegalArgumentException("Non-finite NZM pose blend");
        if (alpha <= 0) { pose(from); return; }
        if (alpha >= 1) { pose(to); return; }
        long nzmWorkStarted = com.example.taczmeshloader.nzmrender.NativeWorkTiming.start();
        try {
            ensureSkinned();
            evaluateFkBlended(from, to, alpha);
            skinAllVerticesCpu();
        } finally {
            com.example.taczmeshloader.nzmrender.NativeWorkTiming.end(1, nzmWorkStarted);
        }
    }

    /** Missing tracks use their bind pose; animated scale is absolute local scale, never a bind multiplier. */
    public void pose(Map<String, BonePose> tracks) {
        long nzmWorkStarted = com.example.taczmeshloader.nzmrender.NativeWorkTiming.start();
        try {
            ensureSkinned();
            evaluateFkSingle(tracks);
            skinAllVerticesCpu();
        } finally {
            com.example.taczmeshloader.nzmrender.NativeWorkTiming.end(1, nzmWorkStarted);
        }
    }

    /** Same local blend arithmetic; only the final full-geometry evaluation is deferred. */
    public void poseBlendedDeferred(Map<String, BonePose> from, Map<String, BonePose> to, float alpha) {
        if (!Float.isFinite(alpha)) throw new IllegalArgumentException("Non-finite NZM pose blend");
        if (alpha <= 0) { poseDeferred(from); return; }
        if (alpha >= 1) { poseDeferred(to); return; }
        long nzmWorkStarted = com.example.taczmeshloader.nzmrender.NativeWorkTiming.start();
        try {
            evaluateFkBlended(from, to, alpha);
            commitDeferredPose();
        } finally {
            com.example.taczmeshloader.nzmrender.NativeWorkTiming.end(1, nzmWorkStarted);
        }
    }

    /** Immediate FK; publish an owned pending palette only after complete FK. Not wired by default. */
    public void poseDeferred(Map<String, BonePose> tracks) {
        long nzmWorkStarted = com.example.taczmeshloader.nzmrender.NativeWorkTiming.start();
        try {
            evaluateFkSingle(tracks);
            commitDeferredPose();
        } finally {
            com.example.taczmeshloader.nzmrender.NativeWorkTiming.end(1, nzmWorkStarted);
        }
    }

    private void evaluateFkSingle(Map<String, BonePose> tracks) {
        long nzmBones = com.example.taczmeshloader.nzmrender.NativeWorkTiming.start();
        try {
            Quaternionf normalized = poseNormScratchA;
            Matrix4f child = poseChildScratch;
            for (int i = 0; i < names.length; i++) {
                BonePose track = tracks.get(names[i]);
                Vector3f position = track == null ? bindPositions[i] : track.position();
                Quaternionf rotation = track == null ? bindRotations[i] : normalized.set(track.rotation()).normalize();
                Vector3f scale = track == null ? bindScales[i] : track.scale();
                if (parents[i] >= 0) {
                    child.translationRotateScale(position, rotation, scale);
                    world[i].set(world[parents[i]]).mul(child);
                } else {
                    world[i].translationRotateScale(position, rotation, scale);
                }
                skin[i].set(world[i]).mul(inverseBind[i]);
                normalSkin[i].set(skin[i]).invert().transpose();
            }
        } finally {
            com.example.taczmeshloader.nzmrender.NativeWorkTiming.end(2, nzmBones);
        }
    }

    private void evaluateFkBlended(Map<String, BonePose> from, Map<String, BonePose> to, float alpha) {
        long nzmBones = com.example.taczmeshloader.nzmrender.NativeWorkTiming.start();
        try {
            Quaternionf qa = poseNormScratchA;
            Quaternionf qb = poseNormScratchB;
            Vector3f pos = posePosScratch;
            Vector3f scl = poseScaleScratch;
            Matrix4f child = poseChildScratch;
            for (int i = 0; i < names.length; i++) {
                BonePose a = from.get(names[i]);
                BonePose b = to.get(names[i]);
                pos.set(a == null ? bindPositions[i] : a.position())
                        .lerp(b == null ? bindPositions[i] : b.position(), alpha);
                qa.set(a == null ? bindRotations[i] : a.rotation()).normalize();
                qb.set(b == null ? bindRotations[i] : b.rotation()).normalize();
                qa.slerp(qb, alpha).normalize();
                scl.set(a == null ? bindScales[i] : a.scale())
                        .lerp(b == null ? bindScales[i] : b.scale(), alpha);
                if (parents[i] >= 0) {
                    child.translationRotateScale(pos, qa, scl);
                    world[i].set(world[parents[i]]).mul(child);
                } else {
                    world[i].translationRotateScale(pos, qa, scl);
                }
                skin[i].set(world[i]).mul(inverseBind[i]);
                normalSkin[i].set(skin[i]).invert().transpose();
            }
        } finally {
            com.example.taczmeshloader.nzmrender.NativeWorkTiming.end(2, nzmBones);
        }
    }

    private void skinAllVerticesCpu() {
        long nzmVertices = com.example.taczmeshloader.nzmrender.NativeWorkTiming.start();
        try {
            Vector3f transformed = vertexSkinScratch;
            for (int i = 0; i < positions.length; i++) {
                float[] p = positions[i], out = posed[i];
                float[] n = normals[i], normal = posedNormals[i];
                out[0] = out[1] = out[2] = 0;
                normal[0] = normal[1] = normal[2] = 0;
                for (int j = 0; j < weights[i].length; j++) {
                    skin[weightBones[i][j]].transformPosition(p[0], p[1], p[2], transformed);
                    float weight = weights[i][j];
                    out[0] += transformed.x * weight; out[1] += transformed.y * weight; out[2] += transformed.z * weight;
                    normalSkin[weightBones[i][j]].transform(n[0], n[1], n[2], transformed);
                    normal[0] += transformed.x * weight; normal[1] += transformed.y * weight; normal[2] += transformed.z * weight;
                }
                float length = (float) Math.sqrt(normal[0] * normal[0] + normal[1] * normal[1] + normal[2] * normal[2]);
                if (length > 1e-8f) for (int c = 0; c < 3; c++) normal[c] /= length;
            }
        } finally {
            com.example.taczmeshloader.nzmrender.NativeWorkTiming.end(3, nzmVertices);
        }
    }

    private void commitDeferredPose() {
        if (pendingSkin == null) {
            Matrix4f[] positions = new Matrix4f[names.length];
            Matrix3f[] normals = new Matrix3f[names.length];
            for (int i = 0; i < names.length; i++) {
                positions[i] = new Matrix4f();
                normals[i] = new Matrix3f();
            }
            pendingSkin = positions;
            pendingNormalSkin = normals;
        }
        // Commit only after complete FK. Later failed FK must not corrupt this pose.
        for (int i = 0; i < names.length; i++) {
            pendingSkin[i].set(skin[i]);
            pendingNormalSkin[i].set(normalSkin[i]);
        }
        skinningDeferred = true;
    }

    /** Full position AND normal work, charged to vertexSkin at consumption, never at GPU admission. */
    private void ensureSkinned() {
        if (!skinningDeferred) return;
        long nzmVertices = com.example.taczmeshloader.nzmrender.NativeWorkTiming.start();
        try {
            Matrix4f[] s = pendingSkin;
            Matrix3f[] ns = pendingNormalSkin;
            Vector3f transformed = vertexSkinScratch;
            for (int i = 0; i < positions.length; i++) {
                float[] p = positions[i], out = posed[i];
                float[] n = normals[i], normal = posedNormals[i];
                out[0] = out[1] = out[2] = 0;
                normal[0] = normal[1] = normal[2] = 0;
                for (int j = 0; j < weights[i].length; j++) {
                    s[weightBones[i][j]].transformPosition(p[0], p[1], p[2], transformed);
                    float weight = weights[i][j];
                    out[0] += transformed.x * weight; out[1] += transformed.y * weight; out[2] += transformed.z * weight;
                    ns[weightBones[i][j]].transform(n[0], n[1], n[2], transformed);
                    normal[0] += transformed.x * weight; normal[1] += transformed.y * weight; normal[2] += transformed.z * weight;
                }
                float length = (float) Math.sqrt(normal[0] * normal[0] + normal[1] * normal[1] + normal[2] * normal[2]);
                if (length > 1e-8f) for (int c = 0; c < 3; c++) normal[c] /= length;
            }
            skinningDeferred = false;
        } finally {
            com.example.taczmeshloader.nzmrender.NativeWorkTiming.end(3, nzmVertices);
        }
    }

/*122:FPP_DEFERRED:DeferredMethods:END*//*126:FPP_SURFACE:boneWorld:BEGIN*/    public Matrix4f boneWorld(String name) {
        Integer id = boneIndices.get(name);
        Matrix4f result = id == null ? new Matrix4f() : new Matrix4f(world[id]);
        int[] rim = surfaceSockets.get(name);
        if (rim != null) {
            double x = 0, y = 0, z = 0;
            if (skinningDeferred) {
                Matrix4f[] skin = pendingSkin;
                Vector3f transformed = vertexSkinScratch;
                float[] out = boneWorldOutScratch;
                for (int i : rim) {
                    float[] p = positions[i];
                    out[0] = out[1] = out[2] = 0;
                    for (int j = 0; j < weights[i].length; j++) {
                        skin[weightBones[i][j]].transformPosition(p[0], p[1], p[2], transformed);
                        float weight = weights[i][j];
                        out[0] += transformed.x * weight; out[1] += transformed.y * weight; out[2] += transformed.z * weight;
                    }
                    x += out[0]; y += out[1]; z += out[2];
                }
            } else {
                for (int vertex : rim) {
                    x += posed[vertex][0]; y += posed[vertex][1]; z += posed[vertex][2];
                }
            }
            result.setTranslation((float) (x / rim.length), (float) (y / rim.length), (float) (z / rim.length));
        }
        return result;
    }/*126:FPP_SURFACE:boneWorld:END*/

    public boolean hasBone(String name) { return boneIndices.containsKey(name); }

    /** Returns an immutable cached view of all bone names in this skeleton (zero-GC after first call). */
    public List<String> getBoneNames() {
        List<String> cached = cachedBoneNames;
        if (cached == null) {
            cached = java.util.Collections.unmodifiableList(java.util.Arrays.asList(names));
            cachedBoneNames = cached;
        }
        return cached;
    }
    /** Only bone names cross the carrier/character boundary; their index arrays are unrelated. */
    public void requireWeightedBones(NativeSkeletalMesh carrier) {
        for (int vertex = 0; vertex < weightBones.length; vertex++) {
            for (int influence = 0; influence < weightBones[vertex].length; influence++) {
                String name = names[weightBones[vertex][influence]];
                if (weights[vertex][influence] > 0 && !carrier.hasBone(name)) {
                    throw new IllegalArgumentException("NZM visible arms weighted bone absent from carrier: " + name);
                }
            }
        }
    }
    public int materialCount() { return trianglesByMaterial.length; }
    public int vertexCount() { return positions.length; }
    public Vector3f posedVertex(int index) {/*122:FPP_DEFERRED:VertexRead:BEGIN*/ ensureSkinned();/*122:FPP_DEFERRED:VertexRead:END*/ return new Vector3f(posed[index]); }
    public Vector3f posedNormal(int index) {/*122:FPP_DEFERRED:NormalRead:BEGIN*/ ensureSkinned();/*122:FPP_DEFERRED:NormalRead:END*/ return new Vector3f(posedNormals[index]); }

    public float bindPoseMaxError() {
        pose(Map.of());
        float error = 0;
        for (int i = 0; i < positions.length; i++) for (int j = 0; j < 3; j++) {
            error = Math.max(error, Math.abs(positions[i][j] - posed[i][j]));
        }
        return error;
    }

    public void render(PoseStack stack, MultiBufferSource buffers, List<Surface> surfaces, int light, int overlay) {
        if (surfaces.size() != trianglesByMaterial.length) throw new IllegalArgumentException("NZM surface count mismatch");
        for (int i = 0; i < surfaces.size(); i++) {
            Surface surface = surfaces.get(i);
            RenderType type = surface.translucent() ? RenderType.entityTranslucent(surface.albedo())
                    : RenderType.entityCutoutNoCull(surface.albedo());
            renderSurface(stack, buffers.getBuffer(type), trianglesByMaterial[i], light, overlay, surface.alpha());
            if (surface.emission() != null) {
                renderSurface(stack, buffers.getBuffer(RenderType.eyes(surface.emission())),
                        trianglesByMaterial[i], 0xF000F0, overlay, surface.alpha());
            }
        }
    }

    /** Flush each material scope before another source slot can change its shader uniforms. */
    public void renderMaterials(PoseStack stack, MultiBufferSource.BufferSource buffers, NativeMaterials materials,
                                String appearance, String rig, DrawState state) {
long nzmWorkStarted=com.example.taczmeshloader.nzmrender.NativeWorkTiming.start();try{
        if (tryRenderFppFiltered(stack,buffers,materials,appearance,rig,state)) return;
        if (tryRenderCharacterGpu(stack,buffers,materials,appearance,rig,state)) return;
        if (tryRenderGeneralGpu(stack,buffers,materials,appearance,rig,state)) return;
/*122:FPP_DEFERRED:CpuFallback:BEGIN*/        ensureSkinned();
/*122:FPP_DEFERRED:CpuFallback:END*/        boolean reverse = stack.last().pose().determinant() >= 0;
        java.nio.FloatBuffer palette=null;
        for (int slot = 0; slot < trianglesByMaterial.length; slot++) {
            NativeMaterial material = materials.slot(appearance, rig, slot);
            try (NativeMaterial.Prepared draw = material.prepare(buffers, sourceBounds, state)) {
                int[] indices = trianglesByMaterial[slot];
                if (indices.length == 0) continue;
                int submitted=0;
                for (int i = 0; i < indices.length; i += 3) {
                    int a = indices[i], b = indices[i + (reverse ? 2 : 1)], c = indices[i + (reverse ? 1 : 2)];
                    float[] p = posed[a], q = posed[b], r = posed[c];
                    float ux=q[0]-p[0], uy=q[1]-p[1], uz=q[2]-p[2];
                    float vx=r[0]-p[0], vy=r[1]-p[1], vz=r[2]-p[2];
                    float nx=uy*vz-uz*vy, ny=uz*vx-ux*vz, nz=ux*vy-uy*vx;
                    if (nx*nx + ny*ny + nz*nz < 1e-16f) continue;
                    materialVertexOrder[submitted++]=a;
                    materialVertexOrder[submitted++]=b;
                    materialVertexOrder[submitted++]=c;
                    materialVertexOrder[submitted++]=c;
                }
                int[] gpuIndices = gpuTrianglesByMaterial[slot];
                if(NativePermanentTriangleFilter.matches(gpuIndices,reverse,materialVertexOrder,submitted) && com.example.taczmeshloader.nzmrender.material.NativeGpuMaterialShaders.accepts(material)
                        && (NativeLatePass.acceptsGpu(buffers) || NativeWorldLatePass.acceptsGpu(buffers))
                        && NativeWorldLatePass.paletteFits(buffers,names.length)
                        && com.example.taczmeshloader.nzmrender.material.NativeGpuMesh.capacity()
                            .supports(gpuIndices.length,gpuInfluenceCount,names.length)) {
                    int key=slot*2+(reverse?1:0);
                    var mesh=gpuMeshes.get(key);
                    if(mesh==null||mesh.isInvalid()) {
                        var data=com.example.taczmeshloader.nzmrender.material.NativeGpuMeshData.create(
                            positions,normals,uv,gpuSourceColors,gpuSourceRest,weightBones,weights,gpuIndices,reverse,sourceBounds,names.length);
                        mesh=new com.example.taczmeshloader.nzmrender.material.NativeGpuMesh(data);gpuMeshes.put(key,mesh);
                    }
                    if(palette==null)palette=gpuPaletteSnapshot();
                    var type=com.example.taczmeshloader.nzmrender.material.NativeGpuMaterialRenderTypes.create(
                        material,sourceBounds,state,stack.last().pose(),stack.last().normal());
                    if(NativeWorldLatePass.acceptsGpu(buffers))
                        NativeWorldLatePass.captureGpu(buffers,type,mesh,palette);
                    else NativeLatePass.captureGpu(buffers,type,mesh,palette);
                } else {
                    NativeWorldLatePass.reserveCpu(buffers,submitted);
                    VertexConsumer out=draw.buffer();
                    draw.vertices(stack,out,posed,posedNormals,sourceBatch,materialVertexOrder,submitted);
                }
            }
        }
    
    
}finally{com.example.taczmeshloader.nzmrender.NativeWorkTiming.end(4,nzmWorkStarted);}
}

    /** Owned original slot data; no CPU skinning, filtering or GPU resource creation. */
    public NativeShadowGpuData shadowGpuData(int material, boolean reverse, int overlay, int light,
                                              short entity, short blockEntity, short item) {
        if (material < 0 || material >= trianglesByMaterial.length) {
            throw new IllegalArgumentException("Invalid NZM shadow material slot: " + material);
        }
        return NativeShadowGpuData.create(positions, uv, gpuSourceColors, weightBones, weights,
                trianglesByMaterial[material], names.length, reverse, overlay, light, entity, blockEntity, item);
    }

    /** Snapshot immediately after successful FK; callers must discard commands if pose failed. */
    public java.nio.ByteBuffer shadowGpuPaletteSnapshot(NativeShadowGpuData data) {
        return data.snapshotPalette(skin);
    }

    private FloatBuffer gpuPaletteSnapshot() {
        long nzmWorkStarted = com.example.taczmeshloader.nzmrender.NativeWorkTiming.start();
        try {
            int floatCount = names.length * 28;
            if (gpuPaletteFloat == null) {
                gpuPaletteRaw = ByteBuffer.allocateDirect(floatCount * Float.BYTES).order(ByteOrder.nativeOrder());
                gpuPaletteFloat = gpuPaletteRaw.asFloatBuffer();
                gpuPaletteReadOnly = gpuPaletteFloat.asReadOnlyBuffer();
            }
            FloatBuffer values = gpuPaletteFloat;
            values.clear();
            float[] matrix = snapshotMatrixScratch;
            float[] normal = snapshotNormalScratch;
            Matrix4f[] s = skinningDeferred && pendingSkin != null ? pendingSkin : skin;
            Matrix3f[] ns = skinningDeferred && pendingNormalSkin != null ? pendingNormalSkin : normalSkin;
            for (int i = 0; i < names.length; i++) {
                s[i].get(matrix);
                ns[i].get(normal);
                values.put(matrix);
                for (int column = 0; column < 3; column++) {
                    values.put(normal[column * 3]).put(normal[column * 3 + 1]).put(normal[column * 3 + 2]).put(0f);
                }
            }
            values.flip();
            gpuPaletteReadOnly.limit(floatCount).position(0);
            return gpuPaletteReadOnly;
        } finally {
            com.example.taczmeshloader.nzmrender.NativeWorkTiming.end(6, nzmWorkStarted);
        }
    }

    /** Public helper exposing the Zero-GC reused GPU palette snapshot for offline verification/benchmarks. */
    public FloatBuffer snapshotGpuPaletteForBenchmark() {
        return gpuPaletteSnapshot();
    }

    private void renderSurface(PoseStack stack, VertexConsumer consumer, int[] indices, int light, int overlay, float alpha) {
/*122:FPP_DEFERRED:RenderSurface:BEGIN*/        ensureSkinned();
/*122:FPP_DEFERRED:RenderSurface:END*/        // ActorX's stored triangle winding is opposite its exported vertex normals.
        // Correct once here; a reflected presentation transform reverses it again.
        boolean reverse = stack.last().pose().determinant() >= 0;
        for (int i = 0; i < indices.length; i += 3) {
            int a = indices[i], b = indices[i + (reverse ? 2 : 1)], c = indices[i + (reverse ? 1 : 2)];
            float[] p = posed[a], q = posed[b], r = posed[c];
            float ux = q[0] - p[0], uy = q[1] - p[1], uz = q[2] - p[2];
            float vx = r[0] - p[0], vy = r[1] - p[1], vz = r[2] - p[2];
            float nx = uy * vz - uz * vy, ny = uz * vx - ux * vz, nz = ux * vy - uy * vx;
            float length = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
            if (length < 1e-8f) continue;
            // Entity RenderTypes use QUADS: a degenerate fourth vertex preserves each source triangle.
            emit(stack, consumer, a, light, overlay, alpha);
            emit(stack, consumer, b, light, overlay, alpha);
            emit(stack, consumer, c, light, overlay, alpha);
            emit(stack, consumer, c, light, overlay, alpha);
        }
    }

    private void emit(PoseStack stack, VertexConsumer consumer, int index, int light, int overlay, float alpha) {
        float[] point = posed[index];
        float[] normal = posedNormals[index];
        consumer.vertex(stack.last().pose(), point[0], point[1], point[2]).color(1f, 1f, 1f, alpha)
                .uv(uv[index][0], uv[index][1]).overlayCoords(overlay).uv2(light)
                .normal(stack.last().normal(), normal[0], normal[1], normal[2]).endVertex();
    }

    private static float[] vector(JsonArray array, int size) {
        if (array.size() != size) throw new IllegalArgumentException("Invalid NZM vector size");
        float[] result = new float[size];
        for (int i = 0; i < size; i++) {
            result[i] = array.get(i).getAsFloat();
            if (!Float.isFinite(result[i])) throw new IllegalArgumentException("Non-finite NZM coordinate");
        }
        return result;
    }

    private static float[][] vectors(JsonArray array, int size) {
        float[][] result = new float[array.size()][];
        for (int i = 0; i < result.length; i++) result[i] = vector(array.get(i).getAsJsonArray(), size);
        return result;
    }

    private void skinMaterialVertices(int slot) {
        if (!skinningDeferred || slot < 0 || slot >= trianglesByMaterial.length) return;
        int[] indices = trianglesByMaterial[slot];
        if (indices.length == 0) return;
        long nzmVertices = com.example.taczmeshloader.nzmrender.NativeWorkTiming.start();
        try {
            Matrix4f[] s = pendingSkin;
            Matrix3f[] ns = pendingNormalSkin;
            boolean[] done = slotDoneScratch;
            if (done == null || done.length != positions.length) {
                done = new boolean[positions.length];
                slotDoneScratch = done;
            } else {
                java.util.Arrays.fill(done, false);
            }
            Vector3f transformed = vertexSkinScratch;
            for (int i : indices) {
                if (done[i]) continue;
                done[i] = true;
                float[] p = positions[i], out = posed[i];
                float[] n = normals[i], normal = posedNormals[i];
                out[0] = out[1] = out[2] = 0;
                normal[0] = normal[1] = normal[2] = 0;
                for (int j = 0; j < weights[i].length; j++) {
                    s[weightBones[i][j]].transformPosition(p[0], p[1], p[2], transformed);
                    float weight = weights[i][j];
                    out[0] += transformed.x * weight; out[1] += transformed.y * weight; out[2] += transformed.z * weight;
                    ns[weightBones[i][j]].transform(n[0], n[1], n[2], transformed);
                    normal[0] += transformed.x * weight; normal[1] += transformed.y * weight; normal[2] += transformed.z * weight;
                }
                float length = (float) Math.sqrt(normal[0] * normal[0] + normal[1] * normal[1] + normal[2] * normal[2]);
                if (length > 1e-8f) for (int c = 0; c < 3; c++) normal[c] /= length;
            }
        } finally {
            com.example.taczmeshloader.nzmrender.NativeWorkTiming.end(3, nzmVertices);
        }
    }

    public void resetWarmCursor() {
        warmCursor = 0;
    }

    /** Incrementally uploads one (slot, reverse) GPU mesh entry on the render thread; returns true while work remains. */
    public boolean warmNextGpuStep(boolean withFppFilter) {
        if (!com.example.taczmeshloader.nzmrender.material.NativeGpuMesh.available()) return false;
        var capacity = com.example.taczmeshloader.nzmrender.material.NativeGpuMesh.capacity();
        boolean canFilter = withFppFilter && com.example.taczmeshloader.nzmrender.material.NativeGpuMesh.filteredAvailable();
        int totalSteps = trianglesByMaterial.length * 2 * (canFilter ? 2 : 1);
        while (warmCursor < totalSteps) {
            int step = warmCursor++;
            boolean filteredPass = canFilter && step >= trianglesByMaterial.length * 2;
            int local = filteredPass ? (step - trianglesByMaterial.length * 2) : step;
            int slot = local >>> 1;
            boolean reverse = (local & 1) != 0;
            int[] idx = filteredPass ? trianglesByMaterial[slot] : gpuTrianglesByMaterial[slot];
            if (idx.length == 0 || !capacity.supports(idx.length, gpuInfluenceCount, names.length)) continue;
            var targetMap = filteredPass ? fppFilteredMeshes : gpuMeshes;
            var existing = targetMap.get(local);
            if (existing != null && !existing.isInvalid()) continue;
            var data = com.example.taczmeshloader.nzmrender.material.NativeGpuMeshData.create(
                    positions, normals, uv, gpuSourceColors, gpuSourceRest, weightBones, weights,
                    idx, reverse, sourceBounds, names.length);
            var mesh = new com.example.taczmeshloader.nzmrender.material.NativeGpuMesh(data);
            if (filteredPass) {
                try {
                    mesh.enableFppFilter(data);
                } catch (RuntimeException | Error failure) {
                    mesh.close();
                    throw failure;
                }
            }
            targetMap.put(local, mesh);
            return warmCursor < totalSteps;
        }
        return false;
    }

    private boolean tryRenderCharacterGpu(PoseStack stack, MultiBufferSource.BufferSource buffers,
                                          NativeMaterials materials, String appearance, String rig, DrawState state) {
        if (trianglesByMaterial.length == 0
                || !com.example.taczmeshloader.nzmrender.material.NativeGpuMaterialShaders.characterReady()
                || !(NativeLatePass.acceptsGpu(buffers) || NativeWorldLatePass.acceptsGpu(buffers))
                || !NativeWorldLatePass.paletteFits(buffers, names.length)) return false;
        var capacity = com.example.taczmeshloader.nzmrender.material.NativeGpuMesh.capacity();
        for (int slot = 0; slot < trianglesByMaterial.length; slot++) {
            NativeMaterial material = materials.slot(appearance, rig, slot);
            int count = gpuTrianglesByMaterial[slot].length;
            if (!material.family().startsWith("character_") || !com.example.taczmeshloader.nzmrender.material.NativeGpuMaterialShaders.accepts(material)
                    || (count != 0 && !capacity.supports(count, gpuInfluenceCount, names.length))) return false;
        }
        boolean reverse = stack.last().pose().determinant() >= 0;
        java.nio.FloatBuffer palette = null;
        for (int slot = 0; slot < trianglesByMaterial.length; slot++) {
            int[] gpuIndices = gpuTrianglesByMaterial[slot];
            if (gpuIndices.length == 0) continue;
            NativeMaterial material = materials.slot(appearance, rig, slot);
            int key = slot * 2 + (reverse ? 1 : 0);
            var mesh = gpuMeshes.get(key);
            if (mesh == null || mesh.isInvalid()) {
                var data = com.example.taczmeshloader.nzmrender.material.NativeGpuMeshData.create(
                        positions, normals, uv, gpuSourceColors, gpuSourceRest, weightBones, weights,
                        gpuIndices, reverse, sourceBounds, names.length);
                mesh = new com.example.taczmeshloader.nzmrender.material.NativeGpuMesh(data);
                gpuMeshes.put(key, mesh);
            }
            if (palette == null) palette = gpuPaletteSnapshot();
            var type = com.example.taczmeshloader.nzmrender.material.NativeGpuMaterialRenderTypes.create(
                    material, sourceBounds, state, stack.last().pose(), stack.last().normal());
            if (NativeWorldLatePass.acceptsGpu(buffers))
                NativeWorldLatePass.captureGpu(buffers, type, mesh, palette);
            else NativeLatePass.captureGpu(buffers, type, mesh, palette);
        }
        return true;
    }

    private boolean tryRenderGeneralGpu(PoseStack stack, MultiBufferSource.BufferSource buffers,
                                        NativeMaterials materials, String appearance, String rig, DrawState state) {
        if (trianglesByMaterial.length == 0
                || !com.example.taczmeshloader.nzmrender.material.NativeGpuMaterialShaders.ready()
                || !(NativeLatePass.acceptsGpu(buffers) || NativeWorldLatePass.acceptsGpu(buffers))
                || !NativeWorldLatePass.paletteFits(buffers, names.length)) return false;
        var capacity = com.example.taczmeshloader.nzmrender.material.NativeGpuMesh.capacity();
        for (int slot = 0; slot < trianglesByMaterial.length; slot++) {
            NativeMaterial material = materials.slot(appearance, rig, slot);
            int count = gpuTrianglesByMaterial[slot].length;
            if (!"weapon".equals(material.family())
                    || !com.example.taczmeshloader.nzmrender.material.NativeGpuMaterialShaders.accepts(material)
                    || (count != 0 && !capacity.supports(count, gpuInfluenceCount, names.length))) return false;
        }
        boolean reverse = stack.last().pose().determinant() >= 0;
        java.nio.FloatBuffer palette = null;
        for (int slot = 0; slot < trianglesByMaterial.length; slot++) {
            int[] gpuIndices = gpuTrianglesByMaterial[slot];
            if (gpuIndices.length == 0) continue;
            NativeMaterial material = materials.slot(appearance, rig, slot);
            int key = slot * 2 + (reverse ? 1 : 0);
            var mesh = gpuMeshes.get(key);
            if (mesh == null || mesh.isInvalid()) {
                var data = com.example.taczmeshloader.nzmrender.material.NativeGpuMeshData.create(
                        positions, normals, uv, gpuSourceColors, gpuSourceRest, weightBones, weights,
                        gpuIndices, reverse, sourceBounds, names.length);
                mesh = new com.example.taczmeshloader.nzmrender.material.NativeGpuMesh(data);
                gpuMeshes.put(key, mesh);
            }
            if (palette == null) palette = gpuPaletteSnapshot();
            var type = com.example.taczmeshloader.nzmrender.material.NativeGpuMaterialRenderTypes.create(
                    material, sourceBounds, state, stack.last().pose(), stack.last().normal());
            if (NativeWorldLatePass.acceptsGpu(buffers))
                NativeWorldLatePass.captureGpu(buffers, type, mesh, palette);
            else NativeLatePass.captureGpu(buffers, type, mesh, palette);
        }
        return true;
    }

    /** Full GPU route including translucent Slot 2 (collection glass jar) with zero CPU skinning or per-frame allocations. */
    private boolean tryRenderFppFiltered(PoseStack stack, MultiBufferSource.BufferSource buffers,
                                         NativeMaterials materials, String appearance, String rig, DrawState state) {
        if (!Boolean.parseBoolean(System.getProperty("tml.fppFilteredRoute", "true"))
                || trianglesByMaterial.length < 2
                || !com.example.taczmeshloader.nzmfx.ExGunFxProfile.get().supportsShadowAppearance(appearance, trianglesByMaterial.length)
                || !("left_weapon".equals(rig) || "right_weapon".equals(rig))
                || !NativeLatePass.acceptsGpu(buffers)
                || !com.example.taczmeshloader.nzmrender.material.NativeGpuMesh.filteredAvailable()
                || !com.example.taczmeshloader.nzmrender.material.NativeGpuMaterialShaders.filteredReady()
                || org.lwjgl.opengl.GL11.glIsEnabled(org.lwjgl.opengl.GL32.GL_DEPTH_CLAMP)) return false;
        var capacity = com.example.taczmeshloader.nzmrender.material.NativeGpuMesh.capacity();
        for (int slot = 0; slot < trianglesByMaterial.length; slot++) {
            NativeMaterial material = materials.slot(appearance, rig, slot);
            int count = trianglesByMaterial[slot].length;
            if (!"weapon".equals(material.family())
                    || !com.example.taczmeshloader.nzmrender.material.NativeGpuMaterialShaders.accepts(material)
                    || (slot >= 2 && !material.translucent())
                    || (count != 0 && !capacity.supports(count, gpuInfluenceCount, names.length))) return false;
        }
        boolean reverse = stack.last().pose().determinant() >= 0;
        java.nio.FloatBuffer palette = null;
        for (int slot = 0; slot < trianglesByMaterial.length; slot++) {
            int[] indices = trianglesByMaterial[slot];
            if (indices.length == 0) continue;
            NativeMaterial material = materials.slot(appearance, rig, slot);
            int key = slot * 2 + (reverse ? 1 : 0);
            var mesh = fppFilteredMeshes.get(key);
            if (mesh == null || mesh.isInvalid()) {
                var data = com.example.taczmeshloader.nzmrender.material.NativeGpuMeshData.create(
                        positions, normals, uv, gpuSourceColors, gpuSourceRest, weightBones, weights,
                        indices, reverse, sourceBounds, names.length);
                mesh = new com.example.taczmeshloader.nzmrender.material.NativeGpuMesh(data);
                try {
                    mesh.enableFppFilter(data);
                } catch (RuntimeException | Error failure) {
                    mesh.close();
                    throw failure;
                }
                fppFilteredMeshes.put(key, mesh);
            }
            if (palette == null) palette = gpuPaletteSnapshot();
            var type = com.example.taczmeshloader.nzmrender.material.NativeGpuMaterialRenderTypes.createFiltered(
                    material, sourceBounds, state, stack.last().pose(), stack.last().normal());
            NativeLatePass.captureGpu(buffers, type, mesh, palette);
            com.example.taczmeshloader.nzmrender.NativeFppFilterWitness.captured();
        }
        return true;
    }

}
